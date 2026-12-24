import Foundation
import Testing
@testable import Caboose

/// A Keychain that does not answer for a while: iOS says so as long as nobody has unlocked the iPhone since it started. Nothing that is there may
/// be written over, asked without, or shown as gone. The Android app has the same tests.
@MainActor struct KeptSecretsTests {
    private final class Moody {
        var shut = false, texts: [String: String] = [:]
        func look(_ account: String, _ drawer: Keychain.Drawer) -> Keychain.Found { shut ? .notNow : texts["\(drawer.rawValue)/\(account)"].map { .text($0) } ?? .gone }
        /// Each start of the app has remembered nothing.
        var secrets: Secrets { Secrets(keychain: { self.look($0.uuidString, .connection) }, drawer: { self.look($0, $1) }) }
        /// The same with writes that go to `texts`, or fail while it is `broken`.
        var broken = false
        var both: Secrets { Secrets(keychain: { self.look($0.uuidString, .connection) }, drawer: { self.look($0, $1) }, write: write) }
        func write(_ text: String, _ account: String, _ drawer: Keychain.Drawer) throws {
            if broken { throw ToolFault("This iPhone did not keep the key. Try again.") }
            texts["\(drawer.rawValue)/\(account)"] = text
        }
        func put(_ v: some Encodable, _ account: String, _ drawer: Keychain.Drawer) throws { texts["\(drawer.rawValue)/\(account)"] = String(decoding: try JSONEncoder().encode(v), as: UTF8.self) }
    }
    private let phone = Moody(), defaults = UserDefaults(suiteName: UUID().uuidString)!
    private func start() throws -> AppModel { AppModel(store: try tempStore(), defaults: defaults, secrets: phone.secrets) }
    private func said(_ act: () async throws -> Void) async -> String { do { try await act(); return "nothing" } catch { return error.told("no words") } }
    private static let kept = "Nothing is lost, and Caboose tries again by itself."

    @Test func aModelServerKeepsItsKey() async throws {
        let web = try StandIn()
        try start().connect(url: web.url, key: "key-1", list: ModelList.parse(Data(StandIn.models.utf8), url: web.url), chatModel: "auto")
        defer { Keychain.remove(web.url) }
        phone.texts["server-key/\(web.url)"] = "key-1"; phone.shut = true
        let app = try start()
        #expect(app.link == .refused && app.keyTrouble.contains(Self.kept) && app.status(app.settings.main).words.hasPrefix("Its key does not open right now."))
        await app.refresh(app.settings.main)
        #expect(await said { for try await _ in app.client(.chat).chat(ChatRequest(model: "auto", messages: [], session: "s", maxOut: nil)) {} }.contains(Self.kept))
        #expect(await said { _ = try app.savedKey(web.url) }.contains(Self.kept))
        #expect(web.requests.allSatisfy { $0.headers["authorization"] == "Bearer key-1" }, "a request without the key would end as a key that is refused")
        try app.connect(Reached(url: web.url, key: "", list: nil, chat: nil))
        #expect(Keychain.read(web.url) == "key-1", "nobody typed a key, so the kept one stays")
        phone.shut = false; app.reopen(); await app.refresh(app.settings.main)
        #expect(app.link == .ok && app.key == "key-1" && web.requests.last?.headers["authorization"] == "Bearer key-1")
    }
    @Test func aKeyThatThePersonTypesWins() async throws {
        let web = try StandIn()
        defer { Keychain.remove(web.url) }
        try start().connect(url: web.url, key: "key-1", list: nil, chatModel: "auto")
        phone.shut = true
        let app = try start()
        try app.connect(Reached(url: web.url, key: "key-2", list: nil, chat: nil))
        #expect(app.key == "key-2" && Keychain.read(web.url) == "key-2" && app.link(of: app.settings.main) == .ok)
        app.states.forget(web.url)
        #expect(Keychain.read(web.url) == nil)
    }
    @Test func aServiceKeepsItsKeyAndItsSignIn() async throws {
        let home = try ToolServer("lights_set"); home.takes = ["Bearer token-1", "Bearer key-1"]
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let before = Secrets(saved: false), first = Connections(folder: folder, secrets: before)
        let signed = try first.add(name: "Home", url: home.url, key: ""), keyed = try first.add(name: "Garden", url: home.url, key: "")
        for c in [signed, keyed] { try before.put(c.id, Secret(key: "key-1")) }
        defer { for c in [signed, keyed] { Keychain.remove(c.id.uuidString, in: .connection) } }
        try phone.put(Secret(signIn: SignIn(resource: home.url, issuer: "i", authorize: "a", token: "t", access: "token-1", refresh: "r-1")), signed.id.uuidString, .connection)
        try phone.put(Secret(key: "key-1"), keyed.id.uuidString, .connection)
        phone.shut = true
        let k = Connections(folder: folder, secrets: phone.secrets)
        #expect(k.all.count == 2 && k.ended == nil)
        for c in [signed, keyed] {
            #expect(k.signIns.status(c.id).state == .fault && k.signIns.status(c.id).detail.contains(Self.kept))
            #expect(await said { try await k.tools.list(c) }.contains(Self.kept))
            #expect(!k.signIns.needsSignIn(c.id))
            k.signIns.dismiss(c.id)
            #expect(Keychain.read(c.id.uuidString, in: .connection) == nil, "nothing was written over it")
        }
        #expect(home.web.requests.isEmpty)
        phone.shut = false
        for c in [signed, keyed] { #expect(try await k.tools.list(c).count == 1); #expect(k.signIns.status(c.id).state == .ready) }
        phone.shut = true
        let again = Connections(folder: folder, secrets: phone.secrets)
        again.signOut(signed)
        #expect(!again.shut(signed) && again.signIns.needsSignIn(signed.id), "signing out wins")
    }
    @Test func anOddAnswerIsAskedForOnceMore() {
        var said: [(OSStatus, Data?)] = [], asked = 0
        func look(_ answers: (OSStatus, Data?)...) -> Keychain.Found { said = answers; asked = 0; return Keychain.found { asked += 1; return said.removeFirst() } }
        #expect(look((errSecNotAvailable, nil), (errSecSuccess, Data("a".utf8))) == .text("a") && asked == 2)
        #expect(look((errSecNotAvailable, nil), (errSecItemNotFound, nil)) == .gone && asked == 2)
        #expect(look((errSecSuccess, nil), (errSecInteractionNotAllowed, nil)) == .notNow && asked == 2, "twice and no more")
        #expect(look((errSecItemNotFound, nil)) == .gone && asked == 1)
        #expect(look((errSecSuccess, Data("a".utf8))) == .text("a") && asked == 1)
    }
    @Test func aServiceThatNeverHadASecretDoesNotAskTheKeychain() async throws {
        let home = try ToolServer("lights_set"), folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let first = Connections(folder: folder, secrets: phone.secrets)
        phone.shut = true
        let c = try first.add(name: "Home", url: home.url, key: "")
        #expect(try await first.tools.list(c).count == 1 && !first.shut(c))
        let next = Connections(folder: folder, secrets: phone.secrets)
        #expect(next.all.first?.sealed == false && next.signIns.status(c.id).state == .added)
        #expect(try await next.tools.list(next.all[0]).count == 1)
        // The entry of an older version does not say it. It is written down as soon as the Keychain has.
        let file = folder.appending(path: "connections.json")
        try String(decoding: Data(contentsOf: file), as: UTF8.self).replacingOccurrences(of: #","sealed":false"#, with: "").replacingOccurrences(of: #""sealed":false,"#, with: "").write(to: file, atomically: true, encoding: .utf8)
        #expect(Connections(folder: folder, secrets: phone.secrets).all.first?.sealed == nil)
        phone.shut = false
        #expect(Connections(folder: folder, secrets: phone.secrets).all.first?.sealed == false)
        phone.shut = true
        #expect(Connections(folder: folder, secrets: phone.secrets).shut(c) == false)
    }
    @Test func aFirstSignInIsWrittenDownBeforeItIsKept() throws {
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString), secrets = Secrets(saved: false)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let k = Connections(folder: folder, secrets: secrets), c = try k.add(name: "Home", url: "https://home.example.org", key: "")
        #expect(k.all[0].sealed == false)
        try secrets.put(c.id, Secret(signIn: SignIn(resource: c.url, issuer: "i", authorize: "a", token: "t", access: "token-1")))
        #expect(k.all[0].sealed == true)
        phone.shut = true
        #expect(Connections(folder: folder, secrets: phone.secrets).shut(c), "after a restart it waits for the Keychain")
    }
    /// The next start would not ask the Keychain for it, and the person would have to sign in again.
    @Test func aFirstSignInThatCannotBeWrittenDownIsKeptLater() throws {
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString), secrets = phone.both
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let k = Connections(folder: folder, secrets: secrets), c = try k.add(name: "Home", url: "https://home.example.org", key: ""), file = folder.appending(path: "connections.json")
        let signIn = Secret(signIn: SignIn(resource: c.url, issuer: "i", authorize: "a", token: "t", access: "token-1"))
        // A folder in the place of the file: nothing can be written there.
        try FileManager.default.removeItem(at: file)
        try FileManager.default.createDirectory(at: file.appending(path: "x"), withIntermediateDirectories: true)
        secrets.renew(c.id, signIn)
        #expect(k.all[0].sealed == false && secrets[c.id] == signIn && phone.texts.isEmpty, "it counts, and nothing is kept that the list does not name")
        #expect(throws: (any Error).self) { try secrets.put(c.id, signIn) }
        try FileManager.default.removeItem(at: file)
        k.again()
        #expect(k.all[0].sealed == true)
        let next = phone.both
        #expect(Connections(folder: folder, secrets: next).all.count == 1 && next[c.id] == signIn, "after a restart too")
    }
    /// The service has dropped the old token by then, so the new one may not be lost with the write that failed.
    @Test func aRenewedSignInIsWrittenAgainUntilTheKeychainTakesIt() async throws {
        let home = try ToolServer("one"), c = Connection(name: "s", url: home.url), secrets = phone.both, start = Date(timeIntervalSince1970: 1_000_000)
        try secrets.put(c.id, Secret(signIn: SignIn(resource: home.url, issuer: "i", authorize: "a", token: "\(home.web.url)/as/token", client: "client-1", access: "access-1", refresh: "refresh-1", expires: start)))
        let a = SignIns(secrets, [c.id], now: { start })
        phone.broken = true
        home.grants = [ToolServer.grant("access-2", "refresh-2")]
        #expect(try await a.bearer(c.id).token(nil) == "access-2")
        #expect(phone.both[c.id].signIn?.refresh == "refresh-1", "nothing was written")
        phone.broken = false
        #expect(try await a.bearer(c.id).token(nil) == "access-2")
        #expect(phone.both[c.id].signIn?.refresh == "refresh-2", "after a restart too")
        // The drawers of Drive and ChatGPT, and one that was removed or signed in to again meanwhile.
        try secrets.put("one", in: .drive); try secrets.put("one", in: .chatgpt)
        phone.broken = true; secrets.renew("two", in: .drive); secrets.renew("two", in: .chatgpt); secrets.renew(c.id, Secret(key: "late"))
        #expect(secrets[.drive] == "two" && phone.both[.drive] == "one")
        phone.broken = false; try secrets.put("three", in: .drive); secrets.remove(c.id); phone.texts["connection/\(c.id.uuidString)"] = nil
        secrets.again()
        #expect(phone.both[.drive] == "three" && phone.both[.chatgpt] == "two" && phone.both[c.id] == Secret())
    }
    /// One message that the Keychain is shut for costs that message the tools, and it is said.
    @Test func aServiceThatDoesNotOpenIsNamedAndComesBack() async throws {
        let web = try StandIn(), home = try ToolServer("lights_set"), store = try tempStore()
        home.takes = ["Bearer key-1"]
        let c = try Connections(folder: store.home, secrets: Secrets(saved: false)).add(name: "Home", url: home.url, key: "key-1")
        try phone.put(Secret(key: "key-1"), c.id.uuidString, .connection)
        phone.shut = true
        let app = AppModel(store: store, defaults: defaults, secrets: phone.secrets)
        try app.connect(url: web.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: web.url), chatModel: "auto")
        web.add(.words("One.")); web.add(.words("Two.")); web.add(.words("Three."))
        let chat = ChatModel(app)
        chat.submit("Good morning"); await chat.wait()
        #expect(web.chats[0].body.contains("Home cannot be used in this answer: \(KeyShut.why)."))
        #expect(!web.chats[0].body.contains("home__lights_set") && home.web.requests.isEmpty, "nothing was asked without the key")
        phone.shut = false
        chat.submit("And now"); await chat.wait()
        chat.submit("Again"); await chat.wait()
        let tools = web.chats.map { JSON.parse($0.body)?["tools"]?.encoded ?? "" }, last = JSON.parse(web.chats[2].body)?["messages"]?.items?.last?.encoded ?? ""
        #expect(tools[1].contains("home__lights_set") && tools[1] == tools[2] && last.contains("Again") && !last.contains("cannot be used"))
    }
    @Test func aRunHearsOnlyOfTheServicesItMayUse() async throws {
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let first = Connections(folder: folder, secrets: Secrets(saved: false))
        for n in ["Home", "Garden"] { _ = try first.add(name: n, url: "https://\(n).example.org", key: "key-1") }
        phone.shut = true
        let k = Connections(folder: folder, secrets: phone.secrets)
        #expect(try await k.offered("a").isEmpty)
        #expect(k.shutTail("a").contains("Home, Garden cannot be used in this answer: \(KeyShut.whys). If the question needs them"))
        #expect(k.shutTail("a", only: ["garden__water"]).contains("[Garden cannot be used") && k.shutTail("a", only: ["web_search"]).isEmpty && k.shutTail("b").isEmpty)
    }
    @Test func googleDriveIsNotSignedOut() async throws {
        try phone.put(DriveAccount(email: "sam@example.com", client: "1-a", access: "token-1", refresh: "refresh-1", expires: .distantFuture, scope: Drive.scope), "drive", .drive)
        phone.shut = true
        let d = Drive(phone.secrets, client: "")
        #expect(d.offered && d.shut && d.account == nil)
        do { _ = try await d.token(); Issue.record("there was a token") } catch {
            #expect(error.told("").contains(Self.kept) && BackupFault.passes(error), "a backup tries again by itself")
        }
        phone.shut = false
        #expect(try await d.token() == "token-1" && !d.shut && d.account?.email == "sam@example.com")
    }
    @Test func aSharedCalendarStaysInTheList() async throws {
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let link = try ProtonCalendars(folder: folder).add(name: "Family", url: "https://calendar.example.org/share/x")
        defer { Keychain.remove(link.id.uuidString, in: .calendar) }
        phone.shut = true
        let proton = ProtonCalendars(folder: folder, keychain: { self.phone.look($0, .calendar) })
        let desk = CalendarDesk(mail: Mailboxes(folder: folder, secrets: Secrets(saved: false)), proton: proton)
        #expect(desk.hasReadable(off: []))
        #expect(await desk.occurrences(from: .now, to: .now, off: []).missed == ["Family was not read: its saved link does not open on this iPhone now."])
        phone.texts["\(Keychain.Drawer.calendar.rawValue)/\(link.id.uuidString)"] = "https://calendar.example.org/share/x"; phone.shut = false
        #expect(desk.protonEntries.map(\.url) == ["https://calendar.example.org/share/x"])
    }
    @Test func aCalendarOfAMailboxSaysThatThePasswordDoesNotOpen() async throws {
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let first = Mailboxes(folder: folder, secrets: Secrets(saved: false))
        let id = try first.keep(Mailbox("ada@example.org", Provider(name: "Other", imap: "imap.example.org", smtp: "smtp.example.org")), "old")
        first.change(id) { $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://dav.example.org/work/")] }
        func missed() async -> [String] {
            await CalendarDesk(mail: Mailboxes(folder: folder, secrets: phone.secrets), proton: ProtonCalendars(folder: folder, saved: false)).occurrences(from: .now, to: .now, off: []).missed
        }
        phone.shut = true
        #expect(await missed() == ["Work was not read: the saved password of its mail account does not open on this iPhone now."])
        phone.shut = false
        #expect(await missed() == ["Work was not read: its mail account is not connected or needs a sign in."], "one that is gone is one to sign in to")
    }
    @Test func kagiIsNotSignedOut() async throws {
        try phone.put(KagiSession(mcpURL: "m", resource: "r", issuer: "i", tokenEndpoint: "t", accessToken: "token-1", refreshToken: "r-1"), "session", .kagi)
        phone.shut = true
        let kagi = KagiSignIn(keychain: phone.look)
        #expect(kagi.shut && !kagi.lost)
        let bearer = try #require(kagi.bearerIfSignedIn())
        #expect(await said { _ = try await bearer.token(nil) }.contains(Self.kept))
        #expect(await said { _ = try await SearchProvider(.kagi, kagiMcpURL: "http://127.0.0.1:9/mcp", kagiBearer: { bearer }).hits("q") } == KeyShut.why)
        phone.shut = false
        #expect(try await bearer.token(nil) == "token-1" && kagi.isSignedIn && !kagi.shut)
    }
    @Test func aSearchServiceKeepsItsKey() async throws {
        let app = try start()
        app.settings.searchBy = SearchKind.brave.id; app.settings.searchFreeFallback = false
        phone.texts["search-key/brave"] = "key-1"; phone.shut = true
        #expect(app.searchShut(.brave) && !app.searchShut(.builtIn))
        let search = app.searching()
        _ = try await search.text("turntable")
        #expect(search.failure == KeyShut.why && search.lastProblem?.words.contains(KeyShut.why) == true)
        #expect(await said { try app.useSearch(SearchProvider(.brave)) }.contains(Self.kept))
        #expect(await app.selfHelpReport("search")?.why.contains(Self.kept) == true)
        phone.shut = false
        #expect(app.searchLogin(.brave).key == "key-1" && !app.searchShut(.brave))
    }
    @Test func memIsNotAskedWithoutItsKey() async throws {
        let stand = try StandMem()
        phone.texts["mem-key/mem-key"] = #"{"url":"\#(stand.url)","key":"nmem_test"}"#; phone.shut = true
        let app = try start()
        app.settings.mem.url = stand.url; app.settings.mem.on = true
        await app.mem.look()
        #expect(app.mem.status == .unreachable && app.mem.shut && app.mem.shown.line.contains(Self.kept))
        #expect(await app.mem.connect(stand.url, key: "")?.contains(Self.kept) == true)
        #expect(stand.server.requests.isEmpty)
        phone.shut = false
        await app.mem.look()
        #expect(app.mem.status == .connected && app.mem.key(for: stand.url) == "nmem_test")
    }
    @Test func theAccountsOfChatGptAreNotWrittenOver() async throws {
        let had = Secrets(saved: false), first = ChatGptAccounts(had), host = first.host()
        phone.texts["chatgpt/chatgpt"] = had[.chatgpt]; phone.shut = true
        defer { Keychain.remove("chatgpt", in: .chatgpt) }
        let a = ChatGptAccounts(phone.secrets)
        #expect(a.shut && a.host() != host && a.firstTime())
        #expect(await said { _ = try await a.token(ChatGpt.address("p")) }.contains(Self.kept))
        phone.shut = false; a.reopen()
        #expect(a.host() == host && !a.firstTime(), "what was kept is there again, with what came meanwhile")
    }
    @Test func aBackupWaitsForWhatDoesNotOpen() async throws {
        let app = try start(), secrets = phone.secrets
        phone.texts["backup/backup"] = "a good passphrase"; phone.shut = true
        let b = Backups(app, secrets: secrets, drive: Drive(Secrets(saved: false), client: ""))
        #expect(b.keyed && b.shut)
        #expect(await b.forFiles() == nil && b.wrong?.contains(Self.kept) == true && !b.rules.needsKey)
        phone.shut = false
        let made = try #require(await b.forFiles())
        #expect(try await BackupFile.look(made.url).locked)
        let store = try tempStore(), c = try Connections(folder: store.home, secrets: Secrets(saved: false)).add(name: "Home", url: "https://mcp.example.com", key: "key-1")
        try phone.put(Secret(key: "key-1"), c.id.uuidString, .connection)
        phone.shut = true
        let next = AppModel(store: store, defaults: defaults, secrets: phone.secrets)
        let service = KeyShut.words("key of a service"), other = Backups(next, secrets: { let s = Secrets(saved: false); try? s.put("a good passphrase", in: .backup); return s }(), drive: Drive(Secrets(saved: false), client: ""))
        #expect(await other.forFiles() == nil && other.wrong == service, "\(other.wrong ?? "a file")")
        BackupFolder.clear()
    }
    /// Without a word the backups would stop, and nobody would know before the phone is lost.
    @Test func backupsThatTheKeychainStopsForADayAreToldOnce() async throws {
        final class Seen { var now = When.date("2026-12-12T02:14")!, told = 0 }
        let seen = Seen(), app = try start(), folder = URL.temporaryDirectory.appending(path: "place-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        app.away = Away(open: { true }, longer: { _, _, _ in nil })
        phone.texts["backup/backup"] = "a good passphrase"; phone.shut = true
        let b = Backups(app, secrets: phone.secrets, drive: Drive(Secrets(saved: false), client: ""))
        b.phone = BackupPhone(now: { seen.now }, wifi: { true }, unlocked: { true }, refresh: { true }, tell: { seen.told += 1 }, wake: { _ in })
        try b.choose(folder); await b.wait()
        #expect(b.state.failed == seen.now && b.state.fault.contains(Self.kept) && seen.told == 0, "it can pass in an hour")
        seen.now += 23 * BackupPlan.hour; await b.serve()
        #expect(seen.told == 0)
        for _ in 0..<3 { seen.now += BackupPlan.hour; await b.serve() }
        #expect(seen.told == 1 && b.state.failed == When.date("2026-12-12T02:14"))
        phone.shut = false; seen.now += BackupPlan.hour; await b.serve()
        #expect(b.state.failed == nil && !b.state.told && b.state.last != nil)
    }
    @Test func aRenewedTokenOfKagiIsWrittenAgain() async throws {
        try phone.put(KagiSession(mcpURL: "m", resource: "r", issuer: "i", tokenEndpoint: "t", accessToken: "", refreshToken: ""), "session", .kagi)
        phone.broken = true
        let kagi = KagiSignIn(keychain: phone.look, write: phone.write)
        #expect(kagi.lost)
        kagi.dismissLost(); kagi.reopen()
        #expect(phone.texts["kagi-auth/session"]?.contains(#""quiet":false"#) == true)
        phone.broken = false; kagi.reopen()
        #expect(phone.texts["kagi-auth/session"]?.contains(#""quiet":true"#) == true && !KagiSignIn(keychain: phone.look, write: phone.write).lost)
    }
}
