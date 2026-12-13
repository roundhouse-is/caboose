package app.caboose.agent

import app.caboose.data.ChatDao
import app.caboose.data.Message
import app.caboose.data.Settings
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
    Report("research", 0.7, "Does the person ask for research to be done for them now: a thorough study of a subject in the world from many published sources? A question that one search or a short answer settles does not count. Advice on how to do research does not count. A text or report about their own life, work or notes does not count."),
    Search("web_search", 0.5, "Does the person ask to look something up on the web, or ask for facts about the world that change with time, such as news, prices, scores, opening hours or the weather? Their own calendar, messages, files and chats are not on the web. General knowledge, opinions, writing and arithmetic need no web."),
}

/**
 * Whether a message has to be answered with a tool. The model may use it by itself, and mostly does. This is for when it does not: then the app
 * makes the call, as it does for a pick by hand. It is asked while the model starts to answer, so it seldom costs time.
 */
object Wishes {
    /** From the start of the turn. Later than this the answer is shown as it comes. */
    const val WAIT_MS = 1_500L

    /** One request for all of [which]. [drawn]: there is a picture in the chat that the message may be about. */
    suspend fun of(s: Settings, text: String, which: List<Wish>, drawn: Boolean): Wish? = if (text.isBlank() || which.isEmpty()) null else
        of(text, which, Decide.of(s).scores(buildJsonObject { which.forEach { put(it.name, Decide.noul(it.question)) } }, buildJsonObject { put("message", text.take(1_500)); if (drawn) put("the chat has a picture", true) }, WAIT_MS, "interactive"))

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
        "(найди|поищи|посмотри|загугли|знайди|пошукай).{0,60}(в интернете|в сети|онлайн|в інтернеті)", "(internette|web'?de|online).{0,60}(ara|bak|araştır)",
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
    private val asked = mapOf(Wish.Picture to picture, Wish.Report to report, Wish.Search to search).mapValues { (_, l) -> l.map { Regex(it, RegexOption.IGNORE_CASE) } }
}

/**
 * One turn that may owe the person a tool call. While one is [owed] nothing is shown, since an answer without it would look like one with it.
 * [asked] runs beside the first round and is known before the first word is shown. [keep] marks a message that needs the web, so that its
 * answer is checked like that to a pick by hand.
 */
class FirstTool(picked: Wish?, private var asked: Deferred<Wish?>?, private val keep: suspend () -> Unit) {
    private var wish = picked
    val owed get() = wish != null

    /** Whether [delta] of the answer has to wait. */
    suspend fun holds(delta: String): Boolean {
        val w = asked
        if (w != null && delta.isNotBlank()) { asked = null; wish = w.await(); if (wish == Wish.Search) keep() }
        return owed
    }

    /** At the end of a round: the wish for which text was held back. The model has had its chance, so nothing is held from here on. */
    fun release(): Wish? { asked = null; return wish.also { wish = null } }

    companion object {
        /** [has]: the chat has the tool with this name. Only a chat turn asks, and not about a message that already says what it is. A photo that comes along can only be changed. */
        fun of(dao: ChatDao, s: Settings, action: Action, history: List<Message>, texts: List<String>, passing: Boolean, has: (String) -> Boolean): FirstTool {
            val m = history.lastOrNull { it.role == "user" }
            val photo = m?.kind == "image"
            val able = Wish.entries.filter { has(it.tool) && (!photo || it == Wish.Picture) && (!passing || it != Wish.Report) }
            val ask = action == Action.Main && m != null && (photo || m.mediaPath == null)
            return FirstTool(Wish.Search.takeIf { it in able && Modes.searches(m?.mediaPath) }, if (ask) ContextEngine.scope.async { Wishes.of(s, texts.last(), able, photo || ImageChange.latest(history) != null) } else null) {
                withContext(Dispatchers.IO) { dao.update(m!!.copy(mediaPath = Modes.FOUND)) }
            }
        }

        /** The call that the model left out. */
        suspend fun call(w: Wish, s: Settings, texts: List<String>, session: String) = ToolCall("${w.tool}-${System.nanoTime().toString(36)}", w.tool, buildJsonObject {
            when (w) { Wish.Picture -> put("prompt", texts.last()); Wish.Report -> put("question", SearchCheck.query(Rh(s), s, texts, session, SearchCheck.ASK)); Wish.Search -> put("query", SearchCheck.query(Rh(s), s, texts, session)) }
        }.toString())
    }
}
