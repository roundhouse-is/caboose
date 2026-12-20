import Foundation
import Testing
@testable import Caboose

/// Terms as the cases in terms.json say. The same as `TermsTest` of the Android app.
@MainActor struct TermsTests {
    private let all = try! vectors("terms")
    private let zone = TimeZone(identifier: "UTC")!

    private func s(_ o: JSON, _ k: String) -> String { o[k]?.text ?? "" }
    private func strings(_ o: JSON, _ k: String) -> [String] { o[k]?.items?.compactMap(\.text) ?? [] }
    private func detail(_ o: JSON) -> [String: String] {
        var out: [String: String] = [:]
        for f in o["detail"]?.fields ?? [] { if let t = f.value.word { out[f.key] = t } }
        return out
    }
    private func date(_ o: JSON, _ k: String) -> Date {
        let v = s(o, k)
        if v.contains("T") { return When.date(v) ?? Date(timeIntervalSince1970: 0) }
        return Date(timeIntervalSince1970: Double(o[k]?.double ?? 0) / 1000)
    }
    private func long(_ o: JSON, _ k: String, _ fallback: Int = 0) -> Int { o[k]?.count ?? fallback }

    private func mail(_ o: JSON, text: String? = nil) -> FolderMail {
        let added = o["added"]?.flag ?? false
        var m = FolderMail(id: long(o, "id", 1), box: 1, uid: long(o, "id", 1), sender: s(o, "sender"), name: s(o, "senderName"), subject: s(o, "subject"), at: date(o, "at"), text: text ?? s(o, "text"))
        if !s(o, "paper").isEmpty { m.paper = FolderPaper(rawValue: s(o, "paper")); m.part = added ? nil : 1; m.filed = date(o, "at"); m.read = true; m.readAt = date(o, "at") }
        m.place = .inside
        if !s(o, "termsWhy").isEmpty { m.termsWhy = s(o, "termsWhy") }
        return m
    }

    private func fact(_ o: JSON) -> TermFact {
        TermFact(agreementKind: s(o, "kind").isEmpty ? s(o, "agreement_kind") : s(o, "kind"), agreementId: s(o, "agreement_id"), parties: s(o, "parties"),
                 topic: s(o, "topic"), effect: s(o, "effect").isEmpty ? "base" : s(o, "effect"), scope: s(o, "scope").isEmpty ? "agreement" : s(o, "scope"),
                 leg: s(o, "leg"), item: s(o, "item"), label: s(o, "label"), summary: s(o, "summary"), detail: detail(o), quote: s(o, "quote"), termsLink: s(o, "terms_link"))
    }

    private func entry(_ o: JSON) -> FolderEntry {
        let f = fact(o)
        var e = FolderEntry(id: long(o, "id"), kind: .term, label: f.label, words: f.label, value: f.summary, quote: f.quote, mail: long(o, "sourceId"), at: Date(timeIntervalSince1970: Double(o["at"]?.double ?? 0) / 1000))
        e.doubt = o["doubt"]?.text.flatMap(FolderEntry.Doubt.init(rawValue:))
        e.fix = o["fix"]?.text.flatMap(FolderEntry.Fix.init(rawValue:))
        e.plan = f.text
        return e
    }

    private func lineKey(_ f: TermFact) -> String {
        f.scope == "leg" && !f.leg.isEmpty ? "\(f.topic)@\(f.leg)=\(f.summary)" : "\(f.topic)=\(f.summary)"
    }

    private func check(_ cases: [JSON]) throws {
        for c in cases {
            let id = s(c, "id"), text = s(c, "text"), raw = c["answer"]?.encoded ?? ""
            let got = TermsRead.parsed(raw, text: text, folderId: 1, sourceId: 1, at: Date(timeIntervalSince1970: 1_700_000_000), zone: zone) ?? []
            let want = c["expect"]?.items ?? []
            #expect(got.count == want.count, "\(id): count")
            for (i, w) in want.enumerated() where i < got.count {
                let f = try #require(TermFact.of(got[i]))
                #expect(f.topic == s(w, "topic"), "\(id) [\(i)] topic")
                #expect(f.label == s(w, "label"), "\(id) [\(i)] label")
                #expect(f.summary == s(w, "summary"), "\(id) [\(i)] summary")
                #expect(f.quote == s(w, "quote"), "\(id) [\(i)] quote")
                #expect((got[i].doubt?.rawValue ?? "") == s(w, "doubt"), "\(id) [\(i)] doubt")
                #expect(f.termsLink == s(w, "terms_link"), "\(id) [\(i)] terms_link")
            }
        }
    }

    @Test func sourcesNeverShowAnEmailAddress() throws {
        for c in try #require(all["sources"]?.items) {
            let id = s(c, "id"), kind = s(c, "kind")
            let got: String, full: String
            switch kind {
            case "web":
                let read = try #require(Day(s(c, "read")))
                got = SourceLabel.web(s(c, "url"), read: read, zone: zone); full = SourceLabel.web(s(c, "url"), read: read, zone: zone, year: true)
            case "edit":
                got = SourceLabel.edit(date(c, "at"), zone: zone); full = SourceLabel.edit(date(c, "at"), zone: zone, year: true)
            default:
                let m = mail(c)
                got = SourceLabel.of(m, zone: zone); full = SourceLabel.full(m, zone: zone)
            }
            #expect(got == s(c, "expect"), "\(id)")
            #expect(full == s(c, "expectFull"), "\(id)")
            #expect(!got.contains("@") && !full.contains("@"), "\(id) has an email address")
        }
    }

    @Test func everyCheckedEntryNeedsItsVerbatimQuoteAndKeepsCompareOnMismatch() throws {
        try check(try #require(all["check"]?.items))
    }

    @Test func laterPapersLinkByNumberLegAndOnlyWhenDecided() throws {
        for c in try #require(all["link"]?.items) {
            let id = s(c, "id")
            let terms = (c["entries"]?.items ?? []).map(entry)
            let legs: [FolderEntry] = (c["legs"]?.items ?? []).map { o in
                var l = Leg(type: s(o, "type"), number: s(o, "number"), booking: s(o, "booking"))
                l.type = s(o, "type")
                var e = FolderEntry(id: long(o, "id"), kind: .plan, quote: "", mail: 0, at: Date(timeIntervalSince1970: Double(o["at"]?.double ?? 0) / 1000))
                e.value = s(o, "start"); e.plan = l.text
                return e
            }
            let mails = (c["mails"]?.items ?? []).map { mail($0) }
            let decision: Bool? = c["decision"]?.flag
            let res = AgreementTerms.of(terms + legs, mails: mails, zone: zone) { _, _ in decision }
            let want = try #require(c["expect"])
            var groups: [String: [String]] = [:]
            for f in want["groups"]?.fields ?? [] { groups[f.key] = (f.value.items ?? []).compactMap(\.text).sorted() }
            let got = Dictionary(uniqueKeysWithValues: res.agreements.map { a in (a.id, a.effective.map { lineKey($0.fact) }.sorted()) })
            #expect(got == groups, "\(id) groups")
            #expect(res.unlinked.map { lineKey($0.fact) }.sorted() == strings(want, "unlinked").sorted(), "\(id) unlinked")
        }
    }

    private func merge(_ c: JSON, id: String) throws {
        let entries = (c["entries"]?.items ?? []).map(entry)
        let res = AgreementTerms.of(entries, mails: [], zone: zone)
        let e = try #require(c["expect"])
        let effective = res.agreements.flatMap(\.effective)
        #expect(effective.map { lineKey($0.fact) }.sorted() == strings(e, "effective").sorted(), "\(id) effective")
        #expect(effective.flatMap { l in l.before.map { "\(l.fact.topic):\($0.fact.summary)->\(l.fact.summary)" } }.sorted() == strings(e, "before").sorted(), "\(id) before")
        let conflicts = res.agreements.flatMap(\.conflicts).map { x in "\(x.first.fact.topic):" + [x.first.fact.summary, x.second.fact.summary].sorted().joined(separator: "|") }.sorted()
        #expect(conflicts == strings(e, "conflicts").sorted(), "\(id) conflicts")
        #expect(res.agreements.flatMap(\.asks).map { lineKey($0.fact) }.sorted() == strings(e, "asks").sorted(), "\(id) asks")
        #expect(res.agreements.flatMap(\.removed).map { lineKey($0.fact) }.sorted() == strings(e, "removed").sorted(), "\(id) removed")
        #expect(res.agreements.contains(where: \.cancelled) == (e["cancelled"]?.flag ?? false), "\(id) cancelled")
        #expect(res.unlinked.map { lineKey($0.fact) }.sorted() == strings(e, "unlinked").sorted(), "\(id) unlinked")
    }

    @Test func mergeIsDeterministicAndKeepsPersonEditsAddonsHistoryAndCompare() throws {
        for c in try #require(all["merge"]?.items) { try merge(c, id: s(c, "id")) }
    }

    @Test func theTwoLanguageBoardingPassKeepsTheFareAndTheTwentyThreeKiloBag() throws {
        let c = try #require(all["swedish_en"])
        try check([c])
        let got = TermsRead.parsed(c["answer"]?.encoded ?? "", text: s(c, "text"), folderId: 1, sourceId: 1, at: Date(timeIntervalSince1970: 1_700_000_000), zone: zone) ?? []
        let facts = got.compactMap(TermFact.of)
        #expect(facts.contains { $0.topic == "plan_tier" && $0.summary == "Economy Light" })
        #expect(facts.contains { $0.topic == "allowance.bag_checked" && $0.summary == "1 bag, 23 kg" })
        #expect(facts.contains { $0.quote.contains("Incheckat bagage / Checked baggage: 1 x 23 kg") })
        var pass = FolderMail(id: 1, box: 1, uid: 0, sender: "confirmations@airline.example", name: "Beispiel Air", subject: "Boarding pass.pdf", at: Date(timeIntervalSince1970: 1_700_000_000), text: s(c, "text"))
        pass.paper = .mail; pass.part = 1; pass.place = .inside; pass.read = true; pass.readAt = Date(timeIntervalSince1970: 1_700_000_000); pass.filed = pass.readAt
        let folder = Folder(name: "Nordhavn trip", at: Date(timeIntervalSince1970: 1))
        folder.state = .kept; folder.checked = Date(timeIntervalSince1970: 1)
        folder.mails = [pass]; folder.entries = got
        let w = FolderWhole(folder, zone: zone)
        let card = FolderAsk.card(w, room: 1200)
        #expect(card.contains("Checked bag: 1 bag, 23 kg"), Comment(rawValue: card))
        #expect(card.contains("Fare: Economy Light"), Comment(rawValue: card))
    }

    @Test func germanPapersIncludingTheGymPriceChange() throws {
        for c in try #require(all["german"]?.items) {
            try check([c])
            if let m = c["merge"], m.fields != nil { try merge(m, id: s(c, "id") + "/merge") }
        }
    }

    @Test func englishEventTicket() throws { try check(try #require(all["english"]?.items)) }

    @Test func chatCardsCarryTermsCleanSourcesAndFailedReads() throws {
        for c in try #require(all["chat"]?.items) {
            let id = s(c, "id")
            let mails = (c["mails"]?.items ?? []).map { mail($0) }
            let entries = (c["entries"]?.items ?? []).map(entry)
            let folder = Folder(name: "Nordhavn trip", at: Date(timeIntervalSince1970: 1))
            folder.state = .kept; folder.checked = Date(timeIntervalSince1970: 1)
            folder.mails = mails; folder.entries = entries
            let card = FolderAsk.card(FolderWhole(folder, zone: zone), room: c["room"]?.count ?? 1200)
            for x in strings(c, "contains") { #expect(card.contains(x), "\(id) missing: \(x)\n\(card)") }
            for x in strings(c, "absent") { #expect(!card.contains(x), "\(id) has: \(x)\n\(card)") }
        }
    }

    @Test func theFlightCardCountsDaysInCodeAndKeepsTheAdaptiveRowOrder() throws {
        for c in try #require(all["view"]?.items) {
            let id = s(c, "id"), today = try #require(Day(s(c, "today"))), kind = s(c, "kind")
            let entries = (c["entries"]?.items ?? []).map(entry)
            let mails = (c["mails"]?.items ?? []).map { mail($0) }
            let res = AgreementTerms.of(entries, mails: mails, zone: zone)
            let card = TermsView.card(try #require(res.agreements.first), kind: kind, today: today)
            let e = try #require(c["expect"])
            #expect(card.deadline?.main == s(e, "main"), "\(id) main")
            #expect(card.deadline?.days == s(e, "deadline"), "\(id) deadline")
            #expect(card.deadline?.level == s(e, "level"), "\(id) level")
            #expect(card.rows.map(\.label) == strings(e, "keys"), "\(id) keys")
            #expect(card.count == long(e, "count"), "\(id) count")
        }
    }
}
