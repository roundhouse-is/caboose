import AVFoundation
import Testing
@testable import Caboose

private final class Here {}
private func vector(_ name: String, _ type: String) throws -> String {
    try String(contentsOf: #require(Bundle(for: Here.self).url(forResource: name, withExtension: type)), encoding: .utf8)
}
private let gmt = TimeZone(identifier: "GMT")!
private let friday = Date(timeIntervalSince1970: 1_796_983_200) // 2026-12-11 10:00 Z

/// The bytes that both apps have to agree on. The vectors are those of the Android tests.
struct PromptTests {
    /// `chat-bodies.txt` holds whole requests of the Android app. The same turn built here has to be the same bytes.
    @Test func aTurnIsTheSameBytesAsOnAndroid() throws {
        let rows = try vector("chat-bodies", "txt").split(separator: "\n").map { $0.split(separator: "\t", maxSplits: 1).map(String.init) }
        #expect(rows.count == 8)
        let full = try #require(ModelList.parse(Data(vector("models", "json").utf8)))
        for row in rows {
            let parts = row[0].components(separatedBy: ", "), model = parts[1]
            var list: ModelList? = full
            switch parts[0] {
            case "no image": list!.models.removeAll { $0.kind == "image_generation" }
            case "names": list = ModelList(models: full.models.map { ServerModel(id: $0.id) }, kinds: false)
            case "not loaded": list = nil
            default: break
            }
            let caps = Caps.of(list, chatModel: model), budget = Budget.of(window: list?.models.first { $0.id == model }?.window ?? 0)
            let history = [Turn(role: .user, text: "Draw a red train, then tell me what is on my calendar today"), Turn(role: .assistant, text: "Here it is. Nothing is planned."),
                           Turn(role: .user, text: "", photo: "p.jpg"), Turn(role: .user, text: "And tomorrow?")]
            var messages = [Prompt.message(.system, "You are Caboose.\nChat started Friday.")] + Prompt.replay(history) { _ in caps.vision ? "QUJD" : nil }
            messages[messages.count - 1] = Prompt.adding(Prompt.tail("And tomorrow?", system: "", memories: [], now: friday, zone: gmt), to: messages.last!)
            // The two apps hold different tools, so the names come from the vector and the bytes around them from here.
            // `more_tools` is only on Android, where a small model gets its other tools through it.
            let was = row[1].replacing(/,\{"type":"function","function":\{"name":"more_tools".*(?=\],"tool_choice")/, with: "")
            let names = was.matches(of: /"function":\{"name":"(\w+)"/).map { String($0.1) }
            let tools = names.map { n in JSON.obj(("type", .string("function")), ("function", .obj(("name", .string(n)), ("description", .string(budget.tier == .full ? "Does \(n). More words." : ToolShort.of(n) ?? ToolShort.cut("Does \(n). More words.", 80))), ("parameters", .object([]))))) }
            #expect(ChatRequest(model: model, messages: messages, tools: tools, session: "c", maxOut: budget.maxOut).body == was, "\(row[0])")
        }
    }

    @Test func theSystemPromptSaysReadsNeedNoPermission() {
        let full = Prompt.system(tier: .full, temporary: false, roundhouse: true, language: "English", instructions: "", memories: [])
        let minimal = Prompt.system(tier: .minimal, temporary: false, roundhouse: true, language: "English", instructions: "", memories: [])
        for s in [full, minimal] { #expect(s.contains("Reading mail, calendars, web pages or files needs no permission: use the read tool directly, never ask whether to look.")) }
        let mail = MailTools.all.map(\.description).joined(separator: "\n")
        #expect(mail.contains("Search the user's mailbox without asking") && mail.contains("Read one email by id, or one attachment of it, without asking"))
        #expect(FolderTool.tool.description.contains("When none came with it, do not call this to look for one: search mail directly."))
    }

    @Test func theSystemPromptSaysDataStaysOnThePhone() {
        for tier in [Budget.Tier.minimal, .compact, .full] {
            for temporary in [false, true] {
                let s = Prompt.system(tier: tier, temporary: temporary, roundhouse: true, language: "English", instructions: "", memories: [])
                #expect(s.contains("Chats, About me and files stay on the phone and are sent only to the user's chosen AI server."), "\(tier) \(temporary)")
            }
        }
    }

    @Test func jsonIsWrittenInOrderAndEscaped() {
        #expect(JSON.obj(("b", .int(1)), ("a", .array([.null, .bool(true), .string("\"\\/\n\u{1}é😀")]))).encoded == #"{"b":1,"a":[null,true,"\"\\/\n\u0001é😀"]}"#)
    }

    @Test func theSystemPromptHasNoClockAndMemoriesOnlyFromTheStart() {
        func one() -> String { Prompt.system(tier: .full, temporary: false, roundhouse: true, language: "English", instructions: " Be kind. ", memories: ["Likes trains"]) }
        let a = one()
        #expect(a == one())
        #expect(a.hasSuffix("User instructions:\nBe kind.\n\nKnown about the user:\n- Likes trains"))
    }
    /// A server that keeps what it has read goes on from there with the first question of the next day.
    @MainActor @Test func aNewChatSendsNoDateBeforeItsFirstMessage() throws {
        let store = try Store.temporary(), app = AppModel(store: store, defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        let one = ChatModel(app, store: store), two = ChatModel(app, store: store)
        one.begin("Good morning"); two.begin("Good morning")
        let sent = try #require(one.chat?.system), day = Date.now
        #expect(sent == two.chat?.system && !sent.isEmpty)
        for f in ["yyyy", "MMMM", "EEEE"] {
            let d = DateFormatter(); d.locale = Locale(identifier: "en_US_POSIX"); d.dateFormat = f
            #expect(!sent.contains(" " + d.string(from: day)), "it names the \(f) of today")
        }
        #expect(Prompt.tail("Good morning", system: sent, memories: [], now: friday, zone: gmt).contains("Now: Fri 11 Dec 2026, 10:00 Z."), "the message has it")
    }

    @Test(arguments: ["hi", "When is the next train to Bern", "Wann geht der n\u{e4}chste Zug nach Bern", "\u{6b21}\u{306e}\u{96fb}\u{8eca}\u{306f}"])
    func everyMessageHasTheTimeInAnyLanguage(_ text: String) {
        #expect(Prompt.tail(text, system: "", memories: [], now: friday + 18 * 86_400, zone: gmt).hasPrefix("\n\n[Background, do not mention unless asked. Now: Tue 29 Dec 2026, 10:00 Z. Next days: tomorrow Wed 30 Dec, the day after tomorrow Thu 31 Dec, Fri 1 Jan 2027, Sat 2 Jan 2027, Sun 3 Jan 2027, Mon 4 Jan 2027. Write"))
    }
    /// Late in the evening, east of UTC, and over both changes of the clocks, one of them at midnight. Android has the same cases.
    @Test(arguments: [("Pacific/Kiritimati", "2026-12-30T10:30:00Z", "Fri 1 Jan 2027, the day after tomorrow Sat 2 Jan 2027, Sun 3 Jan 2027"),
                      ("Europe/Vienna", "2027-03-26T22:59:00Z", "Sat 27 Mar, the day after tomorrow Sun 28 Mar, Mon 29 Mar"),
                      ("Europe/Vienna", "2026-10-24T21:30:00Z", "Sun 25 Oct, the day after tomorrow Mon 26 Oct, Tue 27 Oct"),
                      ("Africa/Cairo", "2026-04-22T22:10:00Z", "Fri 24 Apr, the day after tomorrow Sat 25 Apr, Sun 26 Apr")])
    func theNextDaysAreThoseOfTheCalendarHere(_ zone: String, _ at: String, _ days: String) throws {
        let t = Prompt.tail("hi", system: "", memories: [], now: try Date(at, strategy: .iso8601), zone: TimeZone(identifier: zone)!)
        #expect(t.contains("Next days: tomorrow \(days), "), "\(t)")
    }
    /// The name of a zone has a city in it, which models took for where the person is. The change of the clocks is said, so that a time months ahead is right.
    @Test(arguments: [("Europe/Vienna", "11:00 GMT+01:00, from 28 Mar GMT+02:00"), ("Europe/Lisbon", "10:00 GMT, from 28 Mar GMT+01:00"), ("Asia/Tokyo", "19:00 GMT+09:00")])
    func theTimeSaysHowFarItIsFromOthersAndNamesNoCity(_ zone: String, _ want: String) {
        #expect(Prompt.tail("hi", system: "", memories: [], now: friday, zone: TimeZone(identifier: zone)!).contains("\(want). Next days"))
        #expect(Realtime.tail(now: friday, zone: TimeZone(identifier: zone)!).contains("\(want.prefix { $0 != "," }). Next days"), "a voice model gets the offset alone")
    }
    /// What a tool gets is local time, and the zone of the phone makes it right on the other side of the change.
    @Test func aTimeAfterTheChangeOfTheClocksIsRight() throws {
        #expect(When.date("2027-06-10T15:00", zone: TimeZone(identifier: "Europe/Vienna")!) == (try Date("2027-06-10T13:00:00Z", strategy: .iso8601)))
    }
    @Test func theTailAddsAMemoryThatTheChatDoesNotHave() {
        #expect(Prompt.tail("My platform length", system: "", memories: ["The platform is 420 m", "Likes tea"], now: friday, zone: gmt).contains(". Also known: The platform is 420 m. Write"))
        #expect(!Prompt.tail("My platform length", system: "Known: The platform is 420 m", memories: ["The platform is 420 m"], now: friday, zone: gmt).contains("Also known"))
    }

    @Test func aSpokenTailCarriesTheLiveLineAndATypedOneDoesNot() {
        let typed = Prompt.tail("Can you hear me right now?", system: "", memories: [], now: friday, zone: gmt)
        let spoken = Prompt.tail("Can you hear me right now?", system: "", memories: [], now: friday, zone: gmt, spoken: true)
        #expect(!typed.contains(LiveText.tail))
        #expect(spoken.hasSuffix("\n\n" + LiveText.tail))
        #expect(Prompt.adding(spoken, to: Prompt.message(.user, "Hi"))["content"]?.text == "Hi" + spoken)
    }

    @Test func theLiveWordsMatchTheSharedCases() throws {
        let live = try vectors("live")
        #expect(live["loading"]?["voice"]?.text == LiveText.loadsVoice && live["loading"]?["chat"]?.text == LiveText.loadsChat)
        #expect(LiveText.tail == live["tail"]?.text)
        #expect(LiveText.instructions == live["instructions"]?.text)
        #expect(LiveText.tooLong == live["tooLong"]?.text)
        #expect(LiveText.noTranscript == live["placeholder"]?.text)
        #expect(LiveText.spokenTurn == live["spoken"]?.text)
        for c in try #require(live["asked"]?.items) {
            #expect(LiveText.asked(c["question"]?.text ?? "", c["heard"]?.text ?? "", goesOn: c["goes_on"] != nil, done: c["did"]?.text ?? "") == c["text"]?.text)
        }
    }

    @Test func theLanguageStandsLastRightBehindTheMessage() {
        let t = Prompt.tail("Plot my weight Jan 82.4", system: "", memories: ["M\u{f6}chte 78 kg weight."], now: friday, zone: gmt)
        #expect(t.contains("Also known: M\u{f6}chte 78 kg weight. Write the reply, cards and documents in the language of the user's words above") && t.hasSuffix("unless they ask for another.]"))
        for none in ["", "82.4?"] { #expect(!Prompt.tail(none, system: "", memories: [], now: friday, zone: gmt).contains("language"), "a photo or a number has no language") }
    }

    @Test func aPictureReplaysAsTheCallThatDrewIt() {
        let m = Prompt.replay([Turn(role: .user, text: "Draw"), Turn(role: .assistant, text: "A red train", drawn: true)]) { _ in nil }
        #expect(m.map { $0["role"]?.text } == ["user", "assistant", "tool", "assistant"])
        #expect(m[1].encoded.contains(#""name":"image_generate","arguments":"{\"prompt\":\"A red train\"}""#))
    }

    @Test func resultsAreCutTheSameWayEveryTime() {
        let long = String(repeating: "abc", count: 100)
        #expect(Prompt.cap(long, 90) == Prompt.cap(long, 90))
        #expect(Prompt.cap(long, 90).contains("…[210 characters left out]…"))
        #expect(Prompt.cap("short", 90) == "short")
    }

    @Test func titlesEndAtAWord() {
        #expect(chatTitle("\n Hello there \nmore") == "Hello there")
        #expect(chatTitle("Explain how a roundhouse turntable works and why it needs a pit") == "Explain how a roundhouse turntable works and why…")
        #expect(chatTitle("") == "New chat")
        #expect(chatTitle("Read https://en.wikipedia.org/wiki/Brooklyn_Bridge and tell me") == "Read https://en.wikipedia.org/wiki/Brooklyn_Brid…", "more than the first word")
    }

    @Test func modelListIsReadAsOnAndroid() throws {
        let list = try #require(ModelList.parse(Data(vector("models", "json").utf8)))
        #expect(list.roundhouse && list.kinds)
        #expect(list.models(for: .images).map(\.id) == ["gemini-3-pro-image-preview", "inv-mammouth-image", "paint"] && list.models(for: .hear).map(\.id) == ["hear", "inv-mammouth-transcribe"] && list.models(for: .speak).map(\.id) == ["inv-mammouth-speech", "speak"])
        let auto = try #require(list.models.first { $0.id == "auto" })
        #expect(auto.window == 60_000 && auto.vision == true && auto.tools == nil && auto.alias)
        #expect(list.models.first { $0.id == "plain-notools" }?.tools == false)
        #expect(list.models.first { $0.id == "mystery" }?.vision == nil && Caps.of(list, chatModel: "mystery").vision && Caps.of(ModelList(models: [ServerModel(id: "a")]), chatModel: "a").vision, "not known is not a no")
        #expect(Caps.of(list, chatModel: "plain-notools") == Caps(images: true, hear: true, speak: true, vision: false, native: false, visionKnown: true), "tools go in words")
        #expect(Caps.of(nil, chatModel: "auto") == Caps(), "a list that has not loaded hides nothing")
        #expect(ModelList.parse(Data("<html>".utf8)) == nil)
    }

    @Test func addresses() {
        #expect(Address.clean(" rh.example.net/v1/ ")?.url == "https://rh.example.net")
        #expect(Address.clean("rh.example.net")?.guessed == true)
        #expect(Address.clean("http://10.0.0.2:8080")?.url == "http://10.0.0.2:8080")
        #expect(Address.clean("not an address") == nil)
    }
}

struct MarkdownTests {
    @Test func listsKeepTheirDepth() {
        #expect(Markdown.blocks("*   **One**\n    * under one\n        - deeper\n    2. under again\n* Two") == [.item("•", "**One**", 0), .item("•", "under one", 1), .item("•", "deeper", 2), .item("2.", "under again", 1), .item("•", "Two", 0)])
        #expect(Markdown.blocks("  - a\n  - b") == [.item("•", "a", 0), .item("•", "b", 0)])
        #expect(Markdown.blocks("1. a\n\nThen:\n\n   - b") == [.item("1.", "a", 0), .paragraph("Then:"), .item("•", "b", 0)])
        #expect(Markdown.blocks("- a long\n  item\n\nafter") == [.item("•", "a long item", 0), .paragraph("after")])
    }
    @Test func headingsRulesQuotesAndCode() {
        #expect(Markdown.blocks("#### Deep\n---\n* * *\n> said\n> twice\n\na - b") == [.heading(4, "Deep"), .rule, .rule, .quote("said\ntwice"), .paragraph("a - b")])
        #expect(Markdown.blocks("Run:\n```sh\nls | wc\n\n```") == [.paragraph("Run:"), .code("ls | wc", lang: "sh")])
    }
    @Test func tables() {
        #expect(Markdown.blocks("Here:\n| Name | Length | Note |\n|:---|:---:|---|\n| Dr13 | 420 m | a\\|b |\n| **Eurostar** | 400 m |\n\nDone") == [
            .paragraph("Here:"), .table(["Name", "Length", "Note"], [["Dr13", "420 m", "a|b"], ["**Eurostar**", "400 m", ""]], [1]), .paragraph("Done")])
        #expect(Markdown.blocks("a | b\n---\nc") == [.paragraph("a | b"), .rule, .paragraph("c")])
    }
    @Test func links() {
        #expect(Markdown.spans("See [the **page**](https://a.example/x).") == [Span(text: "See "), Span(text: "the ", url: "https://a.example/x"), Span(text: "page", bold: true, url: "https://a.example/x"), Span(text: ".")])
        #expect(Markdown.spans("[w](https://en.wikipedia.org/wiki/Turntable_(rail))").first?.url == "https://en.wikipedia.org/wiki/Turntable_(rail)")
        #expect(Markdown.spans("(https://a.example/x/).") == [Span(text: "("), Span(text: "a.example/x", url: "https://a.example/x/"), Span(text: ").")])
        #expect(Markdown.spans("a `**b** https://a.example`") == [Span(text: "a "), Span(text: "**b** https://a.example", code: true)])
    }
    @Test func otherMarksOfCodeAndAnAddressBetweenAngles() {
        #expect(Markdown.blocks("~~~md\n```\nhttps://a.example\n~~~\nafter") == [.code("```\nhttps://a.example", lang: "md"), .paragraph("after")])
        #expect(Markdown.spans("a `` b ` c `` d") == [Span(text: "a "), Span(text: "b ` c", code: true), Span(text: " d")])
        #expect(Markdown.spans("<https://a.example/x|y> and https://b.example/a's") == [Span(text: "a.example/x|y", url: "https://a.example/x|y"), Span(text: " and "), Span(text: "b.example/a's", url: "https://b.example/a's")])
        // A line inside an address, as in chats from before links were checked. Between cells it is no part of one.
        #expect(Markdown.spans("https://a.example/css?family=a|b now") == [Span(text: "a.example/css?family=a|b", url: "https://a.example/css?family=a|b"), Span(text: " now")])
        #expect(Markdown.spans("https://a.example/1| https://a.example/2|").compactMap(\.url) == ["https://a.example/1", "https://a.example/2"])
        #expect(Markdown.blocks("|A|B|\n|---|---|\n|https://a.example/1|2|") == [.table(["A", "B"], [["https://a.example/1", "2"]], [1])])
    }
    /// The words of a line in which nothing can be tapped.
    private func words(_ s: String) -> String {
        let r = Markdown.spans(s)
        #expect(r.allSatisfy { $0.url == nil }, "\(r)")
        return r.map(\.text).joined()
    }
    @Test func aLinkTheAppCannotOpenIsItsLabelAndNothingMore() {
        #expect(words("[x](javascript:alert(1)) [y](intent://z) [1] file:///a") == "x y [1] file:///a")
        #expect(words("See [Harbour plan](nowledgemem://memory/5e0c).") == "See Harbour plan.")
        #expect(words("([4bf92e1a](nowledgemem://memory/4bf92e1a-1), [77c0de19](nowledgemem://memory/77c0de19-2))") == "(4bf92e1a, 77c0de19)")
        #expect(words("[Plan [draft] two](notes://9)") == "Plan [draft] two")
        #expect(words("![chart](attachment:1.png) [report](sandbox:/mnt/r.pdf \"Open\") [up](/docs/a) [top](#top)") == "chart report up top")
        #expect(words("[file](<my notes.md>)") == "file")
        #expect(words("[](notes://9)") == "")
        #expect(Markdown.spans("**[the *gate*](notes://9)**") == [Span(text: "the ", bold: true), Span(text: "gate", bold: true, italic: true)])
    }
    /// The label must not become a link of its own when the link it stood for is dropped.
    @Test func aLabelThatLooksLikeAnAddressIsNotALinkEither() {
        #expect(words("[https://bank.example/login](javascript:alert(1))") == "https://bank.example/login")
        #expect(Markdown.spans("[https://bank.example](https://evil.example)") == [Span(text: "https://bank.example", url: "https://evil.example")])
    }
    @Test func bracketsThatAreNoLinkStay() {
        for s in ["a[i](x)", "call[0](this.name)", "[x] (y)", "[ ] todo", "[1], [2]", "[open](notes://9"] { #expect(words(s) == s) }
    }
    @Test func aLinkWithoutALabelIsItsAddress() {
        #expect(Markdown.spans("[](https://a.example/x)") == [Span(text: "a.example/x", url: "https://a.example/x")])
        #expect(Speakable.of("See [Harbour plan](notes://9).") == "See Harbour plan.")
    }
}

struct WebTests {
    @Test func pagesBecomeText() {
        let long = String(repeating: "word ", count: 80)
        let d = Web.text(html: "<html><head><title>A &amp; B</title><style>p{color:red}</style></head><body><h1>Head</h1><p>First   para.</p><p>Second<br>line</p><script>secret</script><ul><li>one &lt;1&gt;</li></ul></body></html>")
        #expect(d.title == "A & B")
        #expect(d.text == "# Head\n\nFirst para.\n\nSecond\nline\n\n- one <1>")
        let m = Web.text(html: "<body><nav>MENU</nav><div>SIDEBAR</div><main><p>\(long)</p></main><footer>FOOTER</footer></body>").text
        #expect(m.hasPrefix("word") && !m.contains("MENU") && !m.contains("SIDEBAR") && !m.contains("FOOTER"))
    }
    @Test func dataInsideATagIsNotTextAndLinksAreWhole() {
        #expect(Web.text(html: #"<body><p data-mw='{"a":"<b>x</b> | beam = 5"}' data-n="1 > 0">Visible data-x=kept</p></body>"#).text == "Visible data-x=kept")
        let d = Web.text(html: "<body><h2>Two</h2><h5>Five</h5><a href='/a'>Alpha</a><a href=\"/a#frag\">Alpha again</a><a href='#top'>Top</a><a href='mailto:a@b.c'>Mail</a><a href='https://other.org/x'>Other <b>site</b></a></body>", at: URL(string: "https://example.com/dir/page"))
        #expect(d.text.hasPrefix("## Two\n\n### Five") && d.links == [.init(label: "Alpha", url: "https://example.com/a"), .init(label: "Other site", url: "https://other.org/x")])
    }
    @Test func resultsAndRefusals() {
        let hits = Web.results(#"<a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fa.example%2Fx&amp;rut=1">A <b>page</b></a><a class="result__snippet" href="x">Some &amp; more</a>"#)
        #expect(hits == [WebHit(title: "A page", url: "https://a.example/x", snippet: "Some & more")])
        let ad = #"<a class="result__a" href="https://duckduckgo.com/y.js?ad_domain=shop.example&amp;u3=x">Ad</a><a class="result__snippet" href="x">Buy</a>"#
        #expect(Web.results(String(repeating: ad, count: 6) + #"<a class="result__a" href="https://a.example/x">A page</a><a class="result__snippet" href="x">Some</a>"#) == [WebHit(title: "A page", url: "https://a.example/x", snippet: "Some")], "no advertisement, and none takes the place of a result")
        #expect(Web.refused(202, "") && Web.refused(403, "") && Web.refused(200, "<div class=anomaly-modal>") && !Web.refused(200, "ok"))
        #expect(Web.encyclopedia(Data(#"{"query":{"search":[{"title":"Railway turntable","snippet":"A <span>device</span>"}]}}"#.utf8)) == [WebHit(title: "Railway turntable", url: "https://en.wikipedia.org/wiki/Railway_turntable", snippet: "A device")])
    }
}

struct SpeechTests {
    private func frames(_ level: (Int) -> Double) -> (ended: Int?, spoke: Bool) {
        var ear = Ear()
        for n in 1...240 { ear.hear(level(n)); if ear.spoke, ear.quiet >= 1.1 { return (n, true) } }
        return (nil, ear.spoke)
    }
    @Test func speechEndsOnTheSilenceAfterIt() {
        #expect((51...53).contains(frames { (10...30).contains($0) ? 0.5 : 0 }.ended ?? 0))
        #expect((40...46).contains(frames { $0 <= 20 ? ($0 % 7 == 0 ? 0.04 : 0.2) : 0.004 }.ended ?? 0), "somebody who starts at once")
        #expect((80...83).contains(frames { (30...60).contains($0) ? ($0 % 6 == 0 ? 0.06 : 0.3) : 0.06 }.ended ?? 0), "a noisy room")
    }
    @Test func aNoisyRoomAndAClickAreNotSpeech() {
        #expect(!frames { $0 <= 2 ? 0 : 0.06 + 0.02 * Double($0 % 3) }.spoke)
        #expect(!frames { $0 <= 3 ? 0.3 : 0.004 }.spoke)
    }
    @Test func sentencesAreCutWhereAVoiceBreathes() {
        #expect(breath("One. Two", done: false) == 5)
        #expect(breath("It is 1.", done: false) == 0)
        #expect(breath("It is 1.", done: true) == 8)
        #expect(breath(String(repeating: "word ", count: 60), done: false) == 219)
        #expect(breath("1. Go on", done: false) == 0 && breath("今天很好。明天", done: false) == 5)
    }
    /// The microphone hands its sound over on a thread of its own.
    @Test func theMicrophoneIsConvertedOffTheMainThread() async throws {
        let from = try #require(AVAudioFormat(standardFormatWithSampleRate: 48_000, channels: 2))
        let gate = Gate(), pieces = gate.open()
        let tap = try #require(Tap(from, gate))
        Thread.detachNewThread {
            for n in 0..<10 {
                let b = AVAudioPCMBuffer(pcmFormat: from, frameCapacity: 4_800)!
                b.frameLength = 4_800
                for c in 0..<2 { for i in 0..<4_800 { b.floatChannelData![c][i] = 0.5 * sin(Float(n * 4_800 + i) * 2 * .pi * 440 / 48_000) } }
                tap.take(b)
            }
            gate.close()
        }
        var all = Data()
        for await p in pieces { all.append(p) }
        #expect((15_000...16_100).contains(all.count / 2), "a second at 16 kHz")
        #expect((0.3...0.4).contains(Wave.loudness(all.dropFirst(3_200))))
    }
    @Test func wavHeader() {
        let w = Wave.wav(Data(count: 100), rate: 16_000)
        #expect(w.count == 144 && w.prefix(4) == Data("RIFF".utf8) && w[24] == 0x80 && w[25] == 0x3E)
    }
}
