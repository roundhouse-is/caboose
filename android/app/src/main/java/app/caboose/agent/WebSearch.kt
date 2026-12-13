package app.caboose.agent

import app.caboose.net.Http
import app.caboose.net.RhException
import app.caboose.net.whole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/** The search engine asked for a check that only a person can do, or refused. That is not the same as finding nothing. */
class SearchRefused : java.io.IOException("The search engine turned this phone away for now. Try again later."), app.caboose.net.Told

/**
 * Web search without an account. When the engine turns the phone away, its check is left alone: Wikipedia's own search answers instead,
 * and every result says so.
 */
object WebSearch {
    const val WIKIPEDIA_ONLY = "The search engine turned this phone away for now, so only Wikipedia was searched."
    /** When the engine answered some of the searches of one report. */
    const val SOME_WIKIPEDIA = "The search engine turned this phone away for a part of the searches, so those used only Wikipedia."
    /** For the model: without it, it sends the user to a news site that it could have read itself. */
    const val STILL_READS = "Pages can still be read. Do not answer yet and do not ask which site: call web_fetch now on a fitting site you know, such as the front page of a news site, then answer from it and say where it is from."
    private const val MAX = 6
    private const val UA = "Mozilla/5.0 (Android 15; Mobile) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36"
    private val http by lazy { Http.client.newBuilder().callTimeout(20, TimeUnit.SECONDS).build() }

    suspend fun hits(q: String): List<Builtins.Hit> = orWikipedia({ web(q) }, { wikipedia(q) })

    internal suspend fun orWikipedia(web: suspend () -> List<Builtins.Hit>, wikipedia: suspend () -> List<Builtins.Hit>): List<Builtins.Hit> = try { web() } catch (e: SearchRefused) {
        val w = try { wikipedia() } catch (c: CancellationException) { throw c } catch (_: Exception) { emptyList() }
        w.map { it.copy(wikipediaOnly = true) }.ifEmpty { throw e }
    }

    private suspend fun web(q: String): List<Builtins.Hit> {
        val rq = Request.Builder().url("https://html.duckduckgo.com/html/").header("User-Agent", UA).post(FormBody.Builder().add("q", q).build()).build()
        return http.newCall(rq).whole { r ->
            if (r.code in 500..599) throw RhException("Search is unavailable (${r.code}).")
            val html = withContext(Dispatchers.IO) { r.body!!.string() }
            if (refused(r.code, html)) throw SearchRefused()
            parse(html)
        }
    }

    /** A check for people comes as 202, or as a page with its own script. Any 4xx is a refusal as well. */
    internal fun refused(code: Int, html: String) = code == 202 || code in 400..499 || "anomaly-modal" in html

    internal fun parse(html: String): List<Builtins.Hit> {
        val links = Regex("""class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL).findAll(html).toList()
        val snips = Regex("""class="result__snippet"[^>]*>(.*?)</a>""", RegexOption.DOT_MATCHES_ALL).findAll(html).toList()
        return links.take(MAX).mapIndexed { i, m ->
            var u = m.groupValues[1].replace("&amp;", "&")
            if (u.contains("uddg=")) u = URLDecoder.decode(u.substringAfter("uddg=").substringBefore("&"), "UTF-8")
            if (u.startsWith("//")) u = "https:$u"
            Builtins.Hit(Builtins.stripHtml(m.groupValues[2]), u, snips.getOrNull(i)?.let { Builtins.stripHtml(it.groupValues[1]) }.orEmpty())
        }
    }

    private suspend fun wikipedia(q: String): List<Builtins.Hit> {
        val url = "https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&formatversion=2".toHttpUrl().newBuilder()
            .addQueryParameter("srsearch", q.take(300)).addQueryParameter("srlimit", "$MAX").build()
        // The address rules of Wikipedia ask an app to name itself.
        return http.newCall(Request.Builder().url(url).header("User-Agent", "Caboose (Android app)").build()).whole { r ->
            if (!r.isSuccessful) throw RhException("Wikipedia is unavailable (${r.code}).")
            parseWikipedia(withContext(Dispatchers.IO) { r.body!!.string() })
        }
    }

    internal fun parseWikipedia(json: String): List<Builtins.Hit> {
        val found = ((Json.parseToJsonElement(json) as? JsonObject)?.get("query") as? JsonObject)?.get("search") as? JsonArray
        return found.orEmpty().mapNotNull { e ->
            val o = e.jsonObject
            val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val page = "https://en.wikipedia.org/wiki".toHttpUrl().newBuilder().addPathSegment(title.replace(' ', '_')).build().toString()
            Builtins.Hit(title, page, Builtins.stripHtml(o["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty()))
        }
    }

    /** The results as the model reads them. */
    fun text(h: List<Builtins.Hit>): String {
        if (h.isEmpty()) return "No results."
        val list = h.mapIndexed { i, x -> "${i + 1}. ${x.title}\n   ${x.url}\n   ${x.snippet}" }.joinToString("\n")
        return if (h.any { it.wikipediaOnly }) "$WIKIPEDIA_ONLY If these results answer the question, answer from them. If not: $STILL_READS\n$list" else list
    }
}
