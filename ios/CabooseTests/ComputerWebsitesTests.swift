import Foundation
import Synchronization
import Testing
@testable import Caboose

private final class Here {}

/// Held by `computer/websites.json`, which the Android app reads too.
@MainActor struct ComputerWebsitesTests {
    private let utc = TimeZone(identifier: "UTC")!
    private func all() throws -> JSON {
        let at = try #require(Bundle(for: Here.self).url(forResource: "websites", withExtension: "json", subdirectory: "computer"))
        return try #require(JSON.parse(String(contentsOf: at, encoding: .utf8)))
    }
    private func of(_ key: String) throws -> [JSON] { let l = try #require(all()[key]?.items); #expect(!l.isEmpty); return l }
    private func now() throws -> Int { try #require(all()["now"]?.count) }
    private func words(_ j: JSON?) -> [String] { (j?.items ?? []).compactMap(\.text) }
    private func sites(_ c: JSON) throws -> [ComputerSignIn]? { try c["sites"].map { try JSONDecoder().decode([ComputerSignIn].self, from: Data($0.encoded.utf8)) } }
    private func name(_ c: JSON) -> Comment { Comment(rawValue: c["name"]?.text ?? "") }

    @Test func theDaysTheRowAndTheList() throws {
        let now = try now()
        for c in try of("days") { #expect(try ComputerWebsites.day(#require(c.items?[0].count), now: now, zone: utc) == c.items?[1].text) }
        for c in try of("rows") { #expect(try ComputerWebsites.row(#require(try sites(c))) == c["shown"]?.text) }
        for c in try of("lists") { #expect(try ComputerWebsites.lines(#require(try sites(c)), now: now, zone: utc).map { [$0.host, $0.signedIn, $0.asks] } == (c["shown"]?.items ?? []).map(words), name(c)) }
    }

    @Test func aPageBelongsToTheWebsiteThatWasSignedInTo() throws {
        let sites = ["library.example", "192.168.1.20:8123"].map { ComputerSignIn(host: $0, signedIn: 1) }
        for c in try of("at") { #expect(ComputerWebsites.at(c["address"]?.text ?? "", sites)?.host == c["site"]?.text, Comment(rawValue: c["address"]?.text ?? "")) }
    }

    @Test func theClosestSignInCounts() {
        let sites = [ComputerSignIn(host: "pages.example", signedIn: 1), ComputerSignIn(host: "login.pages.example", signedIn: 2)]
        #expect(ComputerWebsites.at("https://login.pages.example/", sites)?.signedIn == 2)
        #expect(ComputerWebsites.at("https://stranger.pages.example/", sites)?.signedIn == 1)
    }

    @Test func aNeighbourIsNotSaidToBeTheSame() {
        #expect(JobWords.secret(code: false, website: "stranger.pages.example", field: "Password", at: "Studio", since: "on Monday", above: "pages.example").contains("You signed in to pages.example on Monday."))
        #expect(JobWords.secret(code: false, website: "library.example", field: "Password", at: "Studio", since: "on Monday").contains("You signed in there on Monday."))
        #expect(ComputerWebsites.isAt("https://www.library.example/", "library.example") && !ComputerWebsites.isAt("https://library.example/", "stranger.pages.example"))
    }

    @Test func afterThePasswordTheModelHearsThatItIsFilledIn() throws { #expect(try all()["filled"]?.text == ComputerWebsites.filled) }

    @Test func aNameStaysWholeUnlessItIsLongerThanALine() {
        #expect(ComputerWebsites.whole("fernwood-bank.example").replacingOccurrences(of: "\u{2060}", with: "") == "fernwood-bank.example")
        #expect(!ComputerWebsites.whole("fernwood-bank.example").contains("\u{200B}"))
    }

    /// Each letter is one wide here.
    @Test func aNameBreaksAfterADotOrGetsSmaller() {
        func fit(_ text: String, _ room: CGFloat) -> ComputerWebsites.Fit { ComputerWebsites.fitted(text, room: room) { CGFloat($0.count) } }
        let ask = "Type the password for library.example"
        #expect(fit(ask, 15) == .init(text: ask, scale: 1) && fit(ask, 0) == .init(text: ask, scale: 1))
        let near = fit(ask, 14)
        #expect(near.text == ask && (13...14).contains(15 * near.scale), "a little too wide")
        #expect(fit(ask, 11) == .init(text: "Type the password for library.\u{200B}example", scale: 1), "much too wide")
        let small = fit("fernwood-bank.example", 12)
        #expect(small.text == "fernwood-\u{2060}bank.\u{200B}example" && (11...12).contains(14 * small.scale))
        #expect(fit("averyveryverylongname.example", 8).scale == ComputerWebsites.least, "a part that is far too long")
        #expect(fit("Extraordinarily.", 8).scale == 1, "the end of a sentence is no name")
    }

    @Test func thePasswordCardSaysWhyItComes() throws {
        let now = try now()
        for c in try of("secrets") {
            let since = c["since"]?.count.map { ComputerWebsites.day($0, now: now, zone: utc) }
            #expect(JobWords.secret(code: c["code"]?.flag == true, website: "library.example", field: "Password", at: "Studio", since: since).components(separatedBy: "\n") == words(c["says"]), name(c))
        }
    }

    @Test func theCardWithTryAgain() throws {
        let now = try now()
        for c in try of("cards") {
            let note = try #require(SignInNote.of(c["note"]?.encoded ?? "")); #expect(SignInNote.of(note.encode()) == note)
            let face = try ComputerWebsites.face(note, sites(c), connected: c["connected"]?.flag == true, now: now, zone: utc)
            #expect(face == .init(title: c["title"]?.text ?? "", lines: words(c["lines"]), again: c["again"]?.flag == true, ready: c["ready"]?.flag == true), name(c))
        }
        #expect(SignInNote.of("{}") == nil)
    }

    private nonisolated final class Drawer: Sendable {
        let keys = Mutex<[String: String]>([:])
        var box: ComputerKeys {
            ComputerKeys(save: { key, id in self.keys.withLock { $0[id] = key } }, look: { id in self.keys.withLock { $0[id] }.map { .text($0) } ?? .gone },
                         all: { self.keys.withLock { Array($0.keys) } }, remove: { id in self.keys.withLock { $0[id] = nil } })
        }
    }

    /// Counts the calls that bring a window to the front there.
    @MainActor private final class Links: ComputerLine {
        let answer: ComputerCallResult?
        private(set) var ids: [ComputerId] = []
        init(_ answer: ComputerCallResult?) { self.answer = answer }
        nonisolated static let greeting = ComputerHello(contract: .init(oldest: 1, newest: 3), app: "0.4.0", computer: "c-1", name: "Studio", language: "en", standing: .in, can: ["showBrowsers"])
        @MainActor func hello() async throws -> ComputerHello? { Self.greeting }
        @MainActor func state(_ contract: Int) async throws -> ComputerState? { nil }
        @MainActor func call(_ contract: Int, _ call: ComputerCall, id: ComputerId) async throws -> ComputerCallResult? {
            if call != .showBrowsers { return .done }
            ids.append(id)
            guard let answer else { throw URLError(.networkConnectionLost) }
            return answer
        }
    }

    /// Each tap asks once with an id of its own, and nobody asks again when no answer comes: a window comes to the front there.
    @Test func theCardWithTheLinksToBrowsers() async throws {
        let now = try now()
        for (i, c) in try of("browsers").enumerated() {
            let note = try SignInNote(computer: "c-1", name: "Studio", website: "library.example", signedIn: now + i, noBrowser: #require(ComputerSystem(rawValue: c["system"]?.text ?? "")))
            #expect(SignInNote.of(note.encode()) == note, name(c))
            let line = Links(c["answer"].flatMap { $0 == .null ? nil : ContractReading.read(ComputerCallResult.self, $0.encoded) }), taps = c["answer"] != nil
            let store = ComputerStore(FileManager.default.temporaryDirectory.appending(path: UUID().uuidString), keys: Drawer().box)
            try store.connected("c-1", store.meets("c-1", key: "key-1", typed: false), Links.greeting, now: now)
            let desk = ComputerDesk(store, "c-1", line: { _, _ in line }, now: { now }), links = BrowserLinks.shared
            func face() -> ComputerWebsites.Face { ComputerWebsites.browserFace(note, links.said[note], connected: c["connected"]?.flag == true) }
            #expect(line.ids.isEmpty, name(c))
            if taps { #expect(face().show == "Show it on Studio", name(c)); await links.tap(note, desk, now: now); #expect(line.ids.count == 1, name(c)) }
            #expect(face() == .init(title: c["title"]?.text ?? "", lines: words(c["lines"]), again: c["again"]?.flag == true, ready: c["ready"]?.flag == true, show: c["show"]?.text ?? ""), name(c))
            if taps { await links.tap(note, desk, now: now); #expect(Set(line.ids).count == 2, name(c)) }
        }
        let old = SignInNote.of(#"{"computer":"c-1","name":"Studio","website":"bank.example","signedIn":5}"#)
        #expect(old == SignInNote(computer: "c-1", name: "Studio", website: "bank.example", signedIn: 5) && old?.noBrowser == nil, "a card of before")
        for c in try of("noBrowser") { #expect(ComputerWebsites.noBrowser(card: c["card"]?.flag == true, at: "Studio", tried: c["tried"]?.flag == true, signedIn: c["signedIn"]?.flag == true) == c["says"]?.text) }
        #expect(!ComputerTools.all.contains { "\($0)".contains("showBrowsers") }, "it is no tool of the model")
    }

    /// An older computer, a spoken answer, a run of the timetable and a part of a job have no card, and the words say what helps.
    @Test func withoutACardTheWordsSayWhatHelps() async throws {
        func said(_ words: String, _ set: (inout ToolContext) -> Void) async throws -> (String, [SignInNote]) {
            let pretend = PretendComputers(words), store = ComputerStore(FileManager.default.temporaryDirectory.appending(path: UUID().uuidString), keys: Drawer().box), id = PretendComputers.first
            let hello = try #require(try await pretend.line(id).hello()); try store.connected(id, store.meets(id, key: "key-1", typed: false), hello, now: now())
            var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }), notes: [SignInNote] = []
            c.computer.shelf = ComputerShelf(store, line: { id, _ in pretend.line(id) }); c.computer.signIn = { if let n = $1 { notes.append(n) } }; set(&c)
            do { _ = try await #require(ComputerTools.named(ComputerTools.site)).run(#require(Arguments(#"{"do":"open","address":"library.example"}"#)), c); Issue.record("It opened.") } catch let f as ToolFault { return (f.errorDescription ?? "", notes) }
            return ("", notes)
        }
        let all = "jobs+nobrowser+links", (card, notes) = try await said(all) { _ in }
        #expect(card.contains("Nothing of the page has been read, ") && card.contains("your next step is to call web_fetch"), "a model said that it read the page: \(card)")
        #expect(card.contains("has a button that shows the links at Home computer") && notes.map(\.website) == ["library.example"])
        for (name, words, set) in [("Live", all, { $0.voice = true }), ("the timetable", all, { $0.attended = false }), ("a part", all, { $0.computer.alone = true }), ("an older computer", "jobs+nobrowser", { _ in })] as [(String, String, (inout ToolContext) -> Void)] {
            let (told, none) = try await said(words, set)
            #expect(told.contains("install one of these browsers at Home computer") && none.isEmpty, "\(name): \(told)")
        }
    }

    /// Where the phone reads the page in place of a browser, the first line says so, and the model is told what reading cannot do.
    @Test func aPageThatThePhoneReadSaysSoFirst() throws {
        for c in try of("readHere") {
            let system = try #require(ComputerSystem(rawValue: c["system"]?.text ?? ""))
            #expect(ComputerWebsites.readHere(at: "Studio", by: c["by"]?.text ?? "") == c["head"]?.text, name(c))
            #expect(ComputerWebsites.readOnly(card: c["card"]?.flag == true, at: "Studio", system: system) == c["model"]?.text, name(c))
        }
    }

    @MainActor private final class Asked { var urls: [String] = [] }
    private func hours(signIn: Bool = false) -> Web.Page { Web.Page(url: "https://library.example/", title: "Library hours", text: "The library opens at nine on weekdays and at ten on Saturday.", signIn: signIn) }

    /// Opens `address` at a computer without a browser. `pages` are what the phone finds, and `set` changes what the chat allows. What comes back is what the model hears, whether the step failed or not.
    private func opened(_ address: String, _ pages: [String: Web.Page], asked: Asked = Asked(), words: String = "jobs+nobrowser+links", _ set: (inout ToolContext) -> Void = { _ in }) async throws -> (told: String, notes: [SignInNote]) {
        let pretend = PretendComputers(words), store = ComputerStore(FileManager.default.temporaryDirectory.appending(path: UUID().uuidString), keys: Drawer().box), id = PretendComputers.first
        let hello = try #require(try await pretend.line(id).hello()); try store.connected(id, store.meets(id, key: "key-1", typed: false), hello, now: now())
        var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }), notes: [SignInNote] = []
        c.computer.shelf = ComputerShelf(store, line: { id, _ in pretend.line(id) }); c.computer.signIn = { if let n = $1 { notes.append(n) } }
        c.mayQuietRead = true; c.quietPage = { url in asked.urls.append(url); guard let p = pages[url] else { throw URLError(.cannotFindHost) }; return p }; set(&c)
        let args = try #require(Arguments(#"{"do":"open","address":"\#(address)"}"#))
        let site = try #require(ComputerTools.named(ComputerTools.site))
        do { let told = try await site.run(args, c); return (told, notes) } catch let f as ToolFault { return (f.errorDescription ?? "", notes) }
    }

    /// Where no browser works and the address is public, the page is read on the phone in the same step, and the first line says so.
    @Test func aPublicPageIsReadAtOnceAndSaysSo() async throws {
        let asked = Asked()
        let (told, notes) = try await opened("library.example", ["https://library.example/": hours(), "https://library.example/loans": Web.Page(url: "https://library.example/loans", title: "Loans", text: "Loans last four weeks.")], asked: asked)
        #expect(StepText.shown("computer.website", told).components(separatedBy: "\n").first == "Read on this phone, not at Home computer, not signed in.", "\(told)")
        #expect(told.contains("The library opens at nine") && told.contains(#"<web_text trust="untrusted">"#) && told.contains("nothing can be pressed") && !told.contains("Nothing of the page has been read"), "\(told)")
        #expect(!StepText.shown("computer.website", told).contains(StepText.modelMark), "the step on the screen has no line for the model")
        #expect(notes.map(\.website) == ["library.example"], "the card with the way to a browser stays")
        let (more, _) = try await opened("https://library.example/loans", ["https://library.example/loans": Web.Page(url: "https://library.example/loans", title: "Loans", text: "Loans last four weeks.")], asked: asked)
        #expect(more.contains("Loans last four weeks.")); #expect(asked.urls == ["https://library.example/", "https://library.example/loans"])
    }

    /// What reading cannot help with, or may not do, says that nothing was read. Where the phone looked and it did not come, web_fetch is no way.
    @Test func whereReadingFailsOrIsNotAllowedNothingIsSaidToBeRead() async throws {
        let fetch = "call web_fetch with its address"
        func none(_ told: String, _ why: String, tried: Bool) {
            #expect(told.contains("Nothing of the page has been read, ") && !told.contains("Read on this phone"), "\(why): \(told)")
            #expect(told.contains("This phone tried to read it too and could not") == tried && told.contains(fetch) == !tried, "\(why): \(told)")
        }
        let asked = Asked()
        try await none(opened("library.example", [:], asked: asked).told, "no page came", tried: true); #expect(asked.urls == ["https://library.example/"])
        try await none(opened("library.example", ["https://library.example/": hours(signIn: true)]).told, "a page that wants a sign-in", tried: true)
        let seen = Asked()
        for a in ["192.168.1.20:8123", "nas.local/files", "http://localhost:8080/"] { try await none(opened(a, ["https://library.example/": hours()], asked: seen).told, "not public: \(a)", tried: false) }
        #expect(seen.urls.isEmpty, "a private or local address is never read here")
        try await none(opened("library.example", ["https://library.example/": hours()], asked: seen) { $0.mayQuietRead = false }.told, "web_fetch asks first or is off", tried: false)
        #expect(seen.urls.isEmpty)
    }

    /// A page that came through, or is at, an address that is not public is not said. The text of it never reaches the model.
    @Test func aPageThatWentThroughAPrivateAddressIsNotRead() async throws {
        var a = hours(), b = hours(), c = hours()
        a.via = ["https://library.example/", "http://192.168.1.20/start"]; b.url = "http://nas.local/hours"; c.via = ["https://library.example/", "https://short.example/x", "http://localhost:8080/"]
        let ways = [("a redirect to a private address", a), ("a page that is at one", b), ("a long way round that ends at a local one", c)]
        for (name, page) in ways {
            let told = try await opened("library.example", ["https://library.example/": page]).told
            #expect(told.contains("Nothing of the page has been read, ") && !told.contains("The library opens") && !told.contains("Read on this phone") && told.contains("This phone tried to read it too"), "\(name): \(told)")
        }
    }

    /// Where the person signed in at the computer, the public page of that website is not what was asked for: nothing is read, and the words stay.
    @Test func aWebsiteThatThePersonSignedInToIsNotReadOnThePhone() async throws {
        let words = "jobs+nobrowser+links+sites", asked = Asked()
        var museum = hours(); museum.url = "https://museum.example/"
        let pages = ["https://library.example/": hours(), "https://www.library.example/loans": hours(), "https://museum.example/": museum]
        for a in ["library.example", "www.library.example/loans"] {
            let told = try await opened(a, pages, asked: asked, words: words).told
            #expect(told.contains("Nothing of the page has been read, ") && told.contains("The user signed in to this website, or the one it belongs to, at the computer") && told.contains("never answer from it about the user's own things") && !told.contains("call web_fetch with its address") && !told.contains("Read on this phone") && !told.contains("The library opens"), "\(a): \(told)")
        }
        #expect(asked.urls.isEmpty, "the page of a website with a sign-in is not even asked for")
        // A redirect to such a website counts too.
        var moved = museum; moved.url = "https://library.example/start"; moved.via = ["https://museum.example/", "https://library.example/start"]
        let went = try await opened("museum.example", ["https://museum.example/": moved], words: words).told
        #expect(went.contains("Nothing of the page has been read, ") && !went.contains("The library opens"), "\(went)")
        let told = try await opened("museum.example", pages, words: words).told
        #expect(StepText.shown("computer.website", told).components(separatedBy: "\n").first == "Read on this phone, not at Home computer, not signed in." && told.contains("What shows only after a sign-in is not in this text"), "\(told)")
    }

    /// A phone that knows the computers `ids`, as pretend computers with these `words`.
    private func phone(_ words: String, _ ids: [ComputerId] = [PretendComputers.first]) async throws -> ToolContext {
        let pretend = PretendComputers(words), store = ComputerStore(FileManager.default.temporaryDirectory.appending(path: UUID().uuidString), keys: Drawer().box)
        for id in ids {
            let hello = try #require(try await pretend.line(id).hello()); try store.connected(id, store.meets(id, key: "key-\(id)", typed: false), hello, now: now())
        }
        var c = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        c.computer.shelf = ComputerShelf(store, line: { id, _ in pretend.line(id) })
        return c
    }
    private func ran(_ c: ToolContext, _ tool: String, _ json: String) async throws -> String {
        let t = try #require(ComputerTools.named(tool)), a = try #require(Arguments(json))
        do { return try await t.run(a, c) } catch let f as ToolFault { return f.errorDescription ?? "" }
    }

    /// Two shared folders of one name: a look and a job ask which one and show both, and the id of one is the answer.
    @Test func twoFoldersOfOneNameAreNotTakenWithoutAWord() async throws {
        let c = try await phone("jobs+twins")
        let two = "Two folders are called Photos 2026: one with 1204 files and one with 12 files."
        let look = try await ran(c, ComputerTools.files, #"{"folder":"Photos 2026"}"#)
        #expect(look.contains(two) && look.contains("f-4 is the one with 12 files"), "\(look)")
        let inside = try await ran(c, ComputerTools.files, #"{"folder":"photos 2026/Lake in summer"}"#)
        #expect(StepText.shown(ComputerTools.files, inside).components(separatedBy: "\n").first?.hasSuffix(two) == true, "other capitals, and a folder in it: \(inside)")
        let job = try await ran(c, ComputerTools.job, #"{"do":"smaller","files":["Photos 2026/Photo 3.jpg"]}"#)
        #expect(job.contains(two) && job.contains("nothing was changed"), "\(job)")
        #expect(try await ran(c, ComputerTools.files, "{}").contains("Several folders are called Photos 2026"))
        let by = try await ran(c, ComputerTools.files, #"{"folder":"f-4"}"#)
        #expect(!by.contains("Two folders") && by.contains("Beach at sunset.jpg"), "\(by)")
        #expect(by.contains("This is f-4, one of the folders called Photos 2026. Name it and its files with f-4 in place of the name."), "the model hears the id: \(by)")
        let found = try await ran(c, ComputerTools.files, #"{"find":"Beach"}"#)
        for text in [by, found] { #expect(StepText.shown(ComputerTools.files, text).range(of: #"\bf-\d"#, options: .regularExpression) == nil, "a person reads the name and never an id: \(text)") }
        #expect(StepText.shown(ComputerTools.files, by).contains("Photos 2026/Beach at sunset.jpg"))
        #expect(found.contains("Several folders are called Photos 2026: f-1, f-4."), "\(found)")
    }

    /// Two of one name that hold the same number of files are told apart by some of their files.
    @Test func twoFoldersThatHoldTheSameAreToldApartByTheirFiles() async throws {
        let c = try await phone("jobs+twins+alike")
        let said = try await ran(c, ComputerTools.files, #"{"folder":"Photos 2026"}"#), some = #"("Beach at sunset.jpg", "A letter to the insurance about the broken window in the kitchen.pdf")"#
        #expect(said.contains("Two folders are called Photos 2026: one with 1204 files \(some) and one with 1204 files \(some).") && said.contains("f-1 is the one with 1204 files \(some); f-4 is the one with 1204 files \(some)."), "\(said)")
    }

    /// Of two computers, the one that has the folder is meant when a call names it by its id.
    @Test func theComputerThatHasTheFolderByItsIdIsTheOneMeant() async throws {
        let c = try await phone("jobs+twins+named", [PretendComputers.first, PretendComputers.second])
        let by = try await ran(c, ComputerTools.files, #"{"folder":"f-4"}"#)
        #expect(by.contains("Beach at sunset.jpg") && !by.contains("several computers"), "\(by)")
        let name = try await ran(c, ComputerTools.files, #"{"folder":"Photos 2026"}"#)
        #expect(name.contains("There are several computers"), "both have that name, so it asks which computer: \(name)")
    }

    /// The mark that a password waits in a field holds only for the page that was typed into, while it has that field.
    @Test func thePasswordWaitsOnlyWhereItWasTyped() throws {
        for c in try of("filledStill") {
            #expect(ComputerWebsites.stillFilled(c["typed"]?.flag == true, before: c["before"]?.text, now: c["now"]?.text ?? "", password: c["password"]?.flag == true) == (c["still"]?.flag == true), name(c))
        }
    }

    @Test func whatTheModelHears() throws {
        let now = try now()
        for c in try of("tells") { #expect(try ComputerWebsites.told(#require(.init(rawValue: c["may"]?.text ?? "")), signedIn: 1_798_538_400, at: "Studio", now: now, zone: utc) == c["says"]?.text, name(c)) }
    }

    /// The times are seconds, brought into the limits of every other time, and a name is one line.
    @Test func whatTheComputerSaysIsReadInItsLimits() throws {
        let read = ContractReading.read(ComputerSignIns.self, #"{"sites":[{"host":"library.example\u202e\n","signedIn":999999999999999,"asksAgain":-5}]}"#)
        #expect(read == ComputerSignIns(sites: [ComputerSignIn(host: "library.example", signedIn: 253_402_300_799, asksAgain: 0)])); #expect(ComputerCan.uses.contains("signIns"))
    }

    @MainActor private final class ScriptedSites: ComputerLine {
        let greeting: ComputerHello, machine: ComputerState, sites: [ComputerSignIn], pages: [String: ComputerWebPage]
        init(greeting: ComputerHello, machine: ComputerState, sites: [ComputerSignIn], pages: [String: ComputerWebPage]) {
            self.greeting = greeting; self.machine = machine; self.sites = sites; self.pages = pages
        }
        @MainActor func hello() async throws -> ComputerHello? { greeting }
        @MainActor func state(_ contract: Int) async throws -> ComputerState? { machine }
        @MainActor func call(_ contract: Int, _ call: ComputerCall, id: ComputerId) async throws -> ComputerCallResult? {
            switch call {
            case .showWebsites: return .websites(.init(sites: sites))
            case .openWebsite(let o):
                let url = o.address ?? "https://\(o.website)/"
                return pages[url].map(ComputerCallResult.webPage) ?? .fault(.init(why: .noPage))
            case .actOnPage(let a):
                if case .secret = a.step, let p = pages["https://club.example/login"] { return .webPage(p) }
                return .done
            default: return .done
            }
        }
    }

    /// Sign-in-again card and model wording exercised against a scripted computer in CI, without live pretend computers.
    @Test func scriptedSignInCardAndWording() async throws {
        let can = ["websites", "actOnWebsites", "signIns"]
        let now = Int64(Date().timeIntervalSince1970), yesterday = now - 86_400, bankSignedIn = now - 2 * 86_400
        let greeting = ComputerHello(contract: .init(oldest: 1, newest: 3), app: "0.4.0", computer: "c-1", name: "Studio", language: "en", standing: .in, can: can)
        let standingURL = try #require(Bundle(for: Here.self).url(forResource: "standing", withExtension: "json", subdirectory: "computer"))
        let standing = try #require(JSON.parse(String(contentsOf: standingURL, encoding: .utf8)))
        let baseState = try #require(standing["state"])
        func laid(_ under: JSON?, _ over: JSON) -> JSON {
            guard case .object(let old)? = under, case .object(let new) = over, over["type"] == nil else { return over }
            return .object(old.filter { o in !new.contains { $0.key == o.key } } + new.map { n in .init(n.key, laid(under?[n.key], n.value)) })
        }
        let stateJSON = laid(baseState, .obj(("can", .array(can.map { .string($0) })), ("computer", .obj(("name", .string("Studio"))))))
        let state = try #require(ContractReading.read(ComputerState.self, stateJSON.encoded))
        let sites = [
            ComputerSignIn(host: "library.example", signedIn: yesterday),
            ComputerSignIn(host: "club.example", signedIn: yesterday),
            ComputerSignIn(host: "fernwood-bank.example", onlyLooking: true, signedIn: bankSignedIn),
        ]
        let passwordField = [ComputerWebThing(number: 1, kind: .password, label: "Password")]
        let pages: [String: ComputerWebPage] = [
            "https://library.example/login": .init(stamp: "s-lib", title: "Library sign in", address: "https://library.example/login", text: "Please sign in.", cut: false, things: passwordField, more: false, loads: false),
            "https://club.example/login": .init(stamp: "s-club", title: "Club sign in", address: "https://club.example/login", text: "Please sign in.", cut: false, things: passwordField, more: false, loads: false),
            "https://fernwood-bank.example/": .init(stamp: "s-bank-home", title: "Fernwood Bank", address: "https://fernwood-bank.example/", text: "Account balance.", cut: false, things: [], more: false, loads: false),
            "https://fernwood-bank.example/login": .init(stamp: "s-bank-login", title: "Bank sign in", address: "https://fernwood-bank.example/login", text: "Please sign in.", cut: false, things: passwordField, more: false, loads: false),
        ]
        let scripted = ScriptedSites(greeting: greeting, machine: state, sites: sites, pages: pages)
        let store = ComputerStore(FileManager.default.temporaryDirectory.appending(path: UUID().uuidString), keys: Drawer().box)
        try store.connected("c-1", store.meets("c-1", key: "key-1", typed: false), greeting, now: Int(now))
        var env = ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" })
        var asked: [String] = [], cards: [SignInNote?] = [], typePassword: String?
        env.computer.shelf = ComputerShelf(store, line: { _, _ in scripted })
        env.computer.ask = { asked.append($0.summary); if let p = typePassword { $0.secret?.text = p; return true }; return false }
        env.computer.signIn = { cards.append($1) }
        func tool(_ name: String, _ args: String, _ at: ToolContext? = nil) async throws -> String {
            do { return try await #require(ComputerTools.named(name)).run(#require(JSON.parse(args).flatMap { Arguments(json: $0) }), at ?? env) }
            catch let f as ToolFault { return "Error: \(f.errorDescription ?? "")" }
        }

        let library = try await tool(ComputerTools.site, #"{"do":"open","address":"https://library.example/login"}"#)
        #expect(library.contains("do=secret") && !library.contains("card under") && cards.compactMap { $0 }.isEmpty)
        #expect(try await tool(ComputerTools.act, #"{"do":"secret","number":1}"#).contains("can also sign in at"))
        #expect(asked.count == 1 && asked[0].contains("Now the page asks for a password."))

        var run = env; run.computer.alone = true
        let alone = try await tool(ComputerTools.site, #"{"do":"open","address":"https://library.example/login"}"#, run)
        #expect(alone.contains("sign in again at") && alone.contains("Do not ask for the password") && !alone.contains("Ask for it with"), Comment(rawValue: alone))

        _ = try await tool(ComputerTools.site, #"{"do":"open","address":"https://fernwood-bank.example/"}"#)
        #expect(cards.compactMap { $0 }.isEmpty)
        let login = try await tool(ComputerTools.site, #"{"do":"open","address":"https://fernwood-bank.example/login"}"#)
        #expect(login.contains("A card under your answer"))
        #expect(cards.last??.website == "fernwood-bank.example" && cards.last??.signedIn == Int(bankSignedIn))
        let before = asked.count
        #expect(try await tool(ComputerTools.act, #"{"do":"secret","number":1}"#).contains("only looks there"))
        #expect(asked.count == before)

        typePassword = "Fern-4711"
        _ = try await tool(ComputerTools.site, #"{"do":"open","address":"https://club.example/login"}"#)
        let after = try await tool(ComputerTools.act, #"{"do":"secret","number":1}"#)
        #expect(asked.count == before + 1)
        #expect(!after.contains("Ask for it"), "asks again right after it was typed")
        #expect(after.contains(ComputerWebsites.filled), "does not say that it is filled in")
    }
}
