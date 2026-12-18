import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Tests for the health folder phase 1 spec (`android/app/src/test/resources/health.json`).
@MainActor @Suite struct HealthTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let doc: JSON

    init() throws {
        doc = try vectors("health")
    }

    private func s(_ j: JSON, _ k: String) -> String { j[k]?.text ?? "" }

    private func phone() throws -> AppModel {
        let name = "health-test-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        return AppModel(store: try .temporary(), defaults: defaults, secrets: Secrets(saved: false))
    }

    // MARK: Slice 1: Your health

    @Test func kindSurvivesFolderCopyAndBackupRoundTrip() async throws {
        let oldJSON = #"{"id":1,"name":"Repair","state":"kept","createdAt":1000}"#
        let oldRow = try JSONDecoder().decode(FolderCopy.Row.self, from: Data(oldJSON.utf8))
        #expect(oldRow.kind == nil)

        let a = try phone(), b = try phone()
        let f = Folder(name: "Your health", at: Date(milliseconds: 10_000))
        f.state = .kept
        f.kindName = Folder.healthKind
        f.code = 42
        let manual = FolderEntry(id: f.numbered(), kind: .person, label: "practice", words: "", value: "Praxis Beispiel", quote: "Added by you", mail: 0, at: Date(milliseconds: 11_000), fix: .mine, fixed: Date(milliseconds: 11_000), plan: #"{"phone":"0221 5550100"}"#)
        f.entries = [manual]
        a.store.context.insert(f)
        try a.store.context.save()

        let (copy, _, _) = FolderCopy.of([f], [:])
        #expect(copy.folders.first?.kind == "health")
        let restoredFromCopy = copy.all([:])
        #expect(restoredFromCopy.count == 1)
        #expect(restoredFromCopy[0].kindName == "health")
        #expect(restoredFromCopy[0].isHealth)
        #expect(restoredFromCopy[0].entries.count == 1)
        #expect(restoredFromCopy[0].entries[0].added)
        #expect(restoredFromCopy[0].entries[0].value == "Praxis Beispiel")

        let dir = URL.temporaryDirectory.appending(path: "health-backup-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let file = dir.appending(path: "backup.cbk")
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: file)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")

        let back = try #require(b.store.everyFolder.first)
        #expect(back.kindName == "health")
        #expect(back.isHealth)
        #expect(back.entries.count == 1)
        #expect(back.entries[0].added)
        #expect(back.entries[0].value == "Praxis Beispiel")
    }

    @Test func healthFolderTailMatchesOnlyByNameOrChat() throws {
        let cases = try #require(doc["tail"]?["cases"]?.items)
        for c in cases {
            let kind = s(c, "kind")
            let name = s(c, "name")
            let senders = (c["senders"]?.items ?? []).compactMap(\.text)
            let numbers = (c["numbers"]?.items ?? []).compactMap(\.text)
            let text = s(c, "text")
            let want = c["meant"]?.flag == true

            let f = Folder(name: name, at: .now)
            f.state = .kept
            f.kindName = kind
            var mails: [FolderMail] = []
            for (i, sender) in senders.enumerated() {
                mails.append(FolderMail(id: i + 1, box: 1, uid: i + 1, sender: sender, name: sender, subject: "Info", at: .now, text: "Hello", place: .inside))
            }
            var entries: [FolderEntry] = []
            for (i, num) in numbers.enumerated() {
                entries.append(FolderEntry(id: i + 1, kind: .number, label: "case", value: num, quote: num, mail: 1, at: .now))
            }
            f.mails = mails
            f.entries = entries
            let whole = FolderWhole(f, zone: zone)

            let hitAsk = FolderAsk.meant(text, [whole])
            #expect((hitAsk[f.id] != nil) == want, "FolderAsk.meant failed for: \(text)")
            let hitTail = FolderTail.meant(text, [whole], own: nil)
            #expect(hitTail.contains { $0.w.folder.id == f.id && $0.why != .shown } == want, "FolderTail.meant failed for: \(text)")
            if kind == "health" {
                let byChat = FolderTail.meant("When do I order?", [whole], own: f.id)
                #expect(byChat.contains { $0.w.folder.id == f.id && $0.why == .chat })
                #expect(FolderAsk.pick(numbers.first ?? "", [whole]).isEmpty)
            }
        }
    }

    @Test func healthFolderNeverAsksModelForTopSentences() async throws {
        let app = try phone()
        var askedModel = 0
        let work = FolderWork(
            store: app.store,
            mail: app.mail.desk,
            model: {
                FolderModel(room: 8_000) { _, _ in
                    askedModel += 1
                    return "Should never be asked."
                }
            },
            language: "English"
        )
        let f = work.startHealth()
        #expect(f.isHealth)
        #expect(f.name == HealthWords.yourHealth)
        #expect(f.state == .kept)
        let mail = FolderMail(id: f.numbered(), box: 0, uid: 0, sender: "praxis@example.org", subject: "Letter", at: .now, text: "Check-up next week.", place: .inside, read: true, readAt: .now, paper: .shared)
        f.mails = [mail]
        f.entries = [FolderEntry(id: f.numbered(), kind: .event, words: "Check-up", quote: "Check-up next week.", mail: mail.id, at: .now)]
        try app.store.context.save()

        try await work.read(f.id)
        #expect(askedModel == 0)
        #expect(f.said == Folder.none || f.said.isEmpty)
    }
}
