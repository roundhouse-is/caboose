package app.caboose.calls

import app.caboose.agent.Catalog
import app.caboose.agent.Caps
import app.caboose.data.Settings
import app.caboose.messages.Limits
import app.caboose.messages.Redact
import app.caboose.net.ChatEvent
import app.caboose.net.Rh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*

/** "Write one for me". The system text never changes; the name and the time sit in the one user turn. No number goes in. */
object CallPrompt {
    const val SYSTEM = "The owner of this phone missed a call and wants to text the caller. " +
        "Write that one text message and nothing else: no quotes, no greeting line, no signature. " +
        "Keep it short, plain and friendly, under 200 characters. " +
        "Do not invent a reason for missing the call, a time or a promise."

    fun messages(name: String, localTime: String): JsonArray = JsonArray(listOf(
        buildJsonObject { put("role", "system"); put("content", SYSTEM) },
        buildJsonObject { put("role", "user"); put("content", "Caller: $name\nMissed at: $localTime, local time") },
    ))

    /** Hidden without a gateway, or when the loaded list has no model for it. */
    fun offered(s: Settings) = s.url.isNotBlank() && Caps.of(Catalog.models, s).drafting

    /** One gateway call. Null on any failure, and the template stays. */
    suspend fun write(s: Settings, name: String, localTime: String): String? = try {
        val sb = StringBuilder()
        withTimeout(45_000) { Rh(s).chat(s.chatModel, messages(name, localTime), null, "calls", maxTokens = 400) { if (it is ChatEvent.Delta) sb.append(it.text) } }
        sb.toString().trim().trim('"').take(Limits.MAX_DRAFT).ifBlank { null }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) { null } catch (e: CancellationException) { throw e } catch (e: Exception) {
        if (app.caboose.BuildConfig.DEBUG) android.util.Log.d("CabooseCall", "wording failed ${Redact.throwable(e, listOf(name))}")
        null
    }
}
