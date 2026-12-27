import Foundation
import Testing
@testable import Caboose

private final class ReadPicturesHere {}

@MainActor @Suite struct ReadPicturesTests {
    private let all: JSON = try! vectors("read-pictures")

    private func picture(_ o: JSON) -> Web.Picture {
        Web.Picture(address: o["address"]?.text ?? "", alt: o["alt"]?.text ?? "", caption: o["caption"]?.text ?? "", figure: o["figure"]?.flag ?? false)
    }

    @Test func picturesArePickedAndDroppedByMarkupOnly() throws {
        for c in all["pages"]?.items ?? [] {
            let d = Web.text(html: c["html"]?.text ?? "", at: nil)
            #expect(d.title == c["title"]?.text, "\(c["name"]?.text ?? "") title")
            #expect(d.text == c["text"]?.text, "\(c["name"]?.text ?? "") text")
            #expect(d.pictures == (c["pictures"]?.items ?? []).map(picture), "\(c["name"]?.text ?? "") pictures")
        }
    }

    @Test func looksSayAndShowTheSameLines() throws {
        for c in all["looks"]?.items ?? [] {
            let look = PictureLook(kind: c["kind"]?.text ?? "", say: c["say"]?.text ?? "", detail: c["detail"]?.text ?? "")
            let p = picture(try #require(c["picture"]))
            #expect(PageReading.toolLine(1, p, look) == c["tool"]?.text, "\(c["name"]?.text ?? "")")
            let speech = PagePictures.speech(p, look)
            #expect(speech == c["speech"]?.text, "\(c["name"]?.text ?? "")")
            #expect((speech.isEmpty ? "" : Speakable.of(speech)) == (c["speech"]?.text ?? ""), "\(c["name"]?.text ?? "") speak")
        }
    }

    @Test func captionsAreSpokenOncePlainly() throws {
        for c in all["speech"]?.items ?? [] {
            let said = PagePictures.speech(picture(try #require(c["picture"])), nil)
            #expect(said == c["said"]?.text)
            #expect((said.isEmpty ? "" : Speakable.of(said)) == c["said"]?.text)
        }
        #expect(PageReading.parseLook(#"{"kind":"skip"}"#)?.skip == true)
        #expect(PageReading.parseLook("not json") == nil)
    }

    @Test func theCardSaysWhatItDidOnce() throws {
        for c in all["cards"]?.items ?? [] {
            let avail: VisionAvail = switch c["avail"]?.text ?? "" { case "yes": .yes; case "no": .no; default: .unknown }
            let kinds = (c["kinds"]?.items ?? []).compactMap(\.text)
            #expect(PageReading.cardLine(kinds, c["total"]?.count ?? 0, avail, c["looked"]?.count ?? 0) == c["line"]?.text)
        }
        let eight = (1...8).map { Web.Picture(address: "https://example.com/\($0).png", alt: "P\($0)", caption: "", figure: false) }
        #expect(PageReading.chosen(eight, "", nil).count == 6)
        let figs = [Web.Picture(address: "a", alt: "A", caption: "", figure: false), Web.Picture(address: "b", alt: "", caption: "Cap", figure: true), Web.Picture(address: "c", alt: "C", caption: "Caption", figure: false)]
        #expect(PageReading.chosen(figs, "", nil).map(\.address) == ["b", "c", "a"])
    }

    @MainActor private final class FakeHost: PageReadingHost {
        let settings: Settings
        var now = Date(timeIntervalSince1970: 1_000)
        let publicURL: Bool, kagi: Bool, phoneMode: String
        let browserText: String?
        let browserOutcome: BrowserOutcome?
        var browserRun: ((String) async throws -> BrowserOutcome)?
        let free: [String: String]
        var calls: [String] = []
        var saved: [[String: SearchRest]] = []
        var looks: [String] = []
        var active = 0, maxActive = 0
        var refuseOne = false
        var judge: (String, String, String) async -> Bool = { _, _, _ in true }
        var answer = #"{"kind":"chart","say":"A chart shows Nano ahead of four others.","detail":"Bars compare Nano and four others."}"#
        let page: Web.Page

        init(_ s: Settings, publicURL: Bool = true, kagi: Bool = false, phone: String = "refuse", browser: String? = nil, browserOutcome: BrowserOutcome? = nil, free: [String: String] = [:], page: Web.Page = Web.Page(url: "https://example.com/a", text: "")) {
            settings = s; self.publicURL = publicURL; self.kagi = kagi; phoneMode = phone; browserText = browser; self.browserOutcome = browserOutcome; self.free = free; self.page = page
        }
        func saveRests(_ rests: [String: SearchRest], _ last: [String: Date]) { saved.append(rests) }
        func caps() -> Caps { Caps(vision: capsVision, visionKnown: capsKnown) }
        var capsVision = true, capsKnown = true
        func looker() -> String { "looker" }
        func look(_ model: String, _ system: String, _ user: String, _ jpeg: Data) async throws -> String {
            active += 1; maxActive = max(maxActive, active)
            defer { active -= 1 }
            try await Task.sleep(for: .milliseconds(15))
            looks.append(user)
            if refuseOne, user.contains("Chart 2") { throw ServerError.refused(400, "The model does not support images") }
            return answer
        }
        func refusedPhoto(_ model: String) {}
        func image(_ url: String) async -> Data? { Data([1, 2, 3]) }
        func prepareImage(_ data: Data) async -> Data? { data }
        func kagiSignedIn() -> Bool { kagi }
        func kagiRead(_ url: String) async -> String? { calls.append("kagi"); return "# Kagi page\n\nWords from Kagi." }
        func freeRead(_ kind: SearchKind, _ url: String) async throws -> String? {
            calls.append(kind.id)
            switch free[kind.id] {
            case "ok": return "# \(kind.label) page\n\nWords from \(kind.label)."
            case "fault": return nil
            default: return nil
            }
        }
        func phone(_ url: String) async throws -> Web.Page {
            if phoneMode == "refuse" { throw PageAnswered(status: 403, page: nil) }
            if phoneMode == "empty" { return Web.Page(url: url, text: "") }
            if !page.text.isEmpty { return page }
            return Web.Page(url: url, title: "Phone", text: "Words from phone.")
        }
        func browser(_ url: String) async throws -> BrowserOutcome {
            if let browserRun { return try await browserRun(url) }
            if let browserOutcome { return browserOutcome }
            return browserText.map { .words(Web.Page(url: url, title: "Drawn", text: $0)) } ?? .nothing(why: "")
        }
        func isPublic(_ url: String) -> Bool { publicURL }
        func article(_ url: String, _ title: String, _ text: String) async -> Bool { await judge(url, title, text) }
    }

    private func judged(_ name: String) throws -> JSON {
        try #require((try vectors("read-pages"))["judged"]?.items?.first { $0["name"]?.text == name })
    }

    private final class Heard { var all: [String] = [] }
    private func voiced(_ s: StandIn) async throws -> (AppModel, ChatModel, Heard) {
        let (a, c) = try saved(s), h = Heard(), voice = LocalVoice(id: "p", tag: "en-US", name: "Pat", usual: true)
        a.phone.installed = { [voice] }; a.phone.make = { t, _, _ in h.all.append(t); return (Data(count: 200), 24_000) }
        await a.phone.look()
        a.settings.phoneSpeaks = true
        return (a, c, h)
    }

    @Test func theFormBeforeTheArticleIsJudgedAndTheBrowserArticleIsRead() async throws {
        let c = try judged("formUnmarked"), form = c["form"]?.text ?? "", article = c["article"]?.text ?? "", url = c["url"]?.text ?? ""
        let host = FakeHost(Settings(), phone: "ok", browser: article, page: Web.Page(url: url, title: c["title"]?.text ?? "", text: form))
        var seen: [String] = []
        host.judge = { _, _, text in seen.append(text); return text == article }
        let p = try await PageReading.read(url, host)
        #expect(p.text == article && seen == [form, article])
        let shown = try await WebPages.read(url, search: "", parts: "", room: 8_000, host: host)
        #expect(shown.contains("The ferry to the island") && !shown.contains("Get the harbour letter"))
    }

    @Test func aFreeReaderIsTriedWhenThePhoneIsRefused() async throws {
        let url = "https://example.org/refused", host = FakeHost(Settings(), phone: "refuse", free: ["parallel": "ok"])
        let p = try await PageReading.read(url, host)
        #expect(p.readBy == "Parallel" && p.text.contains("Words from Parallel.") && host.calls == ["parallel"])
    }

    @Test func aFreeReaderIsTriedWhenThePhoneAndBrowserGiveNoWords() async throws {
        let url = "https://example.org/empty", host = FakeHost(Settings(), phone: "empty", free: ["parallel": "ok"])
        let p = try await PageReading.read(url, host)
        #expect(p.readBy == "Parallel" && p.text.contains("Words from Parallel.") && host.calls == ["parallel"])
    }

    @Test func aRejectedPageWithWordsNeverGoesToAKagiOrFreeReader() async throws {
        let url = "https://example.org/menu"
        let host = FakeHost(Settings(), phone: "ok", free: ["parallel": "ok"], page: Web.Page(url: url, title: "Menu", text: "Home About Contact News Shop"))
        host.judge = { _, _, _ in false }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("a rejected page with words was sent on")
        } catch let e as PageUnread {
            #expect(host.calls.isEmpty, "a reader was called: \(host.calls)")
            #expect(e.why.contains("had words") && e.why.contains("main content") && !e.why.contains("no readable text"), "\(e.why)")
        }
    }

    @Test func aRejectedBrowserPageWithWordsNeverGoesToAFreeReader() async throws {
        let url = "https://example.org/menu"
        let host = FakeHost(Settings(), phone: "empty", browser: "Home About Contact News Shop", free: ["parallel": "ok"])
        host.judge = { _, _, _ in false }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("a rejected browser page with words was sent on")
        } catch let e as PageUnread {
            #expect(host.calls.isEmpty, "a reader was called: \(host.calls)")
            #expect(e.why.contains("had words") && e.why.contains("main content"), "\(e.why)")
        }
    }

    @Test func aCutPageNeverGoesToAFreeReader() async throws {
        let url = "https://example.org/long"
        let page = Web.Page(url: url, title: "Long", text: "", cut: true)
        let host = FakeHost(Settings(), phone: "ok", free: ["parallel": "ok"], page: page)
        host.judge = { _, _, _ in false }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("a cut page was sent on")
        } catch is PageUnread {
            #expect(host.calls.isEmpty, "a reader was called: \(host.calls)")
        }
    }

    @Test func aFormOnlyPageSaysOneLineWithOpenInBrowser() async throws {
        let c = try judged("formOnlyUnmarked"), form = c["form"]?.text ?? "", url = c["url"]?.text ?? ""
        let host = FakeHost(Settings(), phone: "ok", page: Web.Page(url: url, title: c["title"]?.text ?? "", text: form))
        host.judge = { _, _, _ in false }
        do {
            _ = try await WebPages.read(url, search: "", parts: "", room: 8_000, host: host)
            Issue.record("a form-only page was shown")
        } catch {
            let line = error.told("")
            #expect(!line.contains("\n") && line.contains("Open in browser") && line.contains(url) && line.lowercased().contains("could not read the page") && line.contains("Search results are not this page") && line.contains("must not be presented as it") && !line.contains("Welcome back"), "\(line)")
        }
    }

    @Test func readOutReadsTheJudgedArticleAndNotTheForm() async throws {
        let c = try judged("formUnmarked"), form = c["form"]?.text ?? "", article = c["article"]?.text ?? "", url = c["url"]?.text ?? ""
        let (a, chat, heard) = try await voiced(try StandIn())
        let host = FakeHost(Settings(), phone: "ok", browser: article, page: Web.Page(url: url, title: c["title"]?.text ?? "", text: form))
        host.judge = { _, _, text in text == article }
        a.page = { url in try await PageReading.read(url, host) }
        let reply = try await chat.audio(.read(url))
        #expect(reply.contains("Playing to the user"))
        let spoken = heard.all.joined()
        #expect(spoken.contains("The ferry to the island") && !spoken.contains("Get the harbour letter"), "\(spoken)")
        #expect(chat.entries.last?.kind == .audio)
    }

    @Test func readOutDoesNotReadAFormAloud() async throws {
        let c = try judged("formOnlyUnmarked"), form = c["form"]?.text ?? "", url = c["url"]?.text ?? ""
        let (a, chat, heard) = try await voiced(try StandIn())
        let host = FakeHost(Settings(), phone: "ok", page: Web.Page(url: url, title: c["title"]?.text ?? "", text: form, form: true))
        host.judge = { _, _, _ in false }
        a.page = { url in try await PageReading.read(url, host) }
        do {
            _ = try await chat.audio(.read(url))
            Issue.record("a form was read aloud")
        } catch {
            let line = error.told("")
            #expect(line.lowercased().contains("could not read this page") && line.contains("holds only a form") && !line.contains("Search results are not this page") && !line.contains("card offers") && !line.contains("Welcome back"), "\(line)")
        }
        #expect(heard.all.isEmpty)
    }

    @Test func aFailedReadOutOfAPageLeavesTheFailedCard() async throws {
        let c = try judged("formOnlyUnmarked"), form = c["form"]?.text ?? "", url = c["url"]?.text ?? ""
        let s = try StandIn(.call("read_out", #"{"source":"\#(url)"}"#), .words("I could not read it."))
        let (a, chat, _) = try await voiced(s)
        let host = FakeHost(Settings(), phone: "ok", page: Web.Page(url: url, title: c["title"]?.text ?? "", text: form, form: true))
        host.judge = { _, _, _ in false }
        a.page = { pageUrl in try await PageReading.read(pageUrl, host) }
        chat.submit("Read me \(url)")
        await chat.wait()
        let step = try #require(chat.entries.flatMap(\.steps).first { $0.tool == ReadOut.name })
        #expect(step.state == .failed)
        let card = try #require(step.readPage)
        #expect(card.failed && card.host == "example.org" && card.reason.contains("holds only a form"))
        #expect(ReadPageCard.failedCard(step) == card)
        #expect(!step.result.contains("Search results are not this page"), "\(step.result)")
        let modelBody = s.requests.filter { $0.path == "/v1/chat/completions" }.map(\.body).joined()
        #expect(modelBody.contains("Search results are not this page") && modelBody.contains("must not be presented as it"), "\(modelBody)")
    }

    @Test func aBrowserThatDidNotRunStopsWithItsOwnReasonAndCallsNoReader() async throws {
        let url = "https://example.org/drawn"
        let host = FakeHost(Settings(), phone: "empty", browserOutcome: .didNotRun(why: "the app is in the background"), free: ["parallel": "ok"])
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("an address went on after the browser did not run")
        } catch let e as PageUnread {
            #expect(e.why == PageUnread.noBrowser && host.calls.isEmpty, "\(e.why) calls \(host.calls)")
        }
    }

    @Test func aRejectedPhonePageWhoseBrowserDidNotRunSaysNoBrowser() async throws {
        let url = "https://example.org/drawn"
        let host = FakeHost(Settings(), phone: "ok", browserOutcome: .didNotRun(why: "the app is in the background"), free: ["parallel": "ok"])
        host.judge = { _, _, _ in false }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("a page whose browser did not run was reported as not the article")
        } catch let e as PageUnread {
            #expect(e.why == PageUnread.noBrowser && host.calls.isEmpty, "\(e.why) calls \(host.calls)")
        }
    }

    @Test func aRejectedFormPageWhoseBrowserDidNotRunSaysNoBrowser() async throws {
        let url = "https://example.org/search"
        let page = Web.Page(url: url, title: "Search", text: "Find a train to the harbour", form: true)
        let host = FakeHost(Settings(), phone: "ok", browserOutcome: .didNotRun(why: "the app is in the background"), free: ["parallel": "ok"], page: page)
        host.judge = { _, _, _ in false }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("a rejected form page whose browser did not run was reported as only a form")
        } catch let e as PageUnread {
            #expect(e.why == PageUnread.noBrowser && host.calls.isEmpty, "\(e.why) calls \(host.calls)")
        }
    }

    private var longArticle: String {
        (1...12).map { "Paragraph \($0) says that the ferry to the island runs again from Monday and carries forty people and their bikes on each trip." }.joined(separator: "\n\n")
    }

    @Test func aLongArticleIsNotThrownAwayWhenTheCheckSaysNo() async throws {
        let url = "https://example.org/ferry"
        let page = Web.Page(url: url, title: "The new ferry", text: longArticle, form: true)
        let host = FakeHost(Settings(), phone: "ok", browserOutcome: .didNotRun(why: "the app is in the background"), free: ["parallel": "ok"], page: page)
        host.judge = { _, _, _ in false }
        let p = try await PageReading.read(url, host)
        #expect(p.text == longArticle && p.doubt && host.calls.isEmpty)
        let shown = await WebPages.show(p, "", "", 6_000)
        #expect(shown.contains("Paragraph 12") && shown.contains(PageReading.doubt))
        host.judge = { _, _, _ in true }
        let sure = try await PageReading.read(url, host), plain = await WebPages.show(sure, "", "", 6_000)
        #expect(!sure.doubt && !plain.contains(PageReading.doubt))
    }

    @Test func theArticleOfTheBrowserIsTakenBeforeDoubtedWords() async throws {
        let url = "https://example.org/ferry"
        let host = FakeHost(Settings(), phone: "ok", browser: "The ferry runs again.", page: Web.Page(url: url, title: "Notice", text: longArticle))
        host.judge = { _, _, text in text == "The ferry runs again." }
        let p = try await PageReading.read(url, host)
        #expect(p.text == "The ferry runs again." && !p.doubt)
    }

    @Test func aPageThatNeverShowsInTimeCallsNoReader() async throws {
        let url = "https://example.org/drawn"
        let s = Stage([.lateCommit(10_000)])
        let host = FakeHost(Settings(), phone: "empty", free: ["parallel": "ok"])
        host.browserRun = { [reader = s.reader!] _ in try await reader.read(URL(string: url)!, most: 10_000) }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("an address went on after the page never showed")
        } catch let e as PageUnread {
            #expect(e.why == PageUnread.noBrowser && host.calls.isEmpty, "\(e.why) calls \(host.calls)")
        }
    }

    @Test func aGoodPageThatIsNotAnArticleIsReadAsThePagesMainContent() async throws {
        let models = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
        let s = try StandIn(models: models)
        s.on("/hours") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("<html><head><title>Harbour library</title></head><body><main><h1>Opening hours</h1><p>Monday to Friday, 9 to 17. Saturday, 10 to 14. Closed on Sundays. Tickets cost four euros.</p></main></body></html>".utf8)]) }
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"article":{"noul":1}}}"#) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(models.utf8), url: s.url), chatModel: "auto")
        await a.refresh()
        let p = try await PageReading.read("\(s.url)/hours")
        #expect(p.text.contains("Monday to Friday, 9 to 17"))
        let asked = try #require(s.requests.first { $0.path == "/v1/systemone" })
        #expect(asked.body.contains("main content") && asked.body.contains("this address"), "\(asked.body)")
    }

    @Test func aLateJudgeCountsAsYes() async throws {
        let models = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
        let s = try StandIn(models: models)
        s.on("/hours") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("<html><head><title>Harbour library</title></head><body><main><p>Monday to Friday, 9 to 17. Tickets cost four euros.</p></main></body></html>".utf8)]) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        // A decision model whose answer is held past the judge's wait.
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(models.utf8), url: s.url), chatModel: "auto")
        await a.refresh()
        s.on("/v1/systemone") { r in
            let words = r.body.contains("Tickets cost four euros")
            return .json(200, #"{"answers":{"article":{"noul":\#(words ? 1 : 0)}}}"#)
        }
        s.hold("/v1/systemone")
        let p = try await PageReading.read("\(s.url)/hours")
        #expect(p.text.contains("Monday to Friday"))
        s.release("/v1/systemone")
        try await until { s.requests.contains { $0.path == "/v1/systemone" } }
        #expect(s.requests.contains { $0.path == "/v1/systemone" && $0.body.contains("main content") && $0.body.contains("this address") })
    }

    @Test func aMissingDecisionModelCountsAsYesEvenWithAPasswordField() async throws {
        let s = try StandIn()
        let notice = String(repeating: "Notice to residents: the water will be turned off on Tuesday from nine to noon while the main is repaired. Fill a container the night before. The library has drinking water during the works. ", count: 4)
        let html = "<html><head><title>Water notice</title></head><body><main><p>\(notice)</p><form><input type=\"password\"><button>Sign in</button></form></main></body></html>"
        s.on("/notice") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(html.utf8)]) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        await a.refresh()
        let p = try await PageReading.read("\(s.url)/notice")
        #expect(p.text.contains("water will be turned off"))
    }

    @Test func aPasswordPageWithWordsIsJudgedNotRefused() async throws {
        let url = "https://example.org/notice"
        let notice = String(repeating: "Notice to residents: the water will be turned off on Tuesday from nine to noon while the main is repaired. Fill a container the night before. ", count: 4)
        let page = Web.Page(url: url, title: "Water notice", text: notice, signIn: true)
        let host = FakeHost(Settings(), phone: "ok", page: page)
        var judged = 0
        host.judge = { _, _, _ in judged += 1; return true }
        let yes = try await PageReading.read(url, host)
        #expect(yes.text == notice && judged == 1)
        host.judge = { _, _, _ in judged += 1; return false }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("a password page was read although the judge said no")
        } catch {
            let line = error.told("")
            #expect(line.lowercased().contains("sign-in") && line.contains("Search results are not this page") && line.contains("must not be presented as it"), "\(line)")
        }
        #expect(judged == 2)
    }

    @Test func atMostTwoJudgeCallsAndOnePerReaderResult() async throws {
        let url = "https://example.org/menu"
        let form = Web.Page(url: url, title: "Menu", text: "Get the harbour letter\n\nYour e-mail\nSubscribe\nOne mail each Friday, no more.")
        let host = FakeHost(Settings(), phone: "ok", browser: form.text, free: ["parallel": "ok"], page: form)
        var judged: [String] = []
        host.judge = { _, _, text in judged.append(text); return false }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("two no answers did not stop the read")
        } catch is PageUnread {}
        #expect(judged.count == 2 && host.calls.isEmpty, "judged \(judged.count), readers \(host.calls)")
    }

    @Test func aRefusedPageSaysItWasRefusedNotEmptyForm() async throws {
        let host = FakeHost(Settings(), phone: "refuse")
        do {
            _ = try await PageReading.read("https://example.org/closed", host)
            Issue.record("a refusal was read")
        } catch {
            let line = error.told("")
            #expect(line.contains("turned the phone away") && line.contains("Search results are not this page") && !line.contains("holds only a form"), "\(line)")
        }
    }

    @Test func aRejectedPageWithAFormSaysOnlyAFormAndOneWithWordsSaysWordsWereNotItsMainContent() async throws {
        let url = "https://example.org/signin"
        let formPage = await Web.read(html: "<html><head><title>Sign in</title></head><body><main><h1>Welcome back</h1><form><p>Your e-mail</p><input name=\"email\"></form></main></body></html>", at: URL(string: url)!, cut: false)
        let formHost = FakeHost(Settings(), phone: "ok", page: formPage)
        formHost.judge = { _, _, _ in false }
        do {
            _ = try await PageReading.read(url, formHost)
            Issue.record("a form-only page was read")
        } catch {
            let line = error.told("")
            #expect(line.contains("holds only a form") && line.contains("Search results are not this page"), "\(line)")
        }
        let plain = Web.Page(url: url, title: "Menu", text: "Home About Contact News")
        let host = FakeHost(Settings(), phone: "ok", page: plain)
        host.judge = { _, _, _ in false }
        do {
            _ = try await PageReading.read(url, host)
            Issue.record("a rejected page without words was read")
        } catch {
            let line = error.told("")
            #expect(line.contains("had words") && line.contains("main content") && !line.contains("no readable text") && !line.contains("holds only a form"), "\(line)")
        }
    }

    @Test func classesAndIdsDoNotRemoveContentButDialogsDo() throws {
        let html = "<body><main><div class=\"paywall-content\"><p>Article in a paywall class stays.</p></div>" +
            "<section id=\"dialog\"><p>Section named dialog stays.</p></section>" +
            "<div id=\"page\" class=\"modal-ready\"><p>Page named modal-ready stays.</p></div>" +
            "<dialog><p>Tag dialog leaves.</p></dialog>" +
            "<div role=\"dialog\"><p>Role dialog leaves.</p></div>" +
            "<div role=\"alertdialog\"><p>Alert dialog leaves.</p></div>" +
            "<div aria-modal=\"true\"><p>Aria modal leaves.</p></div></main></body>"
        let text = Web.text(html: html).text
        #expect(text.contains("Article in a paywall class stays") && text.contains("Section named dialog stays") && text.contains("Page named modal-ready stays"), "\(text)")
        #expect(!text.contains("Tag dialog leaves") && !text.contains("Role dialog leaves") && !text.contains("Alert dialog leaves") && !text.contains("Aria modal leaves"), "\(text)")
    }

    @Test func ownHtmlFilesKeepDialogAndNewsletterWords() async throws {
        let dir = URL.temporaryDirectory.appending(path: "own-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let file = dir.appending(path: "note.html")
        let html = "<html><head><title>Own file</title></head><body><table class=\"newsletter\"><tr><td>Newsletter table words stay.</td></tr></table><dialog><p>Own dialog words stay.</p></dialog></body></html>"
        try Data(html.utf8).write(to: file)
        let got = try await FileReader.read(file, as: "note.html", sees: nil, eye: nil) { _, _ in }
        let words = got.text.parts.joined(separator: "\n")
        #expect(words.contains("Newsletter table words stay.") && words.contains("Own dialog words stay."), "\(words)")
    }

    @Test func aPageDrawnByScriptsIsDrawnBeforeOutsideReaders() async throws {
        let models = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
        let s = try StandIn(models: models)
        let html = "<html><head><title>Harbour news</title></head><body><main><div><h2>Get the harbour letter</h2><p>Your e-mail</p><p>Subscribe</p><button>Subscribe</button></div></main>" +
            "<script>document.querySelector('div').innerHTML = '<h1>The new ferry</h1><p>The ferry to the island runs again from Monday. It carries forty people and their bikes, and the crossing takes twelve minutes.</p>';</script></body></html>"
        s.on("/drawn") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data(html.utf8)]) }
        s.on("/v1/systemone") { r in
            let drawn = r.body.contains("ferry to the island")
            return .json(200, #"{"answers":{"article":{"noul":\#(drawn ? 1 : 0)}}}"#)
        }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(models.utf8), url: s.url), chatModel: "auto")
        await a.refresh()
        let p = try await PageReading.read("\(s.url)/drawn")
        #expect(p.text.contains("ferry to the island") && !p.text.contains("Get the harbour letter"), "\(p.text)")
    }

    @Test func aShopListingIsReadWithoutTheJudge() async throws {
        let models = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
        let s = try StandIn(.words("{}"), models: models)
        s.on("/listing") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("<html><head><title>Desk lamp</title></head><body><main><h1>Desk lamp</h1><p>Price 12 EUR. Seller: example shop. Shipping: 3 EUR.</p></main></body></html>".utf8)]) }
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"article":{"noul":0}}}"#) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(models.utf8), url: s.url), chatModel: "auto")
        await a.refresh()
        let chat = ChatModel(a)
        let args = try #require(Arguments(#"{"action":"check","link":"\#(s.url)/listing"}"#))
        let out = try await chat.shopAction(args)
        #expect(out != "Could not open this page.", "\(out)")
        #expect(!s.requests.contains { $0.path == "/v1/systemone" }, "the listing was judged")
    }

    @Test func theDecisionModelJudgesThePageBeforeItCounts() async throws {
        let models = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
        let s = try StandIn(models: models)
        s.on("/page") { _ in .init(type: "text/html; charset=utf-8", pieces: [Data("<html><head><title>Harbour news</title></head><body><main><div><h2>Get the harbour letter</h2><p>Your e-mail</p><p>Subscribe</p><p>One mail each Friday, no more.</p></div></main></body></html>".utf8)]) }
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"article":{"noul":0}}}"#) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(models.utf8), url: s.url), chatModel: "auto")
        await a.refresh()
        do {
            _ = try await PageReading.read("\(s.url)/page")
            Issue.record("the form counted as the article")
        } catch is PageUnread {}
        #expect(s.requests.contains { $0.path == "/v1/systemone" && $0.body.contains("main content") && $0.body.contains("this address") })
    }

    @Test func publicRefusalsFollowTheChainWithItsRestsAndOffSwitches() async throws {
        let now = Date(timeIntervalSince1970: 1_000)
        for c in all["fallback"]?.items ?? [] {
            let name = c["name"]?.text ?? ""
            let off = Set((c["off"]?.items ?? []).compactMap(\.text))
            var rests: [String: SearchRest] = [:]
            for f in c["rests"]?.fields ?? [] { rests[f.key] = SearchRest(until: now.addingTimeInterval(Double(f.value.count ?? 0)), reason: "fault") }
            var free: [String: String] = [:]
            for f in c["free"]?.fields ?? [] { free[f.key] = f.value.text }
            var st = Settings(); st.searchOff = off; st.searchRests = rests
            let host = FakeHost(st, publicURL: name != "privateRefusal", kagi: c["kagi"]?.flag ?? false, phone: c["phone"]?.text ?? "", browser: c["browser"]?.flag == true ? "Words drawn by the browser." : nil, free: free)
            do {
                let p = try await PageReading.read(c["url"]?.text ?? "", host)
                #expect(p.readBy == c["readBy"]?.text, "\(name) readBy")
                #expect(PageReading.sourceLine(p.readBy) == c["source"]?.text, "\(name) source")
                if name == "allFail" { Issue.record("allFail should throw") }
                if !(c["readBy"]?.text ?? "").isEmpty { #expect(!p.text.isEmpty) }
            } catch is PageUnread {
                #expect(name == "allFail")
            } catch let e as PageAnswered {
                #expect(name == "privateRefusal" && e.status == 403)
            }
            #expect(host.calls == (c["called"]?.items ?? []).compactMap(\.text), "\(name) calls")
        }
    }

    @Test func addressesAndTheKagiHook() {
        #expect(PageReading.isPublic("https://example.com/a"))
        #expect(!PageReading.isPublic("http://192.168.1.20/page") && !PageReading.isPublic("http://localhost/page") && !PageReading.isPublic("http://printer.local/page") && !PageReading.isPublic("https://user:pass@example.com/page"))
        #expect(PageReading.hasLongToken("https://example.com/a?token=12345678901234567890123456789012") && !PageReading.hasLongToken("https://example.com/a?id=7"))
        #expect(PageReading.withoutQuery("https://example.com/a?token=12345678901234567890123456789012") == "https://example.com/a")
        #expect(!PageReading.KagiExtract.signedIn(Settings()))
        #expect(PageReading.sourceLine("Kagi") == "Read through Kagi · about 0.4 cents")
    }

    private func paged(_ n: Int) -> Web.Page {
        let body = (1...n).map { i in i == 1 ? "![Solar over time](https://example.com/1.png)" : "![Chart \(i)](https://example.com/\(i).png)" }.joined(separator: "\n\n")
        let pics = [Web.Picture(address: "https://example.com/1.png", alt: "", caption: "Solar over time", figure: true)] + (2...max(2, n)).prefix(n - 1).map { Web.Picture(address: "https://example.com/\($0).png", alt: "Chart \($0)", caption: "", figure: false) }
        return Web.Page(url: "https://example.com/a", title: "Solar", text: "Words before.\n\n\(body)\n\nWords after.", pictures: pics)
    }

    @Test func sixAtMostThreeAtOnceAndMoreIsOffered() async throws {
        let p = paged(8)
        let host = FakeHost(Settings(), phone: "ok", page: p)
        PageReading.host = host
        defer { PageReading.host = nil; PageReading.forgetPictures() }
        let out = try await WebPages.read("https://example.com/a", search: "", parts: "", room: 8_000, host: host)
        #expect(host.looks.count == 6 && host.maxActive <= 3)
        #expect(out.contains("[Picture 1, a chart, described by your server: Bars compare Nano and four others. Caption on the page: Solar over time. Address: https://example.com/1.png]"))
        #expect(out.contains("Ask to see more of the pictures"))
        #expect(PageReading.picture("https://example.com/1.png") != nil)
    }

    @Test func noVisionModelUsesCaptionsOnceAndMakesNoLook() async throws {
        let p = Web.Page(url: "https://example.com/a", title: "Solar", text: "Words.\n\n![Solar by year](https://example.com/a.png)\n\n![Other](https://example.com/b.png)\n\n![Third](https://example.com/c.png)", pictures: [
            Web.Picture(address: "https://example.com/a.png", alt: "Solar by year", caption: "", figure: false),
            Web.Picture(address: "https://example.com/b.png", alt: "Other", caption: "", figure: false),
            Web.Picture(address: "https://example.com/c.png", alt: "Third", caption: "", figure: false),
        ])
        let host = FakeHost(Settings(), phone: "ok", page: p); host.capsVision = false; host.capsKnown = true
        PageReading.host = host
        defer { PageReading.host = nil; PageReading.forgetPictures() }
        let out = try await WebPages.read("https://example.com/a", search: "", parts: "", room: 8_000, host: host)
        #expect(host.looks.isEmpty && out.contains("This page has 3 pictures. No model on this server looks at pictures, so only their captions are given.") && out.contains("Solar by year"))
    }

    @Test func anUnknownListTriesAndARefusalKeepsItsCaption() async throws {
        let p = paged(3)
        let host = FakeHost(Settings(), phone: "ok", page: p); host.capsVision = true; host.capsKnown = false; host.refuseOne = true
        PageReading.host = host
        defer { PageReading.host = nil; PageReading.forgetPictures() }
        let out = try await WebPages.read("https://example.com/a", search: "", parts: "", room: 8_000, host: host)
        #expect(host.looks.count == 3 && out.contains("Chart 2") && out.contains("Bars compare Nano"))
    }
}
