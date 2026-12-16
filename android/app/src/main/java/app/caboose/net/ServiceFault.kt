package app.caboose.net

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** A known service said no for a reason that a person can do something about. [server] is the id of the server. */
class ServiceFault(val why: Why, val server: String, message: String, code: Int, said: String) : RhException(message, code, said) {
    enum class Why(val title: String) {
        /** The limit set for Caboose. The account behind it may still have credit. */
        Limit("Caboose reached its limit"),
        Credit("No credit left"),
        /** A limit of a plan or an account, and the service did not say which. */
        Plan("A limit is reached"),
        Busy("Too many at once"),
        SignedOut("Signed out"),
        Message("This message was refused"),
        /** The service knows the key and has no plan for it. */
        NoPlan("No plan for this key"),
        /** The service keeps this model for its own app, see [Service.closes]. */
        Closed("This model is closed to Caboose"),
        /** A limit that ChatGPT shows on its page: that of the plan, or the one for Caboose. */
        Usage("ChatGPT usage limit reached"),
        NotCovered("This ChatGPT account cannot be used here"),
        /** Signed in to ChatGPT without the permission to use the plan. */
        PlanOff("Your ChatGPT plan is not in use yet"),
        /** It may pass by itself, and says nothing about the account. */
        Later("ChatGPT cannot answer now"),
        /** The same request would be refused again. */
        Refused("ChatGPT said no"),
    }

    companion object {
        const val KEPT = " Your message is kept."
        private fun JsonObject.obj(k: String) = this[k] as? JsonObject
        private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

        /**
         * What [service] means by an error, or null when it is none of these. [error] is the `error` of the answer and [said] its text.
         * OpenRouter names the limit that was reached in `limit_source`. Its pages give both 402 and 403 for the limit of a key, so the
         * name counts before the number. Without a name [account] is asked.
         */
        suspend fun of(service: Service, server: String, code: Int, error: JsonElement?, said: String, account: suspend () -> OpenRouter.Asked): ServiceFault? {
            val n = service.name
            fun fault(why: Why, message: String) = ServiceFault(why, server, message, code, said)
            val quote = said.trim().take(300).let { if (it.isEmpty()) "" else " It said: $it" + if (it.last() in ".!?") "" else "." }
            fun limit(at: Double?) = fault(Why.Limit, "$n stops Caboose" + (at?.let { " at ${OpenRouter.dollars(it)}" } ?: " at the limit set there") + ". Your account may still have credit. Raise the limit for Caboose on the $n website, then try again.$KEPT")
            val credit by lazy { fault(Why.Credit, "Your $n account has no credit for this. You can add credit on the $n website.$KEPT") }
            val meta = (error as? JsonObject)?.obj("metadata")
            return when {
                code == 401 -> fault(Why.SignedOut, if (service == Service.OpenRouter) "$n does not know this phone's key any more. Sign in again. Your chats are safe, and your message is kept." else "$n refused the key. It may have been deleted there. Paste a new one.$KEPT")
                service != Service.OpenRouter -> when (code) {
                    402 -> fault(Why.Plan, "$n reports that a limit or your credit is used up.$quote$KEPT")
                    // The usage page checked the plan, so another 403 is about the model.
                    403 -> if ((error as? JsonObject)?.text("type") == "EntitlementError") fault(Why.NoPlan, "$n says this key has no plan. Paste a key from the workspace that has it.$KEPT")
                        else if (service.closes) fault(Why.Closed, "$n lets only its own app use this model. Choose another chat model in Settings.$KEPT") else null
                    429 -> fault(Why.Plan, "$n takes no more for now. Try again later.$quote$KEPT")
                    else -> null
                }
                else -> when (meta?.text("limit_source")) {
                    "openrouter_key_limit" -> limit((meta["limit_usd"] as? JsonPrimitive)?.doubleOrNull ?: account().account?.limit)
                    "openrouter_credits" -> credit
                    "openrouter_in_flight_budget" -> fault(Why.Busy, "$n is still counting your last requests. Try again in a moment.")
                    "openrouter_guardrail_budget", "openrouter_workspace_budget" -> fault(Why.Limit, "A budget in your $n account is used up. Raise it on the $n website, then try again.$KEPT")
                    else -> when (code) {
                        402 -> account().account.let { if (it?.spent == true) limit(it.limit) else credit }
                        403 -> fault(Why.Message, "$n or the company that runs the model did not accept this message.$quote")
                        else -> null
                    }
                }
            }
        }
    }
}
