package app.caboose.net

import app.caboose.agent.Catalog
import app.caboose.data.ModelServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** What an embedding model said. */
sealed interface Embedded {
    /** One for each text, in their order and each of length 1, so that a product of two says how alike they are. */
    class Of(val vectors: List<FloatArray>) : Embedded
    /** This model cannot do it, or not for these texts. */
    data object Refused : Embedded
    /** Late, busy or away: worth another try later. */
    data object Busy : Embedded
}

/** The client for embeddings on one server. */
class Embed(private val server: ModelServer, private val path: String) {
    suspend fun of(model: String, texts: List<String>, limitMs: Long, intent: String): Embedded {
        val body = buildJsonObject { put("model", model); put("input", JsonArray(texts.map(::JsonPrimitive))) }
        fun rq() = Request.Builder().url(server.url.trimEnd('/') + path)
            .apply { if (Catalog.roundhouse(server.url)) header("x-roundhouse-intent", intent); if (server.key.isNotEmpty()) header("Authorization", "Bearer ${server.key}") }
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return try {
            Http.client.newBuilder().callTimeout(limitMs, TimeUnit.MILLISECONDS).build().newCall(rq()).await().reading { r ->
                if (r.code in LATER) return Embedded.Busy
                if (!r.isSuccessful) return Embedded.Refused
                read(withContext(Dispatchers.IO) { r.body.string() }, texts.size)?.let(Embedded::Of) ?: Embedded.Refused
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { Embedded.Busy }
    }

    companion object {
        private val LATER = setOf(401, 402, 403, 408, 429, 502, 503, 504)

        internal fun read(body: String, count: Int): List<FloatArray>? = runCatching {
            val rows = Json.parseToJsonElement(body).jsonObject.getValue("data").jsonArray.map { it.jsonObject }
            val all = rows.mapIndexed { i, o -> (o["index"]?.jsonPrimitive?.intOrNull ?: i) to o.getValue("embedding").jsonArray.let { a -> FloatArray(a.size) { a[it].jsonPrimitive.float } } }
                .sortedBy { it.first }.map { unit(it.second)!! }
            // A model that only rates texts sends one number for each.
            all.takeIf { it.size == count && it.all { v -> v.size > 1 && v.size == it[0].size } }
        }.getOrNull()

        private fun unit(v: FloatArray): FloatArray? {
            val n = sqrt(v.sumOf { it.toDouble() * it })
            return if (n > 0 && n.isFinite()) FloatArray(v.size) { (v[it] / n).toFloat() } else null
        }
    }
}
