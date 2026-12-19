import Foundation
import Testing
@testable import Caboose

/// A name the person gives a folder, see docs/design/folder-rename.md. Android has the same tests.
@MainActor struct FolderRenameTests {
    private func folder(_ name: String = "Employment contract", given: String = "") -> Folder {
        let f = Folder(name: name, at: Date(milliseconds: 10))
        f.state = .kept; f.given = given
        return f
    }
    private func work(_ store: Store) -> FolderWork {
        FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 4_000) { _, _ in "" } }, now: { Date(milliseconds: 100) }, zone: .init(identifier: "UTC")!, language: "English")
    }

    @Test func givenWinsOverLaterNaming() {
        #expect(folder(given: "Laptop repair").shown == "Laptop repair")
        #expect(folder().shown == "Employment contract")
        // A later naming writes name only and never shows over the person's name.
        let later = folder(given: "Laptop repair"); later.name = "Employment contract, second reading"
        #expect(later.shown == "Laptop repair" && later.name == "Employment contract, second reading")
    }

    @Test func renameKeepsTheAppsNameAndLaterReadingLeavesIt() async throws {
        let store = try Store.temporary(), f = folder(), w = work(store)
        store.context.insert(f)
        let old = w.rename(f, "  Laptop   repair ")
        #expect(old.isEmpty && f.given == "Laptop repair" && f.name == "Employment contract" && f.shown == "Laptop repair")
        // A later reading and a new name of the app leave what the person gave.
        try await w.read(f.id)
        f.name = "A later model name"; try store.context.save()
        #expect(f.given == "Laptop repair" && f.shown == "Laptop repair")
    }

    @Test func aTitleTypedAtTheStartIsKept() async throws {
        let store = try Store.temporary()
        let w = FolderWork(store: store, mail: MailDesk(boxes: { [] }, works: { _ in false }, found: FoundAddresses(), open: { _ in fatalError("no mailbox") }), model: { FolderModel(room: 4_000) { _, _ in #"{"name":"Trip","search":["rentacar"]}"# } }, now: { Date(milliseconds: 100) }, zone: .init(identifier: "UTC")!, language: "English")
        let f = try await w.begin("Townname Trip December 2026", .init(boxes: []))
        #expect(f.shown == "Townname Trip December 2026")
        // The app's own name stays behind it, for Use Caboose's name.
        #expect(f.name == "Trip")
    }

    @Test func clearingGivesTheAppsNameAndUndoRestoresTheGiven() throws {
        let store = try Store.temporary(), f = folder(), w = work(store)
        store.context.insert(f)
        w.rename(f, "Laptop repair")
        let old = w.rename(f, nil)
        #expect(old == "Laptop repair" && f.given.isEmpty && f.shown == "Employment contract")
        w.restoreGiven(f, old)
        #expect(f.shown == "Laptop repair")
        // Saving the app's own name counts as going back.
        #expect(FolderName.givenFor("Employment contract", f).isEmpty)
        #expect(FolderName.givenFor("Laptop repair", f) == "Laptop repair")
    }

    @Test func lengthsSpacesControlSignsAndDuplicates() {
        #expect(FolderName.problem("", others: []) == FolderName.empty)
        #expect(FolderName.problem("   \n\t ", others: []) == FolderName.empty)
        #expect(FolderName.problem("A", others: []) == nil)
        #expect(FolderName.problem(String(repeating: "A", count: 60), others: []) == nil)
        #expect(FolderName.normalized(String(repeating: "A", count: 61)).count == 60)
        #expect(FolderName.typed(String(repeating: "A", count: 61)).count == 60)
        #expect(FolderName.normalized("  Laptop \n  repair  ") == "Laptop repair")
        #expect(FolderName.normalized("Laptop\u{0007} repair") == "Laptop repair")
        #expect(FolderName.counter(String(repeating: "x", count: 44)) == nil)
        #expect(FolderName.counter(String(repeating: "x", count: 45)) == "45 of 60")
        #expect(FolderName.counter(String(repeating: "x", count: 60)) == "60 of 60")
        // Without case and accents.
        #expect(FolderName.problem("EMPLOYMENT CONTRACT", others: ["Employment contract"]) == FolderName.duplicate)
        #expect(FolderName.problem("Cafe", others: ["Café"]) == FolderName.duplicate)
        #expect(FolderName.problem("Laptop repair", others: ["Employment contract"]) == nil)
        #expect(FolderName.sameAsNow("  Laptop   repair ", folder(given: "Laptop repair")))
        #expect(!FolderName.sameAsNow("Employment contract", folder(given: "Laptop repair")))
        // Save is on for a valid name that differs, also with spaces around it; off for the same, empty or duplicate.
        let f = folder(given: "Laptop repair")
        #expect(FolderName.canSave("  Ledger  ", f, others: ["Employment contract"]))
        #expect(!FolderName.canSave("  Laptop   repair ", f, others: ["Employment contract"]))
        #expect(!FolderName.canSave("   ", f, others: ["Employment contract"]))
        #expect(!FolderName.canSave("employment contract", f, others: ["Employment contract"]))
    }

    @Test func backupCarriesBothAndAnOlderOneHasNoGiven() throws {
        let f = folder(given: "Laptop repair"); f.code = 1
        let (copy, _, _) = FolderCopy.of([f], [:])
        let back = try JSONDecoder().decode(FolderCopy.self, from: JSONEncoder().encode(copy))
        let rows = back.folders
        #expect(rows.count == 1 && rows[0].name == "Employment contract" && rows[0].given == "Laptop repair")
        let got = back.all([1: UUID()])
        #expect(got.count == 1 && got[0].given == "Laptop repair" && got[0].shown == "Laptop repair")
        let old = #"{"folders":[{"id":1,"name":"Employment contract","state":"kept","createdAt":10}],"mails":[],"entries":[]}"#
        let older = try JSONDecoder().decode(FolderCopy.self, from: Data(old.utf8))
        let olderFolder = older.all([1: UUID()])
        #expect(olderFolder.count == 1 && olderFolder[0].given.isEmpty && olderFolder[0].shown == "Employment contract")
    }
}
