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
        return (if (ok) ContractReading.read<Met>(text) else null)
            ?: throw Refused(Refusal.read(text))
    }

    /** The line of a phone that has a key from [meet], and null for every other key. That of a real computer never goes out without a lock. */
    fun with(key: String): ComputerLine? = if (KEY.matches(key)) Known(key) else null

    private inner class Known(private val key: String) : ComputerLine {
        private suspend fun ask(path: String, body: String? = null) = Http.client.newCall(Request.Builder().url("$door/caboose/$path").header("Authorization", "Bearer $key")
            .apply { body?.let { post(it.toRequestBody("application/json".toMediaType())) } }.build()).await().reading { r -> withContext(Dispatchers.IO) { r.body.string() } }

        override suspend fun hello() = ContractReading.read<ComputerHello>(ask("hello"))
        override suspend fun state(contract: Int) = ContractReading.read<ComputerState>(ask("$contract/state"))
        override suspend fun call(contract: Int, call: ComputerCall, id: String) =
            ContractReading.read<ComputerAnswered>(ask("$contract/call", Json.encodeToString(ComputerCalled(id, call))))?.takeIf { it.id == id }?.result
    }

    private companion object {
        /** As the pretend program makes them. The key of a real computer is a text in JSON. */
        val KEY = Regex("[0-9a-f]{64}")
    }
}
