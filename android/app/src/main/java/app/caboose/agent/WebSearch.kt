package app.caboose.agent

import app.caboose.net.Http
import app.caboose.net.RhException
import app.caboose.net.whole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

/**
 * The search engine asked for a check that only a person can do, or refused, or gave no answer at all, which is how it goes on after many
 * searches. That is not the same as finding nothing. [silence] is the fault of the connection in the last case.
 */
class SearchRefused(val silence: java.io.IOException? = null) : java.io.IOException(SAYS, silence), app.caboose.net.Told {
    companion object { const val SAYS = "The web search does not answer right now." }
}

/**
 * Web search without an account. When the engine turns the phone away, its check is left alone: Wikipedia's own search answers instead,
 * and every result says so.
 */
object WebSearch {
    const val WIKIPEDIA_ONLY = "The web search does not answer right now, so only Wikipedia was searched."
    /** When the engine answered some of the searches of one report. */
    const val SOME_WIKIPEDIA = "The web search did not answer a part of the searches, so those used only Wikipedia."
    /**
     * For the model: without it, it searches again, starts helpers, or sends the user to a site that it could have read itself. The weather
     * has an address of its own here, because sites with a forecast draw it with scripts or bury it under addresses nobody can guess.
     */
    const val STILL_READS = "Do not search again, and start no helpers and no research: they use the same search. What still works is web_fetch with the address of a page, so do not answer yet and do not ask which site. " +
        "Weather of a town you know the coordinates of: https://api.open-meteo.com/v1/forecast?latitude=48.21&longitude=16.37&timezone=auto&forecast_days=10&current=temperature_2m,weather_code&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_gusts_10m_max. " +
        "Sport and other facts: the Wikipedia page of the season or the subject. Anything else: the front page of a fitting site, then the links you get there, because an address below it that you only guess mostly does not exist. If a page does not show the answer, open another site of its kind. " +
        "When you have the whole answer, end it with a short source in the language of the answer, like Source: Open-Meteo or Quelle: Open-Meteo, and do not mention the search: the user sees that above the answer. Only when something is missing because of the search, say so in one short sentence."
    private const val MAX = 6
    private const val UA = "Mozilla/5.0 (Android 15; Mobile) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36"
    private val http by lazy { Http.client.newBuilder().connectTimeout(4, TimeUnit.SECONDS).callTimeout(10, TimeUnit.SECONDS).build() }
    private const val REST_MS = 5 * 60_000L
    internal const val OFFLINE = "The web cannot be reached from this phone right now. Check the connection."

    suspend fun hits(q: String): List<Builtins.Hit> = orWikipedia({ rest.ask { web(q) } }, { wikipedia(q) }, rest::sure)
    private val rest = Rest()

    internal suspend fun orWikipedia(web: suspend () -> List<Builtins.Hit>, wikipedia: suspend () -> List<Builtins.Hit>, connected: () -> Unit = {}): List<Builtins.Hit> = try { web() } catch (e: SearchRefused) {
        // When Wikipedia gives no answer either, the phone has no connection, and no page can be read.
        val w = try { wikipedia() } catch (c: CancellationException) { throw c } catch (x: Exception) { if (e.silence != null && x is java.io.IOException && x !is RhException) throw RhException(OFFLINE); emptyList() }
        connected()
        w.map { it.copy(wikipediaOnly = true) }.ifEmpty { throw e }
    }

    /**
     * An engine that turned the phone away or gave no answer is left alone for five minutes. Only the first search waits for it, and more
     * of them would keep it shut for longer.
     */
    internal class Rest(private val now: () -> Long = System::currentTimeMillis) {
        @Volatile private var last: SearchRefused? = null
        @Volatile private var until = 0L
        /** A moment ago, so another search would end the same way. */
        val away get() = now() < until
        /** The connection works, so it is the engine. */
        fun sure() { if (last != null && until == 0L) until = now() + REST_MS }
        suspend fun ask(web: suspend () -> List<Builtins.Hit>): List<Builtins.Hit> {
            last?.let { if (away) throw it }
            last = null; until = 0L
            return try { web() } catch (e: java.io.IOException) { throw (e as? SearchRefused ?: SearchRefused(e)).also { last = it } }
        }
    }

    private suspend fun web(q: String): List<Builtins.Hit> {
        val rq = Request.Builder().url("https://html.duckduckgo.com/html/").header("User-Agent", UA).post(FormBody.Builder().add("q", q).build()).build()
        return http.newCall(rq).whole { r ->
            if (r.code in 500..599) throw SearchRefused()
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

    /** In English, and in the language of the phone, since a question finds little in another one. Both lead on their first results. */
    private suspend fun wikipedia(q: String): List<Builtins.Hit> = coroutineScope {
        val all = listOf("en", java.util.Locale.getDefault().language).distinct().map { l -> async { runCatchingIo { wikipedia(q, l) } } }.awaitAll()
        all.firstOrNull { it.isSuccess } ?: all.first().getOrThrow()
        mixed(all.mapNotNull { it.getOrNull() })
    }
    private suspend fun <T> runCatchingIo(f: suspend () -> T): Result<T> = try { Result.success(f()) } catch (e: java.io.IOException) { Result.failure(e) }
    internal fun mixed(l: List<List<Builtins.Hit>>) = (0 until MAX).flatMap { i -> l.mapNotNull { it.getOrNull(i) } }.take(MAX)

    private suspend fun wikipedia(q: String, language: String): List<Builtins.Hit> {
        val url = "https://$language.wikipedia.org/w/api.php?action=query&list=search&format=json&formatversion=2".toHttpUrl().newBuilder()
            .addQueryParameter("srsearch", q.take(300)).addQueryParameter("srlimit", "$MAX").build()
        // The address rules of Wikipedia ask an app to name itself.
        return http.newCall(Request.Builder().url(url).header("User-Agent", "Caboose (Android app)").build()).whole { r ->
            if (!r.isSuccessful) throw RhException("Wikipedia is unavailable (${r.code}).")
            parseWikipedia(withContext(Dispatchers.IO) { r.body!!.string() }, language)
        }
    }

    internal fun parseWikipedia(json: String, language: String = "en"): List<Builtins.Hit> {
        val found = ((Json.parseToJsonElement(json) as? JsonObject)?.get("query") as? JsonObject)?.get("search") as? JsonArray
        return found.orEmpty().mapNotNull { e ->
            val o = e.jsonObject
            val title = o["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val page = "https://$language.wikipedia.org/wiki".toHttpUrl().newBuilder().addPathSegment(title.replace(' ', '_')).build().toString()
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
