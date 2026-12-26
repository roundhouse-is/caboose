import Foundation

/// What a message can ask for that only a tool gives. The first that holds is taken. The questions, the limits and the words are those of `Wish` on
/// Android, measured there and held to the same sentences, see docs/design/no-modes.md.
nonisolated enum Need: String, CaseIterable, Sendable {
    case picture, read, report, weather, place, search

    var tool: String { switch self { case .picture: "image_generate"; case .read: ReadOut.name; case .report: Research.name; case .weather: WeatherTool.name; case .place: WhereTool.name; case .search: "web_search" } }
    /// From here on the answer of the decision model is yes.
    var limit: Double { switch self { case .picture: 0.6; case .place: 0.75; case .read, .report, .weather, .search: 0.5 } }
    var question: Question {
        let words = switch self {
        case .picture: "Does the person ask for a picture to be made, or for the picture in this chat to be changed? A picture is a drawing, a painting, a photo, a logo or another image. A chart, a diagram or a table is not a picture. Describing, finding, explaining or sending a picture does not count, and neither does advice on how to make one."
        case .read: "Does the person want to hear something, a web page, a document or an answer, read aloud, and does the message give a web address, a link or a page for it? Read it to me, read me this page, read this out and I want to listen to it count. A question about what a page says does not, and neither does a wish to read something oneself."
        case .report: "Does the person ask for research to be done for them now: a thorough study of one subject in the world from many published sources, or a report on it? Comparing offers or products, planning something, making a list, or finding out several facts does not count. Advice on how to do research or how to write does not count. Writing down what they tell about themselves, such as their week, their work or their notes, does not count, also when they call it a report."
        case .weather: "Does the person ask about the weather: a forecast, the temperature, rain, snow or wind, now or on coming days? What a photo or a picture shows does not count."
        // Before search too: what is open near somebody is looked for on the web once it is known where they are. The question also holds for "the user", as a voice model writes it.
        case .place: "To answer the message, must one know where the person, who may be called the user, is right now? It is so when it asks for their location or their phone's, or for something here, around or near them, such as an open shop, without naming a place. A message that names the town, area or address it is about does not count, and neither do the time, the date, words to translate, or a question about where something else is or was."
        case .search: "Does the person ask to look something up on the web, or ask for facts about the world that change with time, such as news, prices, scores or opening hours? Their own calendar, messages, files and chats are not on the web. Neither is what a photo or a picture shows, such as the weather in it, or a price or a time on a sign in it: that is read from the picture. General knowledge, opinions, writing and arithmetic need no web."
        }
        return Question(name: rawValue, words: words)
    }
    /// Asked along with the others when the chat can write documents. It is only said to the person while nothing has come, so a no leaves the
    /// usual line and no words stand in for the decision model.
    static let document = Question(name: "document", words: "Does the person ask for a document to be written now, or for the document of this chat to be changed? A document is a longer text to keep, print or send as a file, such as a letter, a report, a checklist or a table. A short message, a translation, a rewrite of a sentence, an explanation or a question about a document does not count.")
    static func writes(_ said: Scored) -> Bool { (said.chance(document.name) ?? 0) >= 0.5 }

    /// From the start of the turn. Later than this the answer is shown as it comes.
    static let seconds = 1.5

    /// What a question can wish for: only what the chat has a tool for. A photo that comes along can only be changed, what it shows is not on
    /// the web.
    static func able(_ tools: [Tool], photo: Bool) -> [Need] {
        allCases.filter { w in tools.contains { $0.name == w.tool } && (!photo || w == .picture) }
    }
    /// What the decision model reads. It sees the words of the message only, so it is told what else the chat has.
    static func state(_ text: String, photos: Bool, attached: Bool = false, drawn: Bool, document: Bool = false) -> JSON {
        .object([.init("message", .string(String(text.prefix(1_500))))] + (photos ? [.init(attached ? "the message has a photo attached" : "the chat has a photo", .bool(true))] : []) + (drawn ? [.init("the chat has a picture", .bool(true))] : []) + (document ? [.init("the chat has a document", .bool(true))] : []))
    }
    static func of(_ text: String, _ which: [Need], _ said: Scored) -> Need? {
        if case .of = said { return which.first { (said.chance($0.rawValue) ?? 0) >= $0.limit } }
        return which.first { $0.stated(in: text) }
    }

    // MARK: Words

    /// The last fallback, when no decision model answers: the person says it in so many words. Nothing is read into a question.
    private func stated(in text: String) -> Bool {
        func has(_ r: NSRegularExpression) -> Bool { r.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) != nil }
        return switch self {
        case .picture: Self.pictures.contains(where: has) && !has(Self.figures)
        case .read, .weather: false
        case .report: Self.reports.contains(where: has)
        case .place: Self.places.contains(where: has)
        case .search: Self.searches.contains(where: has)
        }
    }
    private static func read(_ s: String) -> NSRegularExpression { try! NSRegularExpression(pattern: s, options: .caseInsensitive) }

    private static let searches = [
        #"(search|check|browse|look( it| this| that| them)? up (on|in)|look (on|in)) (the )?(web|internet|net)\b"#, #"\b(search|look|check|find)\b.{0,60}\bonline\b"#, #"\b(google|duckduckgo) (it|this|that|for)\b"#, #"\bweb search\b"#,
        #"\b(such|suche|sucht|schau|schaue|guck|finde?)\b.{0,60}\b(im (internet|netz|web)|online)\b"#, #"\b(googel|googele|google) (mal|nach|das|bitte)\b"#,
        #"\b(cherche|cherchez|recherche|regarde|trouve)\b.{0,60}\b(sur (internet|le web|le net)|en ligne)(?!\p{L})"#,
        #"\b(busca|buscar|búscalo|mira|consulta)(?!\p{L}).{0,60}\b(en (internet|la web|línea)|en la red)(?!\p{L})"#,
        #"\b(procura|procure|pesquisa|pesquise|busque|veja)\b.{0,60}\b(na (internet|web|net)|online)\b"#, #"\b(cerca|cercami|guarda|controlla)\b.{0,60}\b(su internet|sul web|in rete|online)\b"#,
        #"\b(zoek|kijk)\b.{0,60}\b(op (internet|het web)|online)\b"#, #"\b(sök|søk|søg|leta|etsi|hae)(?!\p{L}).{0,60}(nätet|nettet|internet|netistä|verkosta|online)"#,
        #"(poszukaj|wyszukaj|sprawdź|znajdź).{0,60}(w internecie|w sieci|online)"#, #"(vyhledej|najdi|podívej se).{0,60}(na internetu|na webu|online)"#,
        #"(найди|поищи|посмотри|загугли|знайди|пошукай).{0,60}(в интернете|в сети|онлайн|в інтернеті)"#, #"([iİ]nternette|web'?de|online).{0,60}(ara|bak|araştır)"#,
        #"(ネット|ウェブ|web|インターネット|オンライン)で.{0,30}(検索|調べ|探)"#, #"(上网|在网上|网上|上網|網上).{0,30}(搜|查|找)"#, #"(인터넷|웹|온라인)(에서|으로)?.{0,30}(검색|찾아|알아)"#,
        #"(ابحث|بحث|دور).{0,60}(الإنترنت|الانترنت|الويب|النت)"#, #"(इंटरनेट|वेब|ऑनलाइन) (पर|में).{0,60}(खोज|ढूंढ|ढूँढ|देख|सर्च)"#,
    ].map(read)
    /// An order, so it stands at the start.
    private static let ask = #"^\W*(hey |hi |ok |now |please |can you |could you |would you |will you |i want you to |i'd like you to )*"#
    private static let nowOnly = #"( right now| now| currently| exactly| at| gerade| jetzt| eigentlich| hier| denn| genau)*\W*$"#
    private static let places = [
        ask + #"(tell me |show me |check |find out )?(where (am i|i am|is my phone))"# + nowOnly, ask + #"(what is|what's|get|show|show me|tell me|give me|find|check|read)\b.{0,12}\b(my|this) (phone('s)? |current |exact |gps )*(location|position)"# + nowOnly,
        #"^\W*(bitte |kannst du |sag mir |zeig mir |weißt du,? )*wo (bin ich|ich( gerade| jetzt)? bin|ist mein (handy|telefon))"# + nowOnly, #"^\W*(bitte |kannst du |könntest du )*(zeige?|sage?|gib|finde|lies|wie ist|was ist)\b.{0,8}\b(mein(en|e)?|den) (aktuellen? |genauen? )*(standort|position)( meines handys)?"# + nowOnly,
        #"^\W*où (suis-je|je suis)\W*$"#, #"^\W*dónde estoy( ahora( mismo)?)?\W*$"#, #"^\W*(dove (sono|mi trovo))( ora| adesso)?\W*$"#,
    ].map(read)
    private static let reports = [
        ask + #"(research|investigate)\b(?! (papers?|methods?|questions?|is|are)\b)"#, ask + #"(do|run|start|make)\b.{0,20}\b(research|deep dive)\b"#, ask + #"(write|make|prepare|give me)\b.{0,20}\bresearch report\b"#,
        #"^\W*(bitte |kannst du |könntest du )*(recherchiere?)\b"#, #"^\W*(fais|lance)\b.{0,20}\brecherches? (approfondies?|complètes?|sur)"#, #"^\W*(investiga|investígame)(?!\p{L})"#, #"^\W*(pesquisa|pesquise) a fundo"#,
        #"^\W*(faz|faça)(?!\p{L}).{0,12}\bpesquisa (completa|profunda|detalhada)"#, #"araştırma yap\W*$"#, #"(गहरा|गहन) शोध (करो|कीजिए|करें)"#, #"^\W*(fai|fammi)\b.{0,12}\bricerca\b"#,
        #"^\W*(doe|maak)\b.{0,12}\bonderzoek\b"#, #"^\W*(gör|gjør|lav)(?!\p{L}).{0,20}(research|efterforskning|undersökning|undersøkelse|undersøgelse)"#, #"^\W*(zbadaj|przygotuj raport)(?!\p{L})"#,
        #"^\W*(исследуй|проведи исследование|досліди)"#, #"(詳しく|徹底的に)(調査|調べ)"#, #"(深入|全面)(研究|调查|調查|调研)"#, #"(자세히|심층) ?(조사|연구)"#,
    ].map(read)
    private static let pictures = [
        ask + #"(draw|paint|sketch|illustrate)\b"#, ask + #"(make|create|generate|design|render|give|show)\b.{0,30}\b(picture|image|drawing|painting|illustration|photo|logo|wallpaper|sketch)\b(?! (of my|book|from (the|my)))"#,
        #"^\W*(bitte |kannst du |könntest du )*(zeichne?|male?)\b"#, #"^\W*(bitte |kannst du |könntest du )*(erstelle?|mach|mache|erzeuge?|generiere?)\b.{0,30}\b(bild|zeichnung|logo|foto)\b"#,
        #"^\W*(dessine|peins)(?!\p{L})"#, #"^\W*(crée|fais|génère)(?!\p{L}).{0,30}\b(image|dessin|logo|photo)\b"#, #"^\W*(dibuja|dibújame|pinta|píntame)(?!\p{L})"#, #"^\W*(crea|haz|genera|hazme)\b.{0,30}\b(imagen|dibujo|logo|foto)\b"#,
        #"^\W*(desenha|desenhe|pinta|pinte)\b"#, #"^\W*(cria|crie|faz|faça|gera|gere)(?!\p{L}).{0,30}\b(imagem|desenho|logo|foto)\b"#, #"^\W*(disegna|disegnami|dipingi)\b"#, #"^\W*(crea|genera|fai|fammi)\b.{0,30}\b(immagine|disegno|logo|foto)\b"#,
        #"^\W*(teken|schilder)\b"#, #"^\W*(rita|måla|tegn|mal|piirrä)(?!\p{L})"#, #"^\W*(narysuj|namaluj)(?!\p{L})"#, #"^\W*(nakresli|namaluj)(?!\p{L})"#, #"^\W*(нарисуй|намалюй)(?!\p{L})"#, #"(resim|resmi|resmini) (çiz|yap|oluştur)"#,
        #"(絵|イラスト|画像|ロゴ).{0,6}(描いて|作って|生成)"#, #"(画一|画个|画幅|畫一|畫個|生成.{0,12}(图|圖))"#, #"(그림|이미지|로고).{0,8}(그려|만들어)"#, #"^\W*(ارسم|ارسمي)"#, #"(चित्र|तस्वीर).{0,8}(बनाओ|बनाइए|बना दो)"#,
    ].map(read)
    /// A figure is shown from its numbers, and some pictures are a way of speaking.
    private static let figures = read(#"\b(in words|chart|graph|plot|table|diagram|conclusions?|line between|diagramm|tabelle|graphique|tableau|gráfico|gráfica|tabla|tabela|grafico|tabella|grafiek|tabel)\b"#)
}

/// One turn that may owe the person a tool call. While one is owed nothing is shown, since an answer without it would look like one with it.
final class FirstTool {
    private var wish: Need?, asked: Task<Need?, Never>?
    private let mayRead: Bool
    private let found: (Need) -> Void
    /// The arguments of a call that the model left out.
    let arguments: (Need) async -> JSON

    /// `asked` runs beside the first round and is known before the first word is shown. `found` hears a wish that nobody picked.
    init(picked: Need?, asked: Task<Need?, Never>? = nil, mayRead: Bool = true, found: @escaping (Need) -> Void = { _ in }, arguments: @escaping (Need) async -> JSON) {
        wish = picked; self.asked = asked; self.mayRead = mayRead; self.found = found; self.arguments = arguments
    }

    /// Whether `text` of the answer has to wait.
    func holds(_ text: String) async -> Bool {
        if let a = asked, !text.isBlank { asked = nil; wish = await withTaskCancellationHandler { await a.value } onCancel: { a.cancel() }; if let wish { found(wish) } }
        return wish != nil
    }
    /// The model began with the web or the weather for where the person is, which neither says. Only until `release`, so once in a turn.
    func locates(_ calls: [ToolCall]) async -> Bool {
        guard !calls.isEmpty, calls.allSatisfy({ [Need.search.tool, Need.weather.tool].contains($0.name) }) else { return false }
        if let a = asked { wish = await withTaskCancellationHandler { await a.value } onCancel: { a.cancel() } }
        return wish == .place
    }
    /// At the end of a round: the wish that was decided, or that held back the text. The model has had its chance, so nothing is held from here on.
    func release() async -> Need? {
        let a = asked
        asked = nil
        defer { wish = nil }
        if wish == nil, mayRead, let a {
            let decided = await withTaskCancellationHandler { await a.value } onCancel: { a.cancel() }
            if decided == .read, let decided { wish = decided; found(decided) }
        }
        return wish
    }
}
