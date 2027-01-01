import Foundation
import Testing
@testable import Caboose

/// Keep on a medicine read from a health paper: it is confirmed once, and a twin of a kept medicine fills that one in and goes.
@MainActor struct HealthKeepTests {
    private func work(_ store: Store) -> FolderWork {
        FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 4_000) { _, _ in "" } },
                   now: { Date(milliseconds: 100_000) }, zone: .init(identifier: "UTC")!, language: "English")
    }
    private func medicine(_ id: Int, _ name: String, waits: Bool, words: String = "", perDay: Double? = nil, pack: Int? = nil, began: String = "", course: String = "", durationDays: Int? = nil, endDate: String = "", durationQuote: String = "") -> FolderEntry {
        var info = MedicineInfo(); info.perDay = perDay; info.pack = pack; info.began = began; info.course = course; info.durationDays = durationDays; info.endDate = endDate; info.durationQuote = durationQuote
        var e = FolderEntry(kind: .medicine, words: words, value: name, quote: "Bisoprolol 2.5 mg", mail: -1, at: Date(milliseconds: 50_000))
        e.id = id; e.plan = HealthOrders.encode(info)
        if waits { e.doubt = .awaits }
        return e
    }

    @Test func keepConfirmsAWaitingMedicineAndASecondKeepDoesNothing() throws {
        let store = try Store.temporary(), w = work(store), f = w.startHealth()
        f.entries = [medicine(101, "Bisoprolol", waits: true)]
        let old = w.keepWaiting(f, entryId: 101)
        #expect(old.map(\.id) == [101] && old.first?.confirmed == false)
        let kept = try #require(f.entries.first { $0.id == 101 })
        #expect(kept.confirmed && !kept.gone && kept.sure)
        #expect(w.keepWaiting(f, entryId: 101).isEmpty)
        #expect(f.entries.first { $0.id == 101 }?.confirmed == true)
    }

    @Test func aWaitingTwinFillsOnlyTheEmptyFieldsOfTheKeptMedicineAndGoes() throws {
        let store = try Store.temporary(), w = work(store), f = w.startHealth()
        f.entries = [medicine(101, "Bisoprolol", waits: false, perDay: 1),
                     medicine(102, " bisoprolol ", waits: true, words: "2.5 mg", perDay: 2, pack: 100)]
        let old = w.keepWaiting(f, entryId: 102)
        #expect(old.map(\.id) == [101, 102])
        let kept = try #require(f.entries.first { $0.id == 101 }), twin = try #require(f.entries.first { $0.id == 102 })
        let info = HealthOrders.parseInfo(kept)
        #expect(info.perDay == 1)
        #expect(info.pack == 100)
        #expect(kept.words == "2.5 mg")
        #expect(twin.gone && !twin.confirmed)
    }

    @Test func waitingShortOrUnknownTwinDoesNotDisableLegacyRepeatingMedicine() throws {
        let store = try Store.temporary(), w = work(store), f = w.startHealth()
        f.entries = [
            medicine(201, "Ramipril", waits: false, words: "5 mg", perDay: 1, pack: 28, began: "2026-11-24"),
            medicine(202, "Ramipril", waits: true, words: "5 mg", perDay: 1, course: HealthOrders.courseShortTerm, durationDays: 7, endDate: "2027-01-05", durationQuote: "für 7 Tage"),
            medicine(203, "Ramipril", waits: true, words: "5 mg", perDay: 1, course: HealthOrders.courseUnknown, durationQuote: "unclear"),
            medicine(204, "Ramipril", waits: true, words: "5 mg", perDay: 1, course: HealthOrders.courseOngoing, durationQuote: "Dauermedikation"),
        ]
        w.keepWaiting(f, entryId: 202)
        var info = HealthOrders.parseInfo(try #require(f.entries.first { $0.id == 201 }))
        #expect(info.course.isEmpty)
        #expect(info.durationDays == nil)
        #expect(info.endDate.isEmpty)
        #expect(info.durationQuote.isEmpty)
        #expect(HealthOrders.repeats(info))

        w.keepWaiting(f, entryId: 203)
        info = HealthOrders.parseInfo(try #require(f.entries.first { $0.id == 201 }))
        #expect(info.course.isEmpty)
        #expect(info.durationQuote.isEmpty)
        #expect(HealthOrders.repeats(info))

        w.keepWaiting(f, entryId: 204)
        info = HealthOrders.parseInfo(try #require(f.entries.first { $0.id == 201 }))
        #expect(info.course == HealthOrders.courseOngoing)
        #expect(info.durationDays == nil)
        #expect(info.endDate.isEmpty)
        #expect(info.durationQuote == "Dauermedikation")
        #expect(HealthOrders.repeats(info))
    }
}
