import Foundation
import Testing
@testable import Caboose

/// The cases of folder-fit.json, which Android reads too, and a look at two folders with one sender.
@MainActor struct FolderFitTests {
    let doc: JSON
    init() throws { doc = try vectors("folder-fit") }
    private func s(_ m: JSON, _ k: String) -> String { m[k]?.text ?? "" }
    private func list(_ m: JSON, _ k: String) -> [JSON] { m[k]?.items ?? [] }
    private func mail(_ o: JSON) -> FolderMail {
        var m = FolderMail(id: 1, box: 1, uid: 1, messageId: "<it@m.example>", refs: s(o, "refs").split(separator: " ").map(String.init), sender: s(o, "from"), name: s(o, "name"), subject: s(o, "subject"), at: Date(timeIntervalSince1970: 1), text: s(o, "text"))
        m.fits = FolderMail.Fits(rawValue: s(o, "fits")); m.number = s(o, "number")
        return m
    }

    @Test func eachMailGoesWhereTheCaseSays() throws {
        for c in list(doc, "place") {
            let m = mail(try #require(c["mail"])), here = FolderKey(senders: [FolderFit.sender(s(c, "sender"))], numbers: [s(doc, "number")], ids: [s(doc, "id")])
            let others = list(c, "others").map { o in
                var seed = m
                seed.id = 9; seed.messageId = "<seed@m.example>"; seed.sender = s(o, "sender"); seed.place = .inside; seed.byPerson = true; seed.number = ""
                var all = [seed]
                if let h = o["has"] {
                    var has = m
                    has.place = FolderMail.Place(rawValue: s(h, "place")) ?? .waits; has.fits = FolderMail.Fits(rawValue: s(h, "fits")); has.why = FolderMail.Why(rawValue: s(h, "why")); has.byPerson = h["byPerson"]?.flag == true; has.number = ""
                    all.append(has)
                }
                return FolderKey.other(all, matter: o["matter"]?.flag != false)
            }
            let got = FolderFit.place(m, here, others)
            #expect(got.place.rawValue == s(c, "place") && got.why?.rawValue ?? "" == s(c, "why"), "\(s(c, "about"))")
        }
    }
    @Test func aPersonIsNoCompany() {
        for c in list(doc, "people") {
            var m = FolderMail(); m.sender = s(c, "address"); m.name = s(c, "name")
            #expect(FolderFit.person(m) == c["person"]?.flag, "\(s(c, "about"))")
        }
    }
    @Test func aRowWithoutWordsSaysSomethingUseful() {
        for c in list(doc, "rows") {
            var m = mail(c)
            m.refs = ["<t0@m.example>"]; m.at = Date(timeIntervalSince1970: 9); m.sender = "ada@gmail.com"; m.name = "Ada Brandt"
            let thread = list(c, "thread").enumerated().map { i, t in var x = m; x.id = 10 + i; x.messageId = "<t\(i)@m.example>"; x.refs = []; x.subject = t.text ?? ""; x.text = "Hello."; x.at = Date(timeIntervalSince1970: Double(i)); return x }
            let papers = list(c, "papers").enumerated().map { i, t in var x = m; x.id = 20 + i; x.messageId = ""; x.refs = []; x.subject = t.text ?? ""; x.text = ""; x.paper = .mail; x.part = m.id; return x }
            #expect(Conversations.title(m, thread + [m] + papers) == s(c, "title"), "\(s(c, "about"))")
            #expect(ManyWords.opening(m, [], papers) == s(c, "opening"), "\(s(c, "about"))")
            if !thread.isEmpty, s(c, "subject").count < 4 { #expect(Conversations.of([m] + thread).map(\.subject) == [s(c, "title")], "\(s(c, "about"))") }
        }
    }

    /// Two matters with Ada, and what the model says about a mail for each of them.
    private final class Two {
        var says: [String: String], asked: [String] = [], doubts: Set<String> = ["Repair"], down = false, number = "", time = Date(timeIntervalSince1970: 1_798_800_000), items: [Mail] = []
        let store: Store
        init(_ says: [String: String]) throws { self.says = says; store = try Store.temporary() }
        var work: FolderWork {
            var b = Mailbox("alex@post.example", Provider(name: "Other", imap: "i", smtp: "s"))
            b.id = 1
            let box = FolderTests.Box(items, own: "alex@post.example")
            var w = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }), model: { FolderModel(room: 5_000) { _, user in
                if self.down { throw ToolFault("down") }
                #expect(user.contains("What the folder has already") && user.contains("seed-"), "it sees what the folder has")
                let name = self.says.keys.first { user.contains("The matter: \($0)") } ?? ""
                self.asked.append(name)
                return "{\"mails\":[{\"mail\":\"1\",\"fits\":\"\(self.says[name] ?? "")\",\"number\":\"\(self.number)\"}]}"
            } }, now: { self.time }, zone: TimeZone(identifier: "Europe/Berlin")!, language: "English")
            w.could = { q, state in q.name == FolderRead.could.name && !self.doubts.contains(state["folder"]?["name"]?.text ?? "") }
            return w
        }
        func row(_ id: String, _ place: FolderMail.Place, _ why: FolderMail.Why? = nil) -> FolderMail {
            var m = FolderMail(); m.box = 1; m.uid = id == "it" ? 5 : 900 + id.count; m.messageId = "<\(id)@m.example>"; m.sender = "ada@gmail.com"; m.name = "Ada Brandt"
            m.subject = id; m.at = time; m.text = "Shall we?"; m.place = place; m.why = why; m.found = time
            return m
        }
        func folder(_ name: String, _ mails: FolderMail...) throws -> Folder {
            let f = Folder(name: name, at: time)
            f.state = .kept; f.checked = time; store.context.insert(f)
            var seed = row("seed-\(name)", .inside); seed.byPerson = true; seed.fits = .yes
            f.mails = ([seed] + mails).map { m in var m = m; m.id = f.numbered(); return m }
            try store.context.save()
            return f
        }
        func it(_ f: Folder) -> FolderMail? { f.mails.first { $0.messageId == "<it@m.example>" } }
        func at(_ f: Folder) -> String { it(f).map { "\($0.place.rawValue) \($0.why?.rawValue ?? "")" } ?? "" }
        func look(_ l: Folder...) async throws { for f in l { time += 400; _ = try await work.look(f.id) } }
        func comes(_ subject: String = "The day", _ text: String = "Saturday?") { items = [Mail(uid: 5, from: "ada@gmail.com", name: "Ada Brandt", to: "alex@post.example", subject: subject, date: time, id: "<it@m.example>", unread: false, parsed: Parsed(text: text, links: []))] }
    }
    @Test func aMailOfBothIsAskedAboutOnceWhereItFitsBetter() async throws {
        let t = try Two(["Repair": "unsure", "Trip": "yes"]), repair = try t.folder("Repair"), trip = try t.folder("Trip")
        t.comes()
        try await t.look(repair, trip, repair)
        #expect(t.at(repair) == "out two" && t.at(trip) == "waits two" && t.asked == ["Repair", "Trip"])
        t.work.decide(trip, try #require(t.it(trip)).id, belongs: false); try await t.look(repair)
        #expect(t.at(repair) == "waits unsure", "a no there brings the question here, and nothing is lost")
    }
    @Test func aBillOfBothIsAskedAboutOnceToo() async throws {
        let t = try Two(["Repair": "unsure", "Trip": "yes"]), repair = try t.folder("Repair"), trip = try t.folder("Trip")
        t.number = "AB-991827"; t.comes("The bill", "My part of it is AB-991827.")
        try await t.look(repair, trip, repair)
        #expect(t.at(repair) == "out two" && t.at(trip) == "waits number")
        t.work.decide(trip, try #require(t.it(trip)).id, belongs: false); try await t.look(repair)
        #expect(t.at(repair) == "waits number")
    }
    @Test func aNoNeedsASecondOpinionWhenAnotherFolderHasTheSender() async throws {
        let t = try Two(["Repair": "no", "Trip": "no"]), repair = try t.folder("Repair"), trip = try t.folder("Trip")
        t.comes(); try await t.look(repair, trip)
        #expect(t.it(repair)?.place != .waits, "both say no")
        #expect(t.at(trip) == "waits unsure", "the second says it could be")
        let one = try Two(["Trip": "no"]), only = try one.folder("Trip")
        one.comes(); try await one.look(only)
        #expect(!only.mails.contains { $0.place == .waits }, "one folder with the sender: as before")
    }
    @Test(arguments: [("Trip", FolderMail.Place.waits), ("Repair", .out)]) func aNumberInTheMailOfAPersonNeedsASecondOpinionToo(_ name: String, _ place: FolderMail.Place) async throws {
        let t = try Two([name: "no"]), f = try t.folder(name)
        t.number = "AB-991827"; t.comes("The bill", "My part of it is AB-991827."); try await t.look(f)
        #expect(t.it(f)?.place == place, "one folder with the sender")
    }
    @Test func aMailWithNoWordsIsNotJudged() async throws {
        let t = try Two(["Trip": "no"]), trip = try t.folder("Trip")
        t.comes("Re:", ""); try await t.look(trip)
        #expect(t.at(trip) == "waits unsure" && t.asked.isEmpty)
        let two = try Two(["Repair": "no", "Trip": "no"]), repair = try two.folder("Repair")
        _ = try two.folder("Trip"); two.comes("Scan 4", ""); try await two.look(repair)
        #expect(two.at(repair) == "waits two", "a paper alone")
    }
    @Test func aClosedFolderLeavesTheQuestionToTheOther() async throws {
        let t = try Two(["Repair": "yes", "Trip": "yes"]), repair = try t.folder("Repair"), trip = try t.folder("Trip")
        t.comes()
        try await t.look(repair, trip); #expect(t.at(repair) == "waits two" && t.at(trip) == "out two")
        repair.state = .closed; try await t.look(trip); #expect(t.at(trip) == "in ")
    }
    @Test func whatWaitsSinceAnEarlierVersionIsPlacedWithoutAWord() async throws {
        let t = try Two(["Repair": "no", "Trip": "yes"])
        var kept = t.row("kept", .out); kept.byPerson = true
        let repair = try t.folder("Repair", t.row("it", .waits, .two), kept), trip = try t.folder("Trip", t.row("it", .waits, .two))
        t.down = true; try await t.look(repair); #expect(t.at(repair) == "waits two", "it waits on while the server does not answer"); t.down = false
        try await t.look(repair, trip)
        #expect(t.at(repair) == "out " && t.at(trip) == "in " && t.it(trip)?.found == FolderMail.old)
        #expect(repair.mails.contains { $0.messageId == "<kept@m.example>" && $0.byPerson && $0.place == .out }, "what the person decided stays")
        let n = t.asked.count
        try await t.look(repair, trip); #expect(t.asked.count == n, "asked once")
    }

    @Test func aSenderIsSearchedForAsTheAddressIsWrittenAndComparedWithoutTheDotsOfGmail() throws {
        let rows = try #require(doc["searched"]?.items)
        #expect(rows.count == 6)
        for c in rows {
            func words(_ k: String) -> [String] { c[k]?.items?.compactMap(\.text) ?? [] }
            let l = words("senders").map { FolderMail(box: 1, uid: 1, sender: $0, name: "Lena Muster", subject: "Hello", at: .distantPast, text: "Hello.", fits: .yes, place: .inside) }, k = FolderKey(l)
            #expect(k.senders == Set(words("keys")) && k.written == Set(words("written")), "\(s(c, "about"))")
            #expect(FolderFit.start(l).map { !$0.written.isEmpty && k.written.isSuperset(of: $0.written) } == true, "\(s(c, "about"))")
        }
    }

    @Test func aForwardedBillFromAKnownFamilyMemberIsNotDroppedAsStray() {
        var fwd = FolderMail(id: 1, box: 1, uid: 1, messageId: "<fwd@m.example>", refs: [], sender: "pat@gmail.com", name: "Pat Partner", subject: "Bill RE-9021", at: Date(timeIntervalSince1970: 1), text: "Here is the bill.\n\n---------- Forwarded message ---------\nFrom: New Vendor <billing@new-vendor.example>\nSubject: Bill RE-9021\n\nPlease pay RE-9021.")
        fwd.fits = .no; fwd.number = "RE-9021"
        let here = FolderKey(senders: ["pat@gmail.com"])
        #expect(!FolderFit.stray(fwd, here))
        #expect(FolderFit.senders(fwd) == ["pat@gmail.com", "new-vendor.example"])
        var inside = fwd; inside.place = .inside
        let kept = FolderKey([inside])
        #expect(kept.senders.contains("pat@gmail.com") && kept.senders.contains("new-vendor.example"))
        #expect(kept.written.contains("pat@gmail.com") && kept.written.contains("new-vendor.example"))
    }

    @Test func aSingleFolderCompanySenderNoNeedsASecondLook() async throws {
        final class Counter { var value = 0 }
        let cases: [(Bool?, FolderMail.Place, FolderMail.Why?)] = [(false, .out, nil), (true, .waits, .unsure), (nil, .waits, .unsure)]
        for (second, wantPlace, wantWhy) in cases {
            var time = Date(timeIntervalSince1970: 1_798_800_000)
            let couldCalls = Counter()
            let store = try Store.temporary()
            var b = Mailbox("alex@post.example", Provider(name: "Other", imap: "i", smtp: "s"))
            b.id = 1
            let f = Folder(name: "Matter", at: time)
            f.state = .kept; f.checked = time; store.context.insert(f)
            var seed = FolderMail()
            seed.id = f.numbered(); seed.box = 1; seed.uid = 1; seed.messageId = "<seed@m.example>"
            seed.sender = "counsel@hartmann-law.example"; seed.name = "Hartmann Law"; seed.subject = "Contract"
            seed.at = time; seed.text = "Terms."; seed.place = .inside; seed.byPerson = true; seed.fits = .yes; seed.found = time
            f.mails = [seed]
            try store.context.save()
            time += 400
            let party = Mail(uid: 5, from: "counsel@hartmann-law.example", name: "Hartmann Law", to: "alex@post.example", subject: "Garden party", date: time, id: "<party@m.example>", unread: false, parsed: Parsed(text: "Come by on Saturday.", links: []))
            let box = FolderTests.Box([party], own: "alex@post.example")
            var w = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }), model: { FolderModel(room: 5_000) { _, _ in "{\"mails\":[{\"mail\":\"1\",\"fits\":\"no\",\"number\":\"\"}]}" } }, now: { time }, zone: TimeZone(identifier: "Europe/Berlin")!, language: "English")
            w.could = { q, _ in couldCalls.value += 1; #expect(q.name == FolderRead.could.name); return second }
            _ = try await w.look(f.id)
            let got = try #require(f.mails.first { $0.messageId == "<party@m.example>" })
            #expect(couldCalls.value == 1 && got.place == wantPlace && got.why == wantWhy)
        }
    }

    @Test func aNumberedOrThreadedCompanyMailThroughSortAndPlaceWaits() async throws {
        final class Counter { var value = 0 }
        let cases: [(Bool?, FolderMail.Fits)] = [(false, .no), (true, .unsure), (nil, .unsure)]
        for (second, wantFits) in cases {
            let time = Date(timeIntervalSince1970: 1_798_800_000)
            let couldCalls = Counter()
            let store = try Store.temporary()
            var b = Mailbox("alex@post.example", Provider(name: "Other", imap: "i", smtp: "s"))
            b.id = 1
            let other = Folder(name: "Other", at: time)
            other.state = .kept; other.checked = time; store.context.insert(other)
            var old = FolderMail()
            old.id = other.numbered(); old.box = 1; old.uid = 9; old.messageId = "<other@m.example>"
            old.sender = "counsel@hartmann-law.example"; old.name = "Hartmann Law"; old.subject = "Old matter"
            old.at = time; old.text = "Old."; old.place = .inside; old.byPerson = true; old.fits = .yes; old.found = time
            other.mails = [old]
            try store.context.save()
            let seed = Mail(uid: 1, from: "counsel@hartmann-law.example", name: "Hartmann Law", to: "alex@post.example", subject: "Contract", date: time + 1, id: "<seed@m.example>", unread: false, parsed: Parsed(text: "Terms for KL-4471902.", links: []))
            let num = Mail(uid: 2, from: "counsel@hartmann-law.example", name: "Hartmann Law", to: "alex@post.example", subject: "Garden party", date: time + 2, id: "<num@m.example>", unread: false, parsed: Parsed(text: "About the contract. Ref KL-4471902.", links: []))
            var thrParsed = Parsed(text: "About the contract, bring a cake.", links: [])
            thrParsed.headers["references"] = "<seed@m.example>"
            let thr = Mail(uid: 3, from: "counsel@hartmann-law.example", name: "Hartmann Law", to: "alex@post.example", subject: "Garden party", date: time + 3, id: "<thr@m.example>", unread: false, parsed: thrParsed)
            let box = FolderTests.Box([seed, num, thr], own: "alex@post.example")
            var w = FolderWork(store: store, mail: MailDesk(boxes: { [b] }, works: { _ in true }, found: FoundAddresses(), open: { _ in box }), model: { FolderModel(room: 10_000) { _, _ in "{\"mails\":[{\"mail\":\"1\",\"fits\":\"no\",\"number\":\"\"},{\"mail\":\"2\",\"fits\":\"no\",\"number\":\"\"},{\"mail\":\"3\",\"fits\":\"yes\",\"number\":\"KL-4471902\"}]}" } }, now: { time }, zone: TimeZone(identifier: "Europe/Berlin")!, language: "English")
            w.could = { q, _ in couldCalls.value += 1; #expect(q.name == FolderRead.could.name); return second }
            let found = try #require(try await w.find("Contract", ["contract"]))
            #expect(found.id != other.id && couldCalls.value == 2)
            for mid in ["<num@m.example>", "<thr@m.example>"] {
                let got = try #require(found.mails.first { $0.messageId == mid })
                #expect(got.fits == wantFits && got.place == .waits && got.why == .unsure)
            }
        }
    }

    @Test func aForwardedBillFromAKnownFamilyMemberIsSortedAndWaits() async throws {
        let t = try Two(["Matter": "unsure"])
        t.number = "RE-9021"
        let matter = try t.folder("Matter")
        matter.mails[0].sender = "pat@gmail.com"
        matter.mails[0].name = "Pat Partner"
        try t.store.context.save()
        t.items = [Mail(uid: 5, from: "pat@gmail.com", name: "Pat Partner", to: "alex@post.example", subject: "Fwd: Bill RE-9021", date: t.time, id: "<fwd@m.example>", unread: false, parsed: Parsed(text: "Here is the bill.\n\n---------- Forwarded message ---------\nFrom: New Vendor <billing@new-vendor.example>\nSubject: Bill RE-9021\n\nPlease pay RE-9021.", links: []))]
        try await t.look(matter)
        #expect(t.asked == ["Matter"])
        let got = try #require(matter.mails.first { $0.messageId == "<fwd@m.example>" })
        #expect(got.sender == "pat@gmail.com" && got.subject == "Bill RE-9021" && got.place == .waits && got.why == .number)
    }
}
