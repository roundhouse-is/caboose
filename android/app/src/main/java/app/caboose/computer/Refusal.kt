package app.caboose.computer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.util.UUID

/** Why the computer did not do something. The iPhone app has the same rules, held by `computer/refusals.json`. */
data class Refusal(val why: ComputerWhy, val seconds: Int? = null, val until: Long? = null) {
    /** What the phone does with a question that it sent before, or whose answer broke off. */
    enum class Repeat {
        /** It is still open there: wait for it or take it up. */
        Wait,
        /** It is over, or whoever should answer is gone. A person may ask again, which is a new question with a new id. */
        Tell,
        /** It never came. Only then does the phone send it again by itself, with the same id. */
        SendAgain,
        /** What the phone knows is old, such as a service that was removed. It takes the state, and sends it again only to whoever answers then. */
        TakeState,
    }

    /**
     * Null when the reason says nothing about whether the question came before.
     *
     * [ComputerWhy.SwitchedOff] comes for a question that nobody had, and for an answer that was cut. A new id is right for both. When the line
     * was lost and the question had only waited, the computer says `notFound` instead, so the same one goes again.
     */
    val repeat: Repeat? get() = when (why) {
        ComputerWhy.AlreadyAsked -> Repeat.Wait
        ComputerWhy.Expired, ComputerWhy.SwitchedOff, ComputerWhy.ServiceEnded -> Repeat.Tell
        ComputerWhy.NotFound -> Repeat.SendAgain
        ComputerWhy.Changed -> Repeat.TakeState
        else -> null
    }

    /** What the page says when a typed code was not taken. */
    enum class Code {
        /** Nobody showed that code: a letter is wrong. */
        TypeAgain,
        /** It was used or ran out: the computer shows a new one. */
        LookForNew,
        /** Too many wrong ones: none works until somebody at the computer asks for another. */
        AskForNew,
    }

    val code: Code? get() = when (why) {
        ComputerWhy.NotFound -> Code.TypeAgain
        ComputerWhy.Expired -> Code.LookForNew
        ComputerWhy.TooMany -> Code.AskForNew
        else -> null
    }

    companion object {
        /**
         * From the body of an answer, under `/caboose/` or `/v1/`. Null when it is not from Caboose, such as the fault of a service. A reason that
         * this app does not know counts as `failed`. Nothing of the body gets into an error text.
         */
        fun read(body: String): Refusal? {
            val all = runCatching { ContractReading.known(Json.parseToJsonElement(body)) }.getOrNull() as? JsonObject ?: return null
            val error = all["error"] as? JsonObject
            if (error != null && error.word("type") != "caboose") return null
            val fault = error ?: all
            val why = fault.word(if (error != null) "code" else "why") ?: return null
            return Refusal(ComputerWhy.entries.firstOrNull { it.string == why } ?: ComputerWhy.Failed,
                (fault["seconds"] as? JsonPrimitive)?.intOrNull, (fault["until"] as? JsonPrimitive)?.longOrNull)
        }

        private fun JsonObject.word(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    }
}

/** The id of a question or a call. The computer refuses any other form. */
object RequestId {
    private val form = Regex("[a-z0-9-]{1,64}")
    fun new() = UUID.randomUUID().toString()
    fun fits(id: String) = form.matches(id)
}
