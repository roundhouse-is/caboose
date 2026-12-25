import Foundation
import SwiftData
import Testing
@testable import Caboose

/// What About me decides, from the cases that both phones share.
struct AboutMeTests {
    private let v: JSON, things: [AboutThing]
    private static func id(_ n: Int) -> UUID { UUID(uuidString: "00000000-0000-0000-0000-" + String(format: "%012d", n))! }
    private static func chat(_ s: String?) -> UUID? { s.flatMap { $0.isEmpty ? nil : id(1_000 + (Int($0.dropFirst()) ?? 0)) } }
    init() throws {
        v = try vectors("about-me")
        var all: [AboutThing] = []
        for t in v["things"]?.items ?? [] {
            var m = AboutThing(id: Self.id(Int(t["id"]?.double ?? 0)), text: t["text"]?.text ?? "")
            m.learned = t["source"]?.text != "you"; m.pinned = t["pinned"]?.flag == true; m.never = t["never"]?.flag == true
            m.topic = t["topic"]?.text ?? ""; m.chat = Self.chat(t["chat"]?.text); m.said = t["said"]?.flag == true
            m.saved = !m.learned && m.chat != nil; m.created = Date(timeIntervalSince1970: t["at"]?.double ?? 0)
            all.append(m)
        }
        things = all
    }
    private func each(_ k: String) throws -> [JSON] { let l = try #require(v[k]?.items); #expect(!l.isEmpty); return l }
    private func ids(_ c: JSON, _ k: String = "ids") -> [UUID]? { c[k]?.items?.map { Self.id(Int($0.double ?? 0)) } }
    private func s(_ c: JSON, _ k: String) -> String { c[k]?.text ?? "" }
    private func b(_ c: JSON, _ k: String) -> Bool { c[k]?.flag == true }
    private func all() -> [AboutThing] { AboutMe.waiting(things, start: "", ends: "") }
    private func fit(_ c: JSON) -> [UUID: Double]? { c["fit"]?.fields.map { f in f.reduce(into: [:]) { $0[Self.id(Int($1.key) ?? 0)] = $1.value.double } } }

    @Test func whatTheStartOfAChatHolds() throws { for c in try each("start") { #expect(AboutMe.start(things, room: Int(c["room"]?.double ?? 0), tells: b(c, "tells")).map(\.id) == ids(c), "\(s(c, "say"))") } }
    @Test func whatAMessageMayStillBring() throws { for c in try each("waiting") { #expect(AboutMe.waiting(things, start: s(c, "start"), ends: s(c, "ends")).map(\.id) == ids(c), "\(s(c, "say"))") } }
    @Test func oneQuestionForATopicAndOneForAThingWithout() throws {
        for c in try each("questions") {
            let want = (c["is"]?.items ?? []).compactMap { q in q.text.map { $0.hasPrefix("thing:") ? "thing:\(Self.id(Int($0.dropFirst(6)) ?? 0))" : $0 } }
            #expect(Set(AboutMe.questions(all(), room: Int(c["room"]?.double ?? 0)).map(\.name)) == Set(want), "\(s(c, "say"))")
        }
    }
    @Test func whatGoesWithAMessage() throws {
        for c in try each("along") { #expect(AboutMe.along(all(), s(c, "text"), fit: fit(c), room: Int(c["room"]?.double ?? 0)).map(\.id) == ids(c), "\(s(c, "say"))") }
    }
    @Test func whatTheModelFindsFitting() throws {
        for c in try each("fitting") {
            let said: Scored = c["answers"]?.fields.map { f in .of(.object(f.map { .init($0.key.hasPrefix("thing:") ? "thing:\(Self.id(Int($0.key.dropFirst(6)) ?? 0))" : $0.key, .obj(("noul", $0.value))) })) } ?? .missing
            #expect(AboutMe.fitting(all(), said) == fit(c), "\(s(c, "say"))")
        }
    }
    /// What a model of a server without a decision model was always told must not get lost where there is one.
    @Test func anOldThingThatFitsBestIsNotLostBehindManyNewer() {
        let nuts = AboutThing(id: Self.id(1), text: "Allergic to peanuts", topic: "food", created: Date(timeIntervalSince1970: 1))
        var food = [nuts] + (2...60).map { AboutThing(id: Self.id($0), text: "Dish \($0)", topic: "food", created: Date(timeIntervalSince1970: Double($0))) }
        let names = AboutMe.questions(food, room: 8).map(\.name)
        let said = Scored.of(.object(names.map { .init($0, .obj(("noul", .number($0 == "thing:\(nuts.id)" ? "0.95" : "0.7")))) }))
        #expect(names.contains("thing:\(nuts.id)") && AboutMe.along(food, "What shall I cook?", fit: AboutMe.fitting(food, said), room: 8).first == nuts)
        for i in food.indices { food[i].topic = "" }
        #expect(AboutMe.questions(food, room: 40).count == 60, "each thing without a topic is asked about")
    }
    @Test func whatNoLongerCountsIsNamed() throws {
        for c in try each("gone") {
            let gone = AboutMe.gone(things, start: s(c, "start"), ends: s(c, "ends"))
            #expect(gone == c["gone"]?.items?.compactMap(\.text) && AboutMe.goneLine(gone) == s(c, "line"), "\(s(c, "say"))")
        }
    }
    @Test func turnedOnAgainIsSaidOnce() throws { for c in try each("on") { #expect(AboutMe.onLine(ends: s(c, "ends")) == s(c, "line"), "\(s(c, "say"))") } }
    @Test func turnedOffIsSaidOnceSomethingWasNamed() throws { for c in try each("off") { #expect(AboutMe.offLine(start: s(c, "start"), ends: s(c, "ends")) == s(c, "line"), "\(s(c, "say"))") } }
    @Test func howSureIsTheSame() throws { for c in try each("same") { #expect(AboutMe.same(c["p"]?.double).rawValue == s(c, "is")) } }
    @Test func whatWasTurnedDownDoesNotComeBack() throws {
        for c in try each("verdict") {
            let same = try #require(AboutMe.Same(rawValue: s(c, "same")))
            #expect(AboutMe.verdict(same, asked: b(c, "asked"), forgot: b(c, "forgot"), none: b(c, "none"), near: b(c, "near")).rawValue == s(c, "is"), "\(s(c, "say"))")
        }
    }
    @Test func nearInWordsOrInTheChat() throws { for c in try each("near") { #expect(AboutMe.near(s(c, "fact"), chat: Self.chat(s(c, "chat")), things.filter(\.never)) == b(c, "is"), "\(s(c, "say"))") } }
    @Test func onlyTheirOwnWordsAreCalledSaid() throws { for c in try each("said") { #expect(AboutMe.saidIn(s(c, "fact"), s(c, "message")) == b(c, "is"), "\(s(c, "fact"))") } }
    @Test func whereAThingComesFrom() throws {
        for c in try each("proof") { #expect(AboutMe.proof(AboutThing(learned: s(c, "source") != "you", said: b(c, "said"), saved: !s(c, "chat").isEmpty), day: "3 Jan") == s(c, "is")) }
    }
    @Test func aLeverSaysWhatItDoes() throws {
        for c in try each("does") { #expect(AboutMe.does(try #require(AboutMe.Lever(rawValue: s(c, "lever"))), tells: b(c, "tells"), room: 3, out: b(c, "out")) == s(c, "is")) }
        #expect(AboutMe.does(.always, tells: true, room: 3, out: true) == s(v, "older"))
    }
    @Test func thePartsOfThePage() throws {
        let want = try each("parts"), parts = AboutMe.parts(things)
        #expect(parts.map(\.topic) == want.map { s($0, "topic") } && parts.map { $0.things.map(\.id) } == want.map { ids($0) ?? [] })
    }
    @Test func howMuchIsNotForMe() throws { for c in try each("counts") { #expect(AboutMe.notForMe(things: Int(c["things"]?.double ?? 0), places: Int(c["places"]?.double ?? 0)) == s(c, "is")) } }
    @Test func allOfItAsAFile() { #expect(AboutMe.file(things) { "day \(Int($0.timeIntervalSince1970))" } == s(v, "file")) }
}

/// About me with its store and a chat.
@MainActor struct AboutDeskTests {
    private func fact(_ t: String, topic: String = "") -> StandIn.Reply { .call("memory_save", #"{"text":"\#(t)","topic":"\#(topic)"}"#) }
    private func system(_ r: StandIn.Request?) -> String { JSON.parse(r?.body ?? "")?["messages"]?.items?.first?["content"]?.text ?? "" }
    private func last(_ r: StandIn.Request?) -> String { JSON.parse(r?.body ?? "")?["messages"]?.items?.last { $0["role"]?.text == "user" }?["content"]?.text ?? "" }

    @Test func aFactKeepsItsChatAndUndoLeavesNothing() async throws {
        let s = try StandIn(fact("Likes night trains", topic: "Travel"), .words("Good.")), (a, c) = try saved(s)
        c.submit("I like night trains"); await c.wait()
        let m = try #require(a.memories.all.first), note = try #require(c.entries.first { $0.kind == .memory })
        #expect(m.topic == "travel" && m.chat == c.chat?.id && m.said && m.learned && !m.pinned && note.text == "Likes night trains")
        c.undoMemory(note)
        #expect(a.memories.all.isEmpty && c.chat?.forgot == true)
        s.add(fact("Prefers rail at night")); s.add(.words("Good."))
        c.submit("What about Vienna?"); await c.wait()
        #expect(a.memories.all.isEmpty && !c.entries.contains { $0.kind == .memory }, "the chat keeps nothing more by itself")
    }
    @Test func turnedDownStaysAwayInOtherWordsFromTheSameChat() async throws {
        let a = try saved(try StandIn()).0, one = UUID(), two = UUID()
        var d = AboutDesk(context: a.store.context)
        _ = await d.learn("Likes loud hostels", topic: "travel", chat: one, message: "hostels")
        d.set(try #require(d.all.first).id, .never)
        let r = await d.learn("Sleeps cheaply in dormitories", topic: "", chat: one, message: "a cheap bed")
        #expect(r.text == nil && r.told == AboutMe.refused && d.all.count == 1)
        d.word = { _, _ in .yes }
        #expect(await d.learn("Likes loud hostels", topic: "", chat: two, message: "Remember that I like loud hostels").text != nil)
        #expect(d.all.count == 1 && d.all.first?.never == false && d.all.first?.chat == two)
    }
    @Test func nothingIsKeptOrUsedWhenItIsOff() async throws {
        let s = try StandIn(fact("Likes tea"), .words("Good.")), (a, c) = try saved(s)
        a.about.add("Eats no meat"); a.settings.aboutOff = true
        c.submit("I like tea, no meat"); await c.wait()
        #expect(a.memories.all.map(\.text) == ["Eats no meat"] && !(s.chats.first?.body.contains("Eats no meat") ?? true))
    }
    /// The prompt stays as it was sent, and what changed goes to the end of the newest message.
    @Test func theFrontOfTheChatStaysTheSame() async throws {
        let s = try StandIn(.words("One."), .words("Two."), .words("Three.")), (a, c) = try saved(s)
        a.about.add("Lives in Bern"); a.about.add("Eats no meat")
        c.submit("Hello"); await c.wait()
        let first = system(s.chats.last)
        #expect(first.hasSuffix("Known about the user:\n- Lives in Bern\n- Eats no meat"))
        let bern = try #require(a.memories.all.first { $0.text == "Lives in Bern" })
        a.about.change(bern.id, "Lives in Basel", topic: "home")
        c.submit("And now?"); await c.wait()
        #expect(system(s.chats.last) == first && last(s.chats.last).contains("Also known: Lives in Basel. No longer counts for the user, do not use it: Lives in Bern."))
        c.submit("Once more"); await c.wait()
        #expect(system(s.chats.last) == first && !last(s.chats.last).contains("Lives in Basel") && last(s.chats.last).contains("do not use it: Lives in Bern."), "the model reads the earlier end again")
    }
    /// The sheet promises that an open chat follows with the next message, there and back.
    @Test func whatCountsAgainIsToldAgain() async throws {
        let s = try StandIn(), (a, c) = try saved(s)
        func says(_ t: String) async -> String { s.add(.words("Fine.")); c.submit(t); await c.wait(); return last(s.chats.last) }
        a.about.add("Eats no meat"); a.about.add("Likes tea")
        _ = await says("Hello")
        let meat = try #require(a.memories.all.first { $0.text == "Eats no meat" }).id
        a.about.set(meat, .never)
        #expect(await says("One").contains("do not use it: Eats no meat."))
        a.about.set(meat, .always)
        let back = await says("Two")
        #expect(back.contains("Also known: Eats no meat.") && !back.contains("No longer counts"))
        a.settings.aboutOff = true
        #expect(await says("Three").contains(AboutMe.offLine))
        a.settings.aboutOff = false
        #expect(await says("Four").contains(AboutMe.onLine))
        let rest = await says("Five")
        #expect(!rest.contains(AboutMe.onLine) && !rest.contains("Also known") && !rest.contains("No longer counts"))
    }
    /// A thing that came with a message and not with the start is taken back too.
    @Test func whatCameWithAMessageIsTakenBack() async throws {
        let s = try StandIn(.words("One."), .words("Two."), .words("Three.")), (a, c) = try saved(s)
        c.submit("Hello"); await c.wait()
        a.about.add("Lives in Bern"); a.about.add("Likes tea")
        c.submit("And now?"); await c.wait()
        #expect(last(s.chats.last).contains("Also known: Likes tea; Lives in Bern."))
        a.about.change(try #require(a.memories.all.first { $0.text == "Lives in Bern" }).id, "Lives in Basel", topic: ""); a.about.delete(a.memories.all.filter { $0.text == "Likes tea" }.map(\.id))
        c.submit("Again"); await c.wait()
        #expect(last(s.chats.last).contains("Also known: Lives in Basel. No longer counts for the user, do not use it: Likes tea; Lives in Bern."))
    }
    /// A photo without words cannot be matched, so what fits sometimes goes along as when no model can tell.
    @Test func aPhotoWithoutWordsGetsWhatThereIs() async throws {
        let a = try saved(try StandIn()).0
        var d = AboutDesk(context: a.store.context); d.tells = true
        d.add("Eats no meat")
        #expect(await d.tail("", start: "", ends: "", room: 40).known == ["Eats no meat"])
        d.ask = { _, _, _ in .of(.obj()) }
        #expect(await d.tail("Hello", start: "", ends: "", room: 40).known.isEmpty)
    }
    /// With a decision model a new chat starts with what counts always, and the rest goes with a message that it fits.
    @Test func aThingGoesAlongWhenItFits() async throws {
        let listed = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
        let s = try StandIn(.words("One."), .words("Two."), models: listed)
        s.on("/v1/systemone") { r in .json(200, #"{"answers":{"topic:food":{"noul":\#(r.body.contains("dinner") ? 0.9 : 0.1)}}}"#) }
        let (a, c) = try saved(s)
        await a.refresh()
        a.about.add("Eats no meat"); a.about.add("Speaks German")
        a.about.change(try #require(a.memories.all.first { $0.text == "Eats no meat" }).id, "", topic: "food")
        a.about.set(try #require(a.memories.all.first { $0.text == "Speaks German" }).id, .always)
        c.submit("Hello"); await c.wait()
        #expect(system(s.chats.last).hasSuffix("Known about the user:\n- Speaks German") && !last(s.chats.last).contains("no meat"))
        c.submit("Ideas for dinner?"); await c.wait()
        #expect(last(s.chats.last).contains("Also known: Eats no meat."))
    }
    @Test func deleteAndUndoGiveBackWhatWasThere() throws {
        let a = try saved(try StandIn()).0, d = a.about
        d.add("Eats no meat"); d.set(try #require(d.all.first).id, .always)
        let was = d.all.map(\.thing), old = d.delete(was.map(\.id))
        #expect(d.all.isEmpty)
        d.back(old)
        #expect(d.all.map(\.thing) == was)
    }

    /// What About me knows goes through a backup, and one without it reads as before.
    @Test func aBackupKeepsWhatEachThingKnows() async throws {
        let s = try StandIn(fact("Likes night trains", topic: "travel"), .words("Good.")), (a, c) = try saved(s)
        c.submit("I like night trains"); await c.wait()
        let d = a.about
        d.add("Eats no meat"); d.add("Likes loud hostels")
        d.set(try #require(d.all.first { $0.text == "Eats no meat" }).id, .always); d.set(try #require(d.all.first { $0.text == "Likes loud hostels" }).id, .never)
        c.chat?.forgot = true; a.settings.aboutOff = true
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appending(path: "a.cbk"), (b, _) = try saved(try StandIn())
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: file)
        let doc = try JSONDecoder().decode(BackupDoc.self, from: await BackupFile.open(file, pass: "a good passphrase", to: folder.appending(path: "media")).doc)
        #expect(doc.memories.map(\.pinned) == [false, true, false] && doc.memories.map(\.never) == [false, false, true] && doc.memories.first?.chat == c.chat?.id.uuidString.lowercased() && doc.aboutOff == true)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        func plain(_ l: [Memory]) -> [AboutThing] { l.map { var t = $0.thing; t.id = UUID(uuidString: "00000000-0000-0000-0000-000000000000")!; t.saved = false; t.created = Date(milliseconds: t.created.milliseconds); t.neverAt = t.neverAt.map { Date(milliseconds: $0.milliseconds) }; return t }.sorted { $0.text < $1.text } }
        #expect(plain(b.memories.all) == plain(a.memories.all) && b.store.search("").first?.forgot == true && b.settings.aboutOff)
        let old = try JSONDecoder().decode(BackupDoc.Fact.self, from: Data(#"{"id":1,"text":"Eats no meat","source":"you","pinned":true,"createdAt":5}"#.utf8))
        #expect(old.pinned == true && old.never == nil && old.topic == nil)
    }
    /// A store of the last version with Memory opens as it is: every row stays, and none counts always, as nothing could be pinned here.
    @Test func anOlderStoreKeepsEveryMemory() throws {
        let at = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: at, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: at) }
        do {
            let schema = Schema([Before.Memory.self]), old = try ModelContainer(for: schema, configurations: ModelConfiguration(schema: schema, url: at.appending(path: "caboose.store"), cloudKitDatabase: .none))
            old.mainContext.insert(Before.Memory(text: "Eats no meat", learned: false)); old.mainContext.insert(Before.Memory(text: "Wohnt in der Lange Straße 🚉", learned: true))
            try old.mainContext.save()
        }
        let now = try tempStore(at: at), all = MemoryStore(context: now.context).all
        #expect(Set(all.map(\.text)) == ["Eats no meat", "Wohnt in der Lange Straße 🚉"] && all.allSatisfy { !$0.pinned && !$0.never && $0.topic.isEmpty && $0.chat == nil && !$0.said })
        #expect(all.first { $0.text == "Eats no meat" }?.learned == false && AboutMe.start(all.map(\.thing), room: 40, tells: false).count == 2)
    }
}

/// The row as the last version with Memory wrote it.
private enum Before {
    @Model final class Memory {
        var id = UUID()
        var text = ""
        var learned = false
        var created = Date.now
        var origin: UUID?
        init(text: String, learned: Bool) { self.text = text; self.learned = learned; origin = id }
    }
}
