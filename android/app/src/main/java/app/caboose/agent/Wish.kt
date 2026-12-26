package app.caboose.agent

import app.caboose.data.ChatDao
import app.caboose.data.Message
import app.caboose.data.Settings
import app.caboose.documents.DocWrite
import app.caboose.net.Rh
import app.caboose.net.Decide
import app.caboose.net.Scored
import app.caboose.net.ToolCall
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a message can ask for that only a tool gives. The first that holds is taken. [at]: from here on the answer of the decision model is yes. It comes from the gap that was measured, see docs/design/no-modes.md. */
enum class Wish(val tool: String, val at: Double, val question: String) {
    Picture("image_generate", 0.6, "Does the person ask for a picture to be made, or for the picture in this chat to be changed? A picture is a drawing, a painting, a photo, a logo or another image. A chart, a diagram or a table is not a picture. Describing, finding, explaining or sending a picture does not count, and neither does advice on how to make one."),
    /** The tool is offered only when somebody can speak, so it is asked only then. An address is needed: reading out an answer is the model's own call. */
    Read(ReadOut.NAME, 0.5, "Does the person want to hear something, a web page, a document or an answer, read aloud, and does the message give a web address, a link or a page for it? Read it to me, read me this page, read this out and I want to listen to it count. A question about what a page says does not, and neither does a wish to read something oneself."),
    Report("research", 0.5, "Does the person ask for research to be done for them now: a thorough study of one subject in the world from many published sources, or a report on it? Comparing offers or products, planning something, making a list, or finding out several facts does not count. Advice on how to do research or how to write does not count. Writing down what they tell about themselves, such as their week, their work or their notes, does not count, also when they call it a report."),
    // Before search: a yes to the weather is answered by its own tool, which searches by itself when it must.
    Weather(app.caboose.weather.WeatherTool.NAME, 0.5, "Does the person ask about the weather: a forecast, the temperature, rain, snow or wind, now or on coming days? What a photo or a picture shows does not count."),
    // Before search too: what is open near somebody is looked for on the web once it is known where they are. The question also holds for "the user", as a voice model writes it.
    Place(app.caboose.place.PlaceTools.READ, 0.75, "To answer the message, must one know where the person, who may be called the user, is right now? It is so when it asks for their location or their phone's, or for something here, around or near them, such as an open shop, without naming a place. A message that names the town, area or address it is about does not count, and neither do the time, the date, words to translate, or a question about where something else is or was."),
    Search("web_search", 0.5, "Does the person ask to look something up on the web, or ask for facts about the world that change with time, such as news, prices, scores or opening hours? Their own calendar, messages, files and chats are not on the web. Neither is what a photo or a picture shows, such as the weather in it, or a price or a time on a sign in it: that is read from the picture. General knowledge, opinions, writing and arithmetic need no web."),
}

/** What the decision model said about a message: the [wish] that a tool has to answer, and whether a [document] is asked for, which is only said to the person. */
data class Heard(val wish: Wish?, val document: Boolean = false) {
    /** What to show while nothing has come from the model. It says what was asked for, not that the model writes already: that is not known. */
    val line get() = WAITING.takeIf { document && wish == null }

    companion object {
        const val WAITING = "Thinking about the document"
        const val DOCUMENT = "Document"
        /** Those who asked for one got 0.45 to 0.95, any other message 0.17 at most. A no here only leaves the usual line. */
        const val AT = 0.5
        const val QUESTION = "Does the person ask for a document to be written now, or for the document of this chat to be changed? A document is a longer text to keep, print or send as a file, such as a letter, a report, a checklist or a table. A short message, a translation, a rewrite of a sentence, an explanation or a question about a document does not count."
    }
}

/**
 * Whether a message has to be answered with a tool. The model may use it by itself, and mostly does. This is for when it does not: then the app
 * makes the call, as it does for a pick by hand. It is asked while the model starts to answer, so it seldom costs time.
 */
object Wishes {
    /** From the start of the turn. Later than this the answer is shown as it comes. */
    const val WAIT_MS = 1_500L

    /** One request for all of [which], and for a document when the chat [writes] them. [seen] is what the message may be about, see [seen]. */
    suspend fun of(s: Settings, text: String, which: List<Wish>, writes: Boolean, seen: List<String>): Heard {
        if (text.isBlank() || which.isEmpty() && !writes) return Heard(null)
        val questions = buildJsonObject { which.forEach { put(it.name, Decide.noul(it.question)) }; if (writes) put(Heard.DOCUMENT, Decide.noul(Heard.QUESTION)) }
        val said = Decide.of(s).scores(questions, buildJsonObject { put("message", text.take(1_500)); seen.forEach { put(it, true) } }, WAIT_MS, "interactive")
        return Heard(of(text, which, said), document(said))
    }

    /** No words stand in for the decision model here: without it the app does not know. */
    fun document(said: Scored) = said is Scored.Of && (said.p(Heard.DOCUMENT) ?: 0.0) >= Heard.AT

    /** The photos and pictures of [history], and whether the chat has a [document], said for the decision model, which sees the words of the message only. */
    fun seen(history: List<Message>, document: Boolean = false): List<String> {
        val photos = history.filter { it.role == "user" && it.kind == "image" && it.mediaPath != app.caboose.data.ChatFiles.DELETED }
        return listOfNotNull(
            if (photos.isEmpty()) null else if (photos.last() === history.lastOrNull { it.role == "user" }) "the message has a photo attached" else "the chat has a photo",
            "the chat has a picture".takeIf { ImageChange.latest(history) != null },
            "the chat has a document".takeIf { document },
        )
    }

    fun of(text: String, which: List<Wish>, said: Scored): Wish? = which.sorted().firstOrNull { w -> if (said is Scored.Of) (said.p(w.name) ?: 0.0) >= w.at else words(w, text) }

    /** The last fallback, when no decision model answers: the person says it in so many words. Nothing is read into a question. */
    fun words(w: Wish, text: String): Boolean = asked.getValue(w).any { it.containsMatchIn(text) } && (w != Wish.Picture || !figures.containsMatchIn(text))

    private val search = listOf(
        "(search|check|browse|look( it| this| that| them)? up (on|in)|look (on|in)) (the )?(web|internet|net)\\b", "\\b(search|look|check|find)\\b.{0,60}\\bonline\\b", "\\b(google|duckduckgo) (it|this|that|for)\\b", "\\bweb search\\b",
        "\\b(such|suche|sucht|schau|schaue|guck|finde?)\\b.{0,60}\\b(im (internet|netz|web)|online)\\b", "\\b(googel|googele|google) (mal|nach|das|bitte)\\b",
        "\\b(cherche|cherchez|recherche|regarde|trouve)\\b.{0,60}\\b(sur (internet|le web|le net)|en ligne)(?!\\p{L})",
        "\\b(busca|buscar|búscalo|mira|consulta)(?!\\p{L}).{0,60}\\b(en (internet|la web|línea)|en la red)(?!\\p{L})",
        "\\b(procura|procure|pesquisa|pesquise|busque|veja)\\b.{0,60}\\b(na (internet|web|net)|online)\\b", "\\b(cerca|cercami|guarda|controlla)\\b.{0,60}\\b(su internet|sul web|in rete|online)\\b",
        "\\b(zoek|kijk)\\b.{0,60}\\b(op (internet|het web)|online)\\b", "\\b(sök|søk|søg|leta|etsi|hae)(?!\\p{L}).{0,60}(nätet|nettet|internet|netistä|verkosta|online)",
        "(poszukaj|wyszukaj|sprawdź|znajdź).{0,60}(w internecie|w sieci|online)", "(vyhledej|najdi|podívej se).{0,60}(na internetu|na webu|online)",
        "(найди|поищи|посмотри|загугли|знайди|пошукай).{0,60}(в интернете|в сети|онлайн|в інтернеті)", "([iİ]nternette|web'?de|online).{0,60}(ara|bak|araştır)",
        "(ネット|ウェブ|web|インターネット|オンライン)で.{0,30}(検索|調べ|探)", "(上网|在网上|网上|上網|網上).{0,30}(搜|查|找)", "(인터넷|웹|온라인)(에서|으로)?.{0,30}(검색|찾아|알아)",
        "(ابحث|بحث|دور).{0,60}(الإنترنت|الانترنت|الويب|النت)", "(इंटरनेट|वेब|ऑनलाइन) (पर|में).{0,60}(खोज|ढूंढ|ढूँढ|देख|सर्च)",
    )
    /** An order, so it stands at the start. */
    private const val ASK = "^\\W*(hey |hi |ok |now |please |can you |could you |would you |will you |i want you to |i'd like you to )*"
    private val picture = listOf(
        ASK + "(draw|paint|sketch|illustrate)\\b", ASK + "(make|create|generate|design|render|give|show)\\b.{0,30}\\b(picture|image|drawing|painting|illustration|photo|logo|wallpaper|sketch)\\b(?! (of my|book|from (the|my)))",
        "^\\W*(bitte |kannst du |könntest du )*(zeichne?|male?)\\b", "^\\W*(bitte |kannst du |könntest du )*(erstelle?|mach|mache|erzeuge?|generiere?)\\b.{0,30}\\b(bild|zeichnung|logo|foto)\\b",
        "^\\W*(dessine|peins)(?!\\p{L})", "^\\W*(crée|fais|génère)(?!\\p{L}).{0,30}\\b(image|dessin|logo|photo)\\b", "^\\W*(dibuja|dibújame|pinta|píntame)(?!\\p{L})", "^\\W*(crea|haz|genera|hazme)\\b.{0,30}\\b(imagen|dibujo|logo|foto)\\b",
        "^\\W*(desenha|desenhe|pinta|pinte)\\b", "^\\W*(cria|crie|faz|faça|gera|gere)(?!\\p{L}).{0,30}\\b(imagem|desenho|logo|foto)\\b", "^\\W*(disegna|disegnami|dipingi)\\b", "^\\W*(crea|genera|fai|fammi)\\b.{0,30}\\b(immagine|disegno|logo|foto)\\b",
        "^\\W*(teken|schilder)\\b", "^\\W*(rita|måla|tegn|mal|piirrä)(?!\\p{L})", "^\\W*(narysuj|namaluj)(?!\\p{L})", "^\\W*(nakresli|namaluj)(?!\\p{L})", "^\\W*(нарисуй|намалюй)(?!\\p{L})", "(resim|resmi|resmini) (çiz|yap|oluştur)",
        "(絵|イラスト|画像|ロゴ).{0,6}(描いて|作って|生成)", "(画一|画个|画幅|畫一|畫個|生成.{0,12}(图|圖))", "(그림|이미지|로고).{0,8}(그려|만들어)", "^\\W*(ارسم|ارسمي)", "(चित्र|तस्वीर).{0,8}(बनाओ|बनाइए|बना दो)",
    )
    /** A figure is shown from its numbers, and some pictures are a way of speaking. */
    private val figures = Regex("\\b(in words|chart|graph|plot|table|diagram|conclusions?|line between|diagramm|tabelle|graphique|tableau|gráfico|gráfica|tabla|tabela|grafico|tabella|grafiek|tabel)\\b", RegexOption.IGNORE_CASE)
    private val report = listOf(
        ASK + "(research|investigate)\\b(?! (papers?|methods?|questions?|is|are)\\b)", ASK + "(do|run|start|make)\\b.{0,20}\\b(research|deep dive)\\b", ASK + "(write|make|prepare|give me)\\b.{0,20}\\bresearch report\\b",
        "^\\W*(bitte |kannst du |könntest du )*(recherchiere?)\\b", "^\\W*(fais|lance)\\b.{0,20}\\brecherches? (approfondies?|complètes?|sur)", "^\\W*(investiga|investígame)(?!\\p{L})", "^\\W*(pesquisa|pesquise) a fundo", "^\\W*(faz|faça)(?!\\p{L}).{0,12}\\bpesquisa (completa|profunda|detalhada)", "araştırma yap\\W*$", "(गहरा|गहन) शोध (करो|कीजिए|करें)", "^\\W*(fai|fammi)\\b.{0,12}\\bricerca\\b",
        "^\\W*(doe|maak)\\b.{0,12}\\bonderzoek\\b", "^\\W*(gör|gjør|lav)(?!\\p{L}).{0,20}(research|efterforskning|undersökning|undersøkelse|undersøgelse)", "^\\W*(zbadaj|przygotuj raport)(?!\\p{L})", "^\\W*(исследуй|проведи исследование|досліди)", "(詳しく|徹底的に)(調査|調べ)", "(深入|全面)(研究|调查|調查|调研)", "(자세히|심층) ?(조사|연구)",
    )
    private const val NOW = "( right now| now| currently| exactly| at| gerade| jetzt| eigentlich| hier| denn| genau)*\\W*$"
    private val place = listOf(
        ASK + "(tell me |show me |check |find out )?(where (am i|i am|is my phone))" + NOW, ASK + "(what is|what's|get|show|show me|tell me|give me|find|check|read)\\b.{0,12}\\b(my|this) (phone('s)? |current |exact |gps )*(location|position)" + NOW,
        "^\\W*(bitte |kannst du |sag mir |zeig mir |weißt du,? )*wo (bin ich|ich( gerade| jetzt)? bin|ist mein (handy|telefon))" + NOW, "^\\W*(bitte |kannst du |könntest du )*(zeige?|sage?|gib|finde|lies|wie ist|was ist)\\b.{0,8}\\b(mein(en|e)?|den) (aktuellen? |genauen? )*(standort|position)( meines handys)?" + NOW,
        "^\\W*où (suis-je|je suis)\\W*$", "^\\W*dónde estoy( ahora( mismo)?)?\\W*$", "^\\W*(dove (sono|mi trovo))( ora| adesso)?\\W*$",
    )
    private val asked = mapOf(Wish.Picture to picture, Wish.Report to report, Wish.Search to search, Wish.Place to place, Wish.Weather to emptyList(), Wish.Read to emptyList()).mapValues { (_, l) -> l.map { Regex(it, RegexOption.IGNORE_CASE) } }
}

/**
 * One turn that may owe the person a tool call. While one is [owed] nothing is shown, since an answer without it would look like one with it.
 * [asked] runs beside the first round and is known before the first word is shown. [keep] marks a message that needs the web, so that its
 * answer is checked like that to a pick by hand.
 */
class FirstTool(picked: Wish?, asked: Deferred<Heard>?, private val mayRead: Boolean = true, private val keep: suspend () -> Unit) {
    private var wish = picked
    private var open = true
    private var asked: Deferred<Heard>? = asked
    private val blind = setOf(Wish.Search.tool, Wish.Weather.tool, "device_info")
    val owed get() = wish != null

    /** Whether [delta] of the answer has to wait. */
    suspend fun holds(delta: String): Boolean {
        val a = asked
        if (open && a != null && delta.isNotBlank()) { open = false; wish = a.await().wish; if (wish == Wish.Search) keep() }
        return owed
    }

    /** The model began to split a job although the person wants a report. That is for research, which shows its plan before it starts. [tried]: this turn has called it already. */
    suspend fun reports(calls: List<ToolCall>, tried: Boolean = false) = !tried && calls.any { it.name == "delegate" } && asked?.await()?.wish == Wish.Report

    /** The model began with the web, the weather or the battery and network for where the person is, which none of them says. [tried]: this turn has read the position, or could not. */
    suspend fun locates(calls: List<ToolCall>, tried: Boolean) = !tried && calls.isNotEmpty() && calls.all { it.name in blind } && asked?.await()?.wish == Wish.Place

    /** What can be said about the message while the model is silent. Null when there is nothing to say, and after the first round. */
    suspend fun line(): String? = if (open) asked?.await()?.line else null

    /** At the end of a round: the wish that was decided, or that held back the text. The model has had its chance, so nothing is held from here on. */
    suspend fun release(): Wish? {
        val first = open
        open = false
        val a = asked
        if (first && wish == null && mayRead && a != null) {
            val decided = a.await().wish
            if (decided == Wish.Read) wish = decided
            if (wish == Wish.Search) keep()
        }
        return wish.also { wish = null }
    }

    companion object {
        /** [has]: the chat has the tool with this name. Only a chat turn asks, and not about a message that already says what it is. A photo that comes along can only be changed. [document]: the chat has one. */
        fun of(dao: ChatDao, s: Settings, action: Action, history: List<Message>, texts: List<String>, passing: Boolean, document: Boolean, has: (String) -> Boolean): FirstTool {
            val m = history.lastOrNull { it.role == "user" }
            val photo = m?.kind == "image"
            val text = texts.last()
            val able = Wish.entries.filter { has(it.tool) && (!photo || it == Wish.Picture) && (!passing || it != Wish.Report) && (it != Wish.Read || PageReading.address(text).isNotEmpty()) }
            val ask = (action == Action.Main || action == Action.Live) && m != null && (photo || m.mediaPath == null)
            return FirstTool(Wish.Search.takeIf { it in able && Modes.searches(m?.mediaPath) }, if (ask) ContextEngine.scope.async { Wishes.of(s, text, able, has(DocWrite.NAME), Wishes.seen(history, document)) } else null, mayRead = Wish.Read in able) {
                withContext(Dispatchers.IO) { dao.update(m!!.copy(mediaPath = Modes.FOUND)) }
            }
        }

        /** The call that the model left out. */
        suspend fun call(w: Wish, s: Settings, texts: List<String>, session: String, guardTool: String? = null) = ToolCall("${w.tool}-${System.nanoTime().toString(36)}", w.tool, buildJsonObject {
            when (w) {
                Wish.Picture -> put("prompt", texts.last())
                Wish.Read -> put("source", PageReading.address(texts.last()))
                Wish.Report -> put("question", SearchCheck.query(Rh(s), s, texts, session, SearchCheck.ASK))
                Wish.Search -> put("query", SearchCheck.query(Rh(s), s, texts, session))
                Wish.Place -> {}
                Wish.Weather -> SearchCheck.place(Rh(s), s, texts, session).takeIf { it.isNotEmpty() }?.let { put("place", it) }
            }
        }.toString(), guardTool)
    }
}
