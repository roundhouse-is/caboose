import Foundation
import Testing
@testable import Caboose

/// What a chat reads of a folder about health besides its entries. Both apps read health-facts.json. All data is invented.
@MainActor struct HealthFactsTests {
    private let at = Date(timeIntervalSince1970: 1_770_000_000)

    private func whole(_ c: JSON, _ store: Store) throws -> FolderWhole {
        func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }
        let f = Folder(name: "Your health", at: .distantPast); f.state = .kept; f.kindName = s(c, "kind").isEmpty ? Folder.healthKind : s(c, "kind"); f.said = Folder.none
        store.context.insert(f); store.number(f)
        f.mails = (c["mails"]?.items ?? []).map { o in
            var m = FolderMail(); m.id = o["id"]?.count ?? 0; m.box = 1; m.uid = m.id; m.sender = "post@clinic.example"; m.name = s(o, "name"); m.subject = s(o, "subject"); m.read = true
            m.at = at.addingTimeInterval(Double(m.id)); m.text = s(o, "text"); m.place = .inside
            if o["paper"]?.flag == true { m.paper = .mail }
            return m
        }
        f.entries = try (c["entries"]?.items ?? []).map { o in
            var e = FolderEntry(id: o["id"]?.count ?? 0, kind: try #require(FolderEntry.Kind(rawValue: s(o, "kind"))), label: s(o, "label"), words: s(o, "words"), value: s(o, "value"), quote: s(o, "quote"), mail: o["mail"]?.count ?? 0, at: at)
            if o["sure"]?.flag == false { e.doubt = .awaits }
            if o["gone"]?.flag == true { e.fix = .gone }
            let p = try JSONSerialization.jsonObject(with: Data((s(o, "plan").isEmpty ? "{}" : s(o, "plan")).utf8)) as? [String: Any] ?? [:]
            if e.kind == .medicine {
                var i = MedicineInfo(); i.perDay = (p["per_day"] as? String).flatMap(Double.init); i.asNeeded = p["as_needed"] as? Bool ?? false
                e.plan = HealthOrders.encode(i)
            } else if e.kind == .diagnosis {
                var i = DiagnosisInfo(); i.certainty = p["certainty"] as? String ?? ""
                e.plan = HealthRead.encode(i)
            }
            return e
        }
        return FolderWhole(f)
    }

    @Test func aChatGetsMedicinesAllergiesAndDiagnoses() throws {
        let store = try Store.temporary(), cases = try vectors("health-facts")["cases"]?.items ?? []
        #expect(cases.count == 10)
        for c in cases {
            #expect(HealthFacts.lines(try whole(c, store), room: c["room"]?.count ?? 0).joined(separator: "\n") == (c["lines"]?.items ?? []).compactMap(\.text).joined(separator: "\n"), "\(c["name"]?.text ?? "")")
        }
    }

    @Test func thePageOfTheFolderHasThemBeforeItsEntries() throws {
        let store = try Store.temporary(), w = try whole(try #require(try vectors("health-facts")["cases"]?.items?.first), store)
        for room in [900, 1_500, 6_000] { let p = FolderAsk.page(w, room: room); #expect(p.contains("Simvastatin, 20 mg, 1 a day") && p.count <= room, "\(room): \(p)") }
        let p = FolderAsk.page(w, room: 6_000)
        for x in ["penicillin and hazelnuts", "High blood pressure", "Laktose, Ibuprofen"] { #expect(p.contains(x), "\(p)") }
    }

    @Test func aChatIsToldOnceWhereTheHealthOfTheUserStands() throws {
        let store = try Store.temporary(), doc = try vectors("health-facts"), hint = try #require(doc["hint"]?.text)
        let all = try (doc["cases"]?.items ?? []).map { try whole($0, store) }, w = all[0], name = try #require(HealthFacts.own(all)).folder.shown
        #expect(FolderTail(cards: [], health: name).of([]) == hint)
        #expect(FolderTail(cards: [], health: name).of(["Hello" + hint]).isEmpty, "not twice")
        let t = FolderTail(cards: [FolderTail.card(w, .named, news: "", window: 32_000, tool: true)], health: name).of([])
        #expect(!t.contains(hint) && t.contains("Simvastatin") && t.contains("Ramipril"), "the folder itself is there: \(t)")
        #expect(HealthFacts.own(all.filter { !$0.state.patient.isBlank }) == nil, "the folder of somebody else")
    }

    /// In a middle window there is no room for the folder tool. Then the decision model says when the card has to come, and else the words.
    @Test func withoutTheToolTheCardComesWithAQuestionAboutTheHealthOfTheUser() async throws {
        let store = try Store.temporary(), doc = try vectors("health-facts")
        for c in doc["asked"]?.items ?? [] { let q = c.items?[0].text ?? ""; #expect(HealthFacts.asked(q) == c.items?[1].flag, "\(q)") }
        let w = try whole(try #require(doc["cases"]?.items?.first), store)
        for c in doc["names"]?.items ?? [] { let q = c.items?[0].text ?? ""; #expect(HealthFacts.names(w, q) == c.items?[1].flag, "\(q)") }
        for c in doc["card"]?.items ?? [] {
            let i = c.items ?? []; var l: [(String, Double)] = [(Sensor.healthQuestion.name, i[1].double ?? 0)]
            if let o = i[2].double { l.append((Sensor.healthOther.name, o)) }
            #expect(Sensor.wantsHealth(Scored.of(.object(l.map { .init($0.0, .obj(("noul", .of($0.1)))) })), text: i[0].text ?? "") == i[3].flag, "\(i[0].text ?? "")")
        }
        #expect(Sensor.healthOther.words == doc["other"]?.text && doc["card"]?.items?.count == 13)
        #expect(Sensor.healthQuestion.words == doc["question"]?.text && HealthWords.fromHere == doc["from_here"]?.text)
        let t = FolderTail(cards: [FolderTail.card(w, .named, news: "", window: 61_440, tool: false)]).of([])
        for x in ["Simvastatin, 20 mg, 1 a day", "Metformin, 500 mg, 2 a day", "penicillin and hazelnuts", HealthWords.fromHere] { #expect(t.contains(x), "\(x) in \(t)") }
        #expect(FolderTail.meant("Which tablets do I take?", [w], own: nil, health: w.folder.id).map(\.why) == [.named])
        #expect(FolderTail.meant("Which tablets do I take?", [w], own: nil).map(\.why) == [.shown])
    }

    @Test func healthGuidanceKeepsInteractionAndExtraDoseRules() throws {
        let doc = try vectors("health-facts")
        #expect(HealthWords.fromHere == doc["from_here"]?.text)
        #expect(HealthWords.fromHereSmall == doc["from_here_small"]?.text)
        for p in [HealthWords.fromHere, HealthWords.fromHereSmall] {
            let low = p.lowercased()
            #expect(!low.contains("cannot tell"), "\(p)")
            for need in ["safe or fine", "no known interaction", "pharmacy", "never \"safe\"", "missed", "extra dose", "plain no", "no double dose", "no more than prescribed", "leaflet", "not dangerous"] {
                #expect(low.contains(need), "\(need) in \(p)")
            }
        }
        #expect(HealthWords.fromHereSmall.count <= 800, "fromHereSmall length \(HealthWords.fromHereSmall.count)")
    }

    /// What the start says goes where: a chat sends what it needs, and to a server that is not always the one that reads papers.
    @Test func theStartSaysWhatLeavesThePhone() throws {
        #expect(HealthWords.startServerLine("Example AI") == (try vectors("health-facts"))["start"]?.text)
    }
}
