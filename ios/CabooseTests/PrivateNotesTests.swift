@testable import Caboose
import Foundation
import SwiftData
import Testing

/// What is private about somebody of Your people stays behind the lock, as people.json says. The Android app reads the same cases.
@MainActor struct PrivateNotesTests {
    private final class Here {}
    private struct Doc: Decodable { let `private`: Part }
    private struct Part: Decodable { let today: String, entries: [Line], notes: [Note], cases: [Case] }
    private struct Line: Decodable { let id: Int, value: String, label: String? }
    private struct Note: Decodable { let id: Int, about: Int, words: String, at: String, changed: String? }
    private struct Case: Decodable { let name: String, person: Int, page: [String], told: [String] }
    private static let pass = "a good passphrase"

    /// A phone with Noor, a chat like any other and one that was begun from the private notes about her.
    private final class Phone {
        let app: AppModel, folder: Folder, noor: Int, open: Chat, secret: Chat
        var work: FolderWork { app.folders.work }
        init(now: (() -> Date)? = nil) throws {
            app = try Phone.new(now: now)
            folder = app.folders.work.startPeople()
            noor = try #require(app.folders.work.savePeople(folder, add: [FolderEntry(kind: .person, value: "Noor Haddad", quote: "", mail: 0, at: .distantPast)])?.added.first)
            open = Phone.chat(app, "Garden plans"); secret = Phone.chat(app, "Chemo in January")
            secret.folder = folder.id; secret.person = noor
            FolderChats.mark(secret.id, folder.id, app.links); app.links.set(chat: secret.id, person: noor); app.mem.sync.skip(secret, true)
            try app.store.context.save()
        }
        /// The lock is on and shut, and an unlock is granted.
        static func new(now: (() -> Date)? = nil) throws -> AppModel {
            let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "private-\(UUID().uuidString)")!, secrets: Secrets(saved: false), lock: AppLock(now: now, evaluate: { _ in true }, canEvaluate: { true }))
            a.settings.lockOn = true
            return a
        }
        static func chat(_ app: AppModel, _ title: String) -> Chat {
            let c = Chat(title: title, system: ""), e = Entry(order: 0, role: .user, text: "\(title), what helps?"), d = Document(name: "\(title) letter", about: "", kind: .markdown), v = DocVersion(number: 1, text: "About \(title)", whole: true, byUser: false)
            for m in [c, e, d, v] as [any PersistentModel] { app.store.context.insert(m) }
            e.chat = c; d.chat = c; v.document = d
            return c
        }
        @discardableResult func note(_ words: String = "Has a chemo in January") -> PrivateNote? { work.keepPrivate(folder, noor, words); return folder.privates.last }
        var words: [String] { folder.privates.map(\.words) }
        var book: People.Book { People.Book(folder.entries, today: Day(.now, .current)) }
    }

    @Test func thePageAndTheChatOfThem() throws {
        let all = try JSONDecoder().decode(Doc.self, from: Data(contentsOf: #require(Bundle(for: Here.self).url(forResource: "people", withExtension: "json")))).private
        func at(_ s: String) -> Date { Moment(Day(s)!, 720).date(.gmt) }
        let book = People.Book(all.entries.map { r in var e = FolderEntry(kind: .person, label: r.label ?? "", value: r.value, quote: "", mail: 0, at: .distantPast); e.id = r.id; return e }, today: Day(all.today)!, zone: .gmt)
        let notes = all.notes.map { PrivateNote(id: $0.id, about: $0.about, words: $0.words, at: at($0.at), changed: $0.changed.map(at)) }
        #expect(all.cases.count == 3)
        for c in all.cases {
            let p = try #require(book.person(c.person))
            #expect(PrivateNotes.about(p, notes).map { "\($0.words) | \(book.wrote($0))" } == c.page, "\(c.name)")
            #expect(PrivateNotes.told(p, notes) == c.told, "\(c.name)")
        }
    }

    @Test func aNoteIsChangedTakenOutAndBroughtBack() throws {
        let p = try Phone(), w = p.work, was = try #require(w.keepPrivate(p.folder, p.noor, "  Has a chemo in January ")), n = try #require(p.folder.privates.first)
        #expect(n.words == "Has a chemo in January")
        let changed = try #require(w.keepPrivate(p.folder, p.noor, "Chemo on 4 January", over: n)); #expect(p.words == ["Chemo on 4 January"])
        w.undoPeople(p.folder, changed); #expect(p.folder.privates == [n])
        let out = try #require(w.dropPrivate(p.folder, n.id)); #expect(p.words.isEmpty); w.undoPeople(p.folder, out); #expect(p.folder.privates == [n])
        w.undoPeople(p.folder, was); #expect(p.words.isEmpty)
        #expect(w.keepPrivate(p.folder, p.noor, " ") == nil); #expect(w.keepPrivate(p.folder, 9_999, "x") == nil)
    }

    @Test func aPersonTakesTheirNotesAlongAndUndoBringsThemBack() throws {
        let p = try Phone(); p.note()
        let was = try #require(p.work.savePeople(p.folder, drop: [p.noor])); #expect(p.words.isEmpty, "nothing stays on the phone")
        p.work.undoPeople(p.folder, was); #expect(p.words == ["Has a chemo in January"])
        p.work.savePeople(p.folder, drop: [p.noor]); p.app.store.freeExchanges()
        #expect(try p.app.store.context.fetch(FetchDescriptor<Chat>()).map(\.title) == ["Garden plans"], "a chat that nothing leads to goes too")
    }

    @Test func aFolderThatGoesTakesTheChatsOfItsNotesAlong() throws {
        let p = try Phone(); p.note(); p.app.store.erase(p.folder); try p.app.store.context.save(); p.app.store.freeExchanges()
        #expect(try p.app.store.context.fetch(FetchDescriptor<Chat>()).map(\.title) == ["Garden plans"])
    }

    @Test func noOtherPartOfTheAppHasThem() async throws {
        let p = try Phone(); p.note(); await p.app.lock.unlock()
        let w = FolderWhole(p.folder), chat = ChatModel(p.app, chat: p.open)
        #expect(p.book.find("chemo").isEmpty && p.app.store.exchanges(p.folder.id).isEmpty && p.app.store.newest(but: p.open) == nil)
        #expect(!FolderAsk.card(w, room: 5_000, person: p.noor).lowercased().contains("chemo") && !FolderAsk.page(w, room: 5_000, search: "Noor chemo").lowercased().contains("chemo"))
        #expect(p.app.privateChats(but: chat.secret, in: chat.about) == [p.secret.id] && p.app.privateChats(but: p.noor, in: p.folder.id).isEmpty)
        #expect(p.app.mem.sync.skips(p.secret))
        #expect(await p.app.about.learn("Noor has a chemo", topic: "people", chat: p.secret.id, message: "x").told == AboutMe.secret)
        #expect(!String(decoding: try JSONEncoder().encode(FolderCopy.of(p.app.store.shelf, [:]).copy), as: UTF8.self).lowercased().contains("chemo"))
    }

    /// It says the same of everybody, so that it tells nobody of whom something is written.
    @Test func anyOtherChatIsToldWhereTheyAreAndNotWhetherThereAreAny() async throws {
        let p = try Phone()
        func seen() async throws -> [String] {
            let c = FolderTail.card(FolderWhole(p.folder), .named, news: "", window: 32_000, tool: true)
            return [c.head + c.body, try await FolderTool.run(#require(Arguments(#"{"action":"read","name":"Your people","search":"Noor"}"#)), .init(lines: [], keeps: true, room: 4_000, call: "1", shown: { [] }, show: { _ in }), p.app.folders)]
        }
        let none = try await seen(); for s in none { #expect(s.contains(PrivateNotes.elsewhere), "\(s)") }
        p.note(); #expect(try await seen() == none); await p.app.lock.unlock(); #expect(try await seen() == none)
        #expect(!FolderTail.card(FolderWhole(p.folder), .chat, news: "", window: 32_000, tool: true, person: p.noor, privates: p.app.privateNotes(p.noor, in: p.folder.id)).head.contains(PrivateNotes.elsewhere))
    }

    @Test func aVoiceStopsWhenTheLockShutsOverItsChat() async throws {
        var on: TimeInterval = 0
        let p = try Phone { .now + on }, lock = p.app.lock, player = p.app.audio.player, page = UUID()
        let health = Folder(name: "Your health", at: .now); health.kindName = Folder.healthKind; health.stateName = p.folder.stateName; p.app.store.context.insert(health); FolderChats.mark(p.open.id, health.id, p.app.links)
        let other = Phone.chat(p.app, "Boats")
        func sound(_ c: Chat) throws -> Entry {
            let e = Entry(order: 1, role: .assistant, kind: .audio, text: ""); p.app.store.context.insert(e); e.chat = c
            var n = AudioNote(title: "Title"); n.file = "read_\(UUID().uuidString.lowercased()).wav"; n.seconds = 60; e.audio = n
            let w = try GrowingWave(#require(AudioDesk.url(n, p.app.store))); try w.add(Sound(pcm: Data(count: 2_880_000), rate: 24_000))
            return e
        }
        func plays(_ e: Entry) { p.app.audio.play(e, p.app.store, speed: 1) }
        for c in [p.secret, p.open] {
            let e = try sound(c)
            on = 0; await lock.unlock(); lock.screenShowed(page); plays(e); lock.screenLeft(page)
            #expect(player.entry == e.id, "it goes on for the five minutes")
            on = AppLock.timeout; lock.look(); try await until { player.entry == nil }
            plays(e); #expect(player.entry == nil)
            on = 0; await lock.unlock(); plays(e); player.pause(); on = AppLock.timeout; lock.look(); try await until { player.entry == nil }
        }
        // The last 50 ms run out by themselves.
        on = 0; await lock.unlock(); on = AppLock.timeout - 0.05; plays(try sound(p.secret)); try await until { player.entry == nil }
        let e = try sound(other); plays(e); #expect(player.entry == e.id, "any other voice goes on"); player.stop()
    }

    /// The word on private notes stands with a question for what was noted, and with no other. Without a decision model the chat model has to tell them apart.
    @Test func onlyAQuestionForNotesHearsWhereTheyAre() async throws {
        let all = try vectors("people"), doc = try #require(all["private"]?["noted"]), p = try Phone()
        #expect(Sensor.notedQuestion.words == doc["question"]?.text)
        for c in doc["asked"]?.items ?? [] {
            let i = c.items ?? []
            #expect(Sensor.wantsNotes(Scored.of(.obj((Sensor.notedQuestion.name, .obj(("noul", .of(i[1].double ?? 0))))))) == i[2].flag, "\(i[0].text ?? "")")
        }
        #expect(Sensor.wantsNotes(.silent) == nil)
        func seen(_ noted: Bool?) async throws -> [String] {
            [FolderTail.card(FolderWhole(p.folder), .person, news: "", window: 32_000, tool: true, noted: noted).head,
             try await FolderTool.run(#require(Arguments(#"{"action":"read","name":"Your people"}"#)), .init(lines: [], keeps: true, room: 4_000, call: "1", shown: { [] }, show: { _ in }, noted: { noted }), p.app.folders)]
        }
        for s in try await seen(true) { #expect(try s.contains(#require(doc["yes"]?.text)), "\(s)") }
        for s in try await seen(nil) { #expect(try s.contains(#require(doc["unknown"]?.text)), "\(s)") }
        for s in try await seen(false) { #expect(!s.contains("rivate notes"), "\(s)") }
        for (text, yes) in [("When is Noor's birthday?", true), ("What is in Your people?", true), ("How is the weather?", false)] { #expect(PrivateNotes.mayAsk(text, p.work.all, about: nil) == yes, "\(text)") }
        #expect(PrivateNotes.mayAsk("What did I write?", p.work.all, about: p.folder.id), "on their page")
    }

    /// Files, the search and the other chats have nothing of a chat begun from them, also while the lock is open.
    @Test func itsPapersAreInNoList() async throws {
        let p = try Phone(), router = Router(p.app); await p.app.lock.unlock()
        #expect(p.secret.documents.map(Filed.document).filter(router.there).isEmpty && p.open.documents.map(Filed.document).filter(router.shows).count == 1)
        #expect(p.app.paper("Chemo in January letter", for: p.open.id) == nil && p.app.paper("Garden plans letter", for: p.open.id) != nil && p.app.paper("Chemo in January letter", for: p.secret.id) != nil)
    }

    @Test func aChatBegunFromThemReadsThemWhileItIsOpen() async throws {
        let p = try Phone(), a = p.app; p.note()
        #expect(a.privateNotes(p.noor, in: p.folder.id).isEmpty && a.locked(p.secret) && !a.locked(p.open))
        #expect(a.lock.healthFolder(for: p.secret.id, store: a.store, links: a.links)?.shown == "Private notes")
        #expect(a.lock.lockedFolder(for: nil, about: p.folder.id, person: p.noor, store: a.store, links: a.links) != nil, "one without a message yet")
        await a.lock.unlock()
        let told = a.privateNotes(p.noor, in: p.folder.id); #expect(told.dropFirst() == ["- Has a chemo in January"] && a.privateNotes(0, in: p.folder.id).isEmpty)
        #expect(FolderAsk.card(FolderWhole(p.folder), room: 1_200, person: p.noor, privates: told).contains("- Has a chemo in January"))
        let again = ChatModel(a, chat: p.secret); #expect(again.secret == p.noor && again.exchange == p.folder.id)
        var e = try #require(p.book.person(p.noor)).entry; e.label = People.away; p.work.savePeople(p.folder, change: [e]); #expect(a.privateNotes(p.noor, in: p.folder.id).isEmpty, "put away")
        a.store.erase(p.folder); a.lock.reset(); #expect(a.locked(p.secret), "the folder is gone, the lock is not")
    }

    @Test func aCardOfAChatKeepsThemWithoutTheirWords() throws {
        let p = try Phone(), told = Entry(order: 1, role: .user, text: "Noor has a chemo"), chat = ChatModel(p.app, chat: p.open), today = Day(.now, .current)
        p.app.store.context.insert(told); told.chat = p.open
        func put(_ s: PeopleNote.State, _ person: Int, _ name: String) -> Entry {
            let e = Entry(order: 2, role: .system, kind: .folder, text: FolderSlip(PeopleCard(folder: p.folder.id, state: s, person: person, name: name, notes: [PersonNote(kind: .next, words: "\(name) has a chemo", label: PeopleNote.secretNote)], secret: true, message: told.id)).text)
            p.app.store.context.insert(e); e.chat = p.open; return e
        }
        let kept = put(.ask, p.noor, "Noor Haddad"); chat.choosePerson(kept, p.noor)
        #expect(p.words == ["Noor Haddad has a chemo"] && !kept.text.contains("chemo"))
        let c = try #require(FolderSlip(kept.text)?.people); #expect(c.title == "Kept as a private note about Noor Haddad" && !(c.tail(today) + c.news(today)).contains("chemo") && !p.folder.entries.contains { $0.about == p.noor })
        chat.undoPerson(kept); #expect(p.words.isEmpty)
        // Somebody new comes to the list for it, and goes with it. What was changed since stays.
        let new = put(.new, 0, "Theresa"); chat.choosePerson(new, 0); #expect(Set(p.folder.entries.map(\.value)) == ["Noor Haddad", "Theresa"])
        chat.undoPerson(new); #expect(p.folder.entries.map(\.value) == ["Noor Haddad"] && p.words.isEmpty)
        let again = put(.ask, p.noor, "Noor Haddad"); chat.choosePerson(again, p.noor); p.work.keepPrivate(p.folder, p.noor, "Chemo is over", over: p.folder.privates[0]); chat.undoPerson(again)
        #expect(p.words == ["Chemo is over"] && FolderSlip(again.text)?.people?.stay == "What you changed since then stays.")
    }

    @Test func onlyALockedBackupHasThem() async throws {
        let p = try Phone(), dir = FileManager.default.temporaryDirectory.appending(path: "private-\(UUID().uuidString)"), file = dir.appending(path: "a.cbk"); p.note()
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true); defer { try? FileManager.default.removeItem(at: dir) }
        func text(_ d: BackupDoc) throws -> String { String(decoding: try JSONEncoder().encode(d), as: UTF8.self) }
        var bare = BackupMake(p.app); let open = bare.doc(keys: false)
        #expect(try open.privateNotes == nil && !text(open).lowercased().contains("chemo") && open.memSkip?.isEmpty == true)
        var whole = BackupMake(p.app); var d = whole.doc(keys: true)
        #expect(d.privateNotes?.notes.map(\.words) == ["Has a chemo in January"] && d.privateNotes?.chats?.count == 1); d.privateNotes = nil
        #expect(try !text(d).lowercased().contains("chemo"), "what an older app reads")
        _ = try await BackupMake.write(p.app, pass: Self.pass, pictures: true, to: file)
        let b = try Phone.new()
        // Twice, so that nothing is there two times.
        for _ in 0..<2 {
            _ = try await BackupRestore.run(b, file, pass: Self.pass)
            let f = try #require(b.store.everyFolder.first { $0.isPeople }), noor = try #require(f.entries.first?.id), all = try b.store.context.fetch(FetchDescriptor<Chat>())
            #expect(f.privates.map(\.words) == ["Has a chemo in January"] && f.privates.map(\.about) == [noor] && Set((f.entries.map(\.id) + f.privates.map(\.id))).count == 2)
            let c = try #require(b.store.exchanges(f.id, person: noor).first); #expect(all.count == 2 && c.title == "Chemo in January"); #expect(c.entries.count { $0.kind == .text } == 1); #expect(c.documents.count == 1); #expect(b.locked(c)); #expect(b.mem.sync.skips(c))
            #expect(b.store.newest()?.title == "Garden plans" && b.store.exchanges(f.id).isEmpty)
        }
        // An open file has no folders either, so those of the phone stay.
        _ = try await BackupMake.write(b, pass: "", pictures: true, to: file); _ = try await BackupRestore.run(b, file, pass: "")
        #expect(b.store.everyFolder.first { $0.isPeople }?.privates.count == 1)
    }
}
