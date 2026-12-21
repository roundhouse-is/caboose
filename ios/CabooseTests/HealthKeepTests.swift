import Foundation
import Testing
@testable import Caboose

/// Keep on a medicine read from a health paper: it is confirmed once, and a twin of a kept medicine fills that one in and goes.
@MainActor struct HealthKeepTests {
    private func work(_ store: Store) -> FolderWork {
        FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 4_000) { _, _ in "" } },
                   now: { Date(milliseconds: 100_000) }, zone: .init(identifier: "UTC")!, language: "English")
    }
    private func medicine(_ id: Int, _ name: String, waits: Bool, words: String = "", perDay: Double? = nil, pack: Int? = nil) -> FolderEntry {
        var info = MedicineInfo(); info.perDay = perDay; info.pack = pack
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
}
