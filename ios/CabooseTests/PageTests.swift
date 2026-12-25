import Foundation
import PDFKit
import Testing
@testable import Caboose

/// The rules of the locked page. The cases are those of `PageSourceTest` on Android.
struct PageSourceTests {
    private let dark = PageLook(ground: "#000000", surface: "#111111", text: "#ffffff", soft: "#cccccc", line: "#333333", accent: "#ff8800", dark: true)
    private func page(_ html: String, _ pictures: String...) -> PageSource { PageSource(html: html, title: "Test", pictures: Dictionary(uniqueKeysWithValues: pictures.map { ($0, PagePicture(mime: "image/png", bytes: Data([1]))) })) }
    private func file(_ html: String) -> String { page(html).file(dark) }
    private func has(_ s: String, _ pattern: String) -> Bool { Pattern(pattern, .caseInsensitive).matches(s) }

    @Test func aPageThatShowsSomethingIsTaken() {
        for h in ["<p>Hello</p>", "Hello", "<html><body><svg><circle r=4 /></svg></body></html>", "<hr>", "<img src='picture:1'>"] { #expect(page(h, "1").refusal == nil, "\(h)") }
        for h in ["", "  \n", "<html><head><title>Plan</title><style>p{color:red}</style></head><body> &nbsp;</body></html>", "<!-- text --><script>document.write('a')</script>"] { #expect(page(h).refusal == "The page shows nothing.", "\(h)") }
        #expect(page(String(repeating: "a", count: PageSource.most + 1)).refusal == "The page is too long: 500001 characters, at most 500000.")
        #expect(page("<img src=\"picture:1\"><div style=\"background:url('picture:3')\">", "1").refusal == "There is no picture named 3.")
    }
    @Test func picturesGetAnAddressThatTheViewAnswers() {
        let p = page("<img src='picture:2'><p>picture:2 is below</p><i style='background:url(picture:2)'>", "2"), f = p.file(dark)
        #expect(f.contains("<img src='caboose-page://page/p/2'>") && f.contains("url(caboose-page://page/p/2)") && f.contains("<p>picture:2 is below</p>"))
        #expect(p.picture(at: "caboose-page://page/p/2") != nil && p.picture(at: "caboose-page://page/p/3") == nil && p.picture(at: "https://example.org/p/2") == nil)
    }
    @Test func whatThePageWantedFromTheWebIsCounted() {
        #expect(page("<a href='https://example.org'>a</a> <img src='data:image/png;base64,AAAA'> https://example.org <svg xmlns='http://www.w3.org/2000/svg'></svg><!-- <img src='https://example.org/a.png'> -->").leftOut == 0)
        #expect(page("<link rel=stylesheet href='https://example.org/a.css'><img src=\"//example.org/b.png\"><script src=https://example.org/c.js></script><style>@import 'https://example.org/d.css';p{background:url( \"http://example.org/e.png\")}</style>").leftOut == 5)
    }
    @Test func oneColourOfItsOwnIsEnoughForPaper() {
        for h in ["<p>Hello</p>", "<p>The background: a color story</p>", "<style>body{color:#222}@media (prefers-color-scheme:dark){body{color:#eee}}</style>a", "<p style='color:var(--accent)'>a"] { #expect(file(h).contains(":root{--bg:#000000"), "\(h)") }
        for h in ["<style>body{color:#222}</style><p>a", "<p style=\"background-color: #fee\">a", "<body bgcolor=white>a", "<style>body{background:var(--bg)}p{color:#222}</style><p>a", "<style>:root{--ink:#222}p{color:var(--ink)}</style><p>a", "<svg style='color:var(--text)'><text fill='#222'>a</text></svg>"] {
            #expect(file(h).contains(":root{--bg:#ffffff"), "\(h)")
        }
    }
    @Test func inLargeTextAHeadingKeepsToTheWidth() {
        func at(_ zoom: Int) -> String { page("<h1 style='font-size:3rem'>Invitation</h1>").file(dark, zoom: zoom) }
        #expect(!at(100).contains("text-size-adjust") && !at(130).contains("!important") && at(130).contains("-webkit-text-size-adjust:130%"))
        #expect(at(200).contains("h1{font-size:min(6.0vw,") && at(200).contains("h2{font-size:min(5.0vw,"))
    }
    /// Each of these reached the network past every other lock on one of the two systems.
    @Test func noTagIsLeftThatConnectsAhead() {
        let f = file("<link rel=preconnect href='//a.example'><LINK\nrel=dns-prefetch href='//b.example'><svg><Link/rel=preconnect></svg><iframe srcdoc='&lt;link rel=preconnect&gt;'></iframe><p>Linked <b>meta</b></p>")
        #expect(!has(f, "<(link|iframe)") && f.contains("<p>Linked <b>meta</b></p>"))
        #expect(file("<link rel=stylesheet href='https://example.org/a>b.css'><p>Hello</p>").hasSuffix("</style>\n<p>Hello</p>"))
        #expect(!has(file("<li<link>nk rel=preconnect href=//a.example>Hello"), "<link"))
    }
    @Test func aFileForABrowserBringsItsPicturesAndItsRule() {
        func alone(_ html: String) -> String { page(html).alone { "data:image/png;base64,\($0)" } }
        let f = alone("<!doctype html><html><head><title>Fern</title></head><body><img src=\"picture:a.png\"><a href='https://example.org'>More</a></body></html>")
        #expect(f.contains("<img src=\"data:image/png;base64,a.png\">") && f.contains("default-src 'none'") && f.contains("form-action 'none'") && f.contains("<a href='https://example.org'>More</a>"))
        #expect(f.components(separatedBy: "<title").count == 2 && alone("<p>a</p>").contains("<title>Test</title>") && page("<img src='picture:b.png'>").alone().contains(PageSource.nothing))
        let quiet = alone("<script>go()</script><SCRIPT src=//e.org/a.js></SCRIPT><p onclick='go()' class=x>Hello</p><meta http-equiv=refresh content='0;url=//e.org'><link rel=preconnect href=//e.org><iframe src=//e.org></iframe><base href=//e.org><object data=//e.org></object><script>late()")
        let body = quiet.components(separatedBy: "</style>").last ?? ""
        #expect(!has(body, #"<(script|meta|link|iframe|base|object)|onclick|go\(|late\("#) && body.contains("class=x>Hello</p>"))
        #expect(alone("<meta name=viewport content='width=900'><p onclick=a() onfocus='b()'>Hello</p>").hasSuffix("</style>\n<p>Hello</p>"))
        #expect(!has(alone("<scr<script></script>ipt>a()</script><li<meta>nk href=//a>"), "<(link|script)"))
    }
}

/// Documents that are web pages. The cases are those of `DocWebTest` on Android.
struct DocWebTests {
    private let html = "<!doctype html><html><head><title>Plan</title><style>.x{color:red}</style></head>\n<body><h1>Ferns &amp; ivy</h1><p>Water on\nMonday,&nbsp;<b>not</b> Sunday.</p><table><tr><td>Pot</td><td>9&#8364;</td></tr></table><script>go()</script><!-- no --></body></html>"
    private func call(_ more: (String, JSON)...) -> String { JSON.object([.init("name", .string("Plan")), .init("kind", .string("html"))] + more.map { .init($0.0, $0.1) }).encoded }

    @Test func theWordsAreWhatAPersonReads() {
        #expect(DocWeb.words(html) == "Ferns & ivy\nWater on Monday, not Sunday.\nPot, 9\u{20ac}")
        #expect(DocWeb.words("<style>p{color:red}</style><p>Hello</p><p clas") == "Hello" && DocWeb.words("<style>p{col") == "" && DocWeb.words("<p>1 < 2 & 3</p>") == "1 < 2 & 3")
        #expect(DocExport.text("Plan", .web, html).hasPrefix("Ferns & ivy\n") && DocForm.of(.web) == [.pdf, .web, .text])
    }
    @Test func aPageThatCannotBeShownIsNotStored() async throws {
        let (a, _) = try saved(try StandIn()), chat = Chat(title: "a", system: ""), t = DocTurn(chat)
        a.store.context.insert(chat)
        let none = await t.handle(0, call(("text", .string("<style>p{}</style>"))))
        #expect(none.result.contains("shows nothing") && chat.papers.isEmpty)
        let o = await t.handle(1, call(("text", .string("<p onclick='a()'>Fern</p><img src='https://example.org/a.png'>"))))
        #expect(o.ok && o.live.kind == .web && o.result.contains("Script does not run") && o.result.contains("1 thing from the web"))
        #expect(["<form action='https://example.org/'><input name='a'></form>", "<button>Send</button>", "<input type='submit'>", "<INPUT name=a TYPE=button>"].allSatisfy { DocWeb.missing($0).contains("forms and buttons do nothing") })
        #expect(DocWeb.missing("<p class='button'>Form</p><input type='checkbox'><a href='mailto:a@example.org'>Write</a>").isEmpty)
        let put = { (f: String, p: String) in JSON.array([.obj(("find", .string(f)), ("put", .string(p)))]) }
        let bad = await t.handle(2, call(("change", put(chat.papers[0].newest!.text, "<style>p{}</style>"))))
        #expect(!bad.ok && bad.result.contains("Nothing was changed") && chat.papers[0].newest!.text.contains("Fern"))
        let good = await t.handle(3, call(("change", put("Fern", "Ivy"))))
        #expect(good.ok && chat.papers[0].kind == .web && chat.papers[0].newest!.text.contains("Ivy"))
    }
    /// A text that failed twice goes into the chat, and there its addresses are those of an answer.
    @Test func aTextThatStandsInTheChatInsteadIsJudged() async throws {
        let (a, _) = try saved(try StandIn()), chat = Chat(title: "a", system: ""), t = DocTurn(chat)
        a.store.context.insert(chat)
        t.judge = { _, text, _ in await AnswerLinks.of(text) { .init([]) } }
        for i in 0..<2 { _ = await t.handle(i, #"{"name":"","kind":"text","text":"See https://a.example/1"}"#) }
        #expect(await t.close().text == "See a.example/1")
    }
    @Test func anAddressThatNothingGaveIsPlainInADocument() async throws {
        let (a, _) = try saved(try StandIn()), chat = Chat(title: "a", system: ""), t = DocTurn(chat)
        a.store.context.insert(chat)
        func doc(_ more: String) -> String { #"{"name":"Shops",\#(more)}"# }
        _ = await t.handle(0, doc(#""text":"[Own](https://own.example/9)""#))
        t.judge = { _, text, had in await AnswerLinks.of(text) { FoundLinks.Known((Addresses.all(had) + ["https://a.example/1"]).map { .init(url: $0, from: .page) }) } }
        let o = await t.handle(1, doc(#""change":[{"find":"[Own](https://own.example/9)","put":"[Own](https://own.example/9), [One](https://a.example/1), [Two](https://b.example/2)"}]"#))
        #expect(chat.papers[0].newest?.text == "[Own](https://own.example/9), [One](https://a.example/1), Two" && o.result.contains(DocTurn.plainLinksNote))
        // The model looks for the words that it sent.
        _ = await t.handle(2, doc(#""change":[{"find":"[Two](https://b.example/2)","put":"Three"}]"#))
        #expect(chat.papers[0].newest?.text.hasSuffix(", Three") == true)
        #expect(await !t.handle(3, doc(#""change":[{"find":"Three","put":"Four"}]"#)).result.contains(DocTurn.plainLinksNote))
    }
    @Test func aSearchFindsWordsAndNotTags() async throws {
        let (a, _) = try saved(try StandIn()), chat = Chat(title: "a", system: "")
        a.store.context.insert(chat)
        _ = await DocTurn(chat).handle(0, call(("text", .string(html))))
        #expect(a.store.files("color").isEmpty && a.store.files("monday").map(\.name) == ["Plan"])
        #expect(a.store.files("monday")[0].near("monday") == "Ferns & ivy Water on Monday, not Sunday. Pot, 9\u{20ac}")
    }
    @Test func itsPdfHasItsWords() async throws {
        let long = "<h1>Come to the party</h1>" + (1...120).map { "<p>Guest \($0) brings a cake.</p>" }.joined()
        let d = try #require(PDFDocument(data: try await DocPaper.pdf(PageSource(html: long, title: "Party"))))
        #expect(d.pageCount > 2 && d.string?.contains("Come to the party") == true && d.string?.contains("Guest 120 brings a cake.") == true)
    }
}
