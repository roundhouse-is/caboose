package app.caboose.computer

import app.caboose.net.Http
import app.caboose.net.await
import app.caboose.net.reading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** The line to a pretend computer: plain HTTP to the address of [ComputerBuild]. It has no lock, so only debug builds have it. */
class PlainLine(private val door: String) {
    /** Not a data class: printing it would show the key. */
    @Serializable class Met(val computer: String, val phone: Int, val key: String, val words: List<String>)

    /** The computer did not take the code. */
    class Refused(val refusal: Refusal?) : IOException("The computer did not take the code")

    /** Meets a computer with a typed code, as [ContractRules.typedCode] gives it. All later requests go to the same address with the key. */
    suspend fun meet(code: String): Met {
        val body = """{"code":"$code","system":"android"}""".toRequestBody("application/json".toMediaType())
        val (ok, text) = Http.client.newCall(Request.Builder().url("$door/plain/connect").post(body).build()).await()
            .reading { r -> r.isSuccessful to withContext(Dispatchers.IO) { r.body.string() } }
        // The decoder's own error would quote the answer, and the key is in it.
        return (if (ok) runCatching { json.decodeFromString<Met>(text) }.getOrNull() else null)
            ?: throw Refused(Refusal.read(text))
    }

    private companion object { val json = Json { ignoreUnknownKeys = true } }
}
