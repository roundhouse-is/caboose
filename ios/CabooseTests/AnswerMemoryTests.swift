import Foundation
import SwiftData
import Testing
@testable import Caboose

/// The bookmark under an answer: what it shows comes from the memories, and it takes out only what it put in.
@MainActor struct AnswerMemoryTests {
    private let words = "The ferry to Selvhaven leaves at 9:40 today."

    private func answered(_ texts: String...) async throws -> (AppModel, ChatModel, [Entry]) {
        let s = try StandIn()
        texts.forEach { s.add(.words($0)) }
        let (a, c) = try saved(s)
        for _ in texts { c.submit("When does it leave?"); await c.wait() }
        let answers = c.entries.filter { $0.role == .assistant }
        try #require(answers.map(\.text) == texts)
        return (a, c, answers)
    }
    /// What the bookmark shows.
    private func filled(_ e: Entry, _ a: AppModel) -> Bool { SavedAnswers(a.memories.all)[e] != nil }

    @Test func savedTakenOutAndSavedAgain() async throws {
        let (a, c, e) = try await answered(words)
        #expect(!filled(e[0], a))
        for _ in 0..<2 {
            c.toggleMemory(e[0])
            #expect(a.memories.all.map(\.text) == [words] && a.memories.all.map(\.learned) == [false] && filled(e[0], a) && c.savedLast == e[0].id)
            c.toggleMemory(e[0])
            #expect(a.memories.all.isEmpty && !filled(e[0], a) && c.savedLast == nil)
        }
    }
    @Test func aChatThatIsOpenedAgainKnowsIt() async throws {
        let (a, c, _) = try await answered(words)
        c.toggleMemory(try #require(c.entries.last))
        let again = ChatModel(a, chat: try #require(a.store.search("").first)), e = try #require(again.entries.last)
        #expect(filled(e, a) && again.savedLast == nil, "the note is only for the moment of the save")
        again.toggleMemory(e)
        #expect(a.memories.all.isEmpty && !filled(e, a))
    }
    @Test func forgottenOnTheMemoryPageEmptiesIt() async throws {
        let (a, c, e) = try await answered(words)
        c.toggleMemory(e[0])
        a.memories.forget(try #require(a.memories.all.first))
        #expect(!filled(e[0], a))
        // Added again by hand it is the person's own, and the bookmark leaves it alone.
        a.memories.save(words, learned: false)
        #expect(!filled(e[0], a))
        c.toggleMemory(e[0])
        #expect(a.memories.all.count == 1 && c.hint == "Already in memory." && c.savedLast == nil)
    }
    @Test(arguments: [true, false]) func whatWasThereBeforeStays(learned: Bool) async throws {
        let (a, c, e) = try await answered(words)
        a.memories.save(words.uppercased(), learned: learned)
        let was = try #require(a.memories.all.first).id
        c.toggleMemory(e[0]); c.toggleMemory(e[0])
        #expect(a.memories.all.map(\.id) == [was] && !filled(e[0], a) && c.hint == "Already in memory.")
    }
    @Test func twoAnswersWithTheSameBeginningAreToldApart() async throws {
        let long = String(repeating: "Müller im Café. ", count: 80), (a, c, e) = try await answered(long + "One.", long + "Two.")
        c.toggleMemory(e[0])
        #expect(a.memories.all.first?.text.count ?? 0 <= 1_000 && filled(e[0], a) && !filled(e[1], a))
        c.toggleMemory(e[1])
        #expect(a.memories.all.count == 1 && c.hint == "Already in memory." && filled(e[0], a))
        c.toggleMemory(e[0])
        #expect(a.memories.all.isEmpty && c.hint == nil)
    }
    /// A row of the last release, or of a backup, does not say where it came from.
    @Test func whatTheLastReleaseSavedCanBeTakenOut() async throws {
        let long = String(repeating: "Straße 東京 🚂 ", count: 120) + "End.", (a, c, e) = try await answered(long)
        a.memories.save(String(long.prefix(1_000)), learned: false)
        let m = try #require(a.memories.all.first)
        m.origin = nil
        #expect(filled(e[0], a))
        m.learned = true
        #expect(!filled(e[0], a), "the model wrote it")
        m.learned = false; m.created = e[0].created - 60
        #expect(!filled(e[0], a), "it is older than the answer")
        m.created = .now
        c.toggleMemory(e[0])
        #expect(a.memories.all.isEmpty && !filled(e[0], a))
    }
    @Test func aRestoredChatKnowsIt() async throws {
        let (a, c, e) = try await answered(words), folder = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        c.toggleMemory(e[0])
        let file = folder.appending(path: "a.cbk"), (b, _) = try saved(try StandIn())
        _ = try await BackupMake.write(a, pass: "a good passphrase", pictures: false, to: file)
        _ = try await BackupRestore.run(b, file, pass: "a good passphrase")
        let again = ChatModel(b, chat: try #require(b.store.search("").first)), answer = try #require(again.entries.last)
        #expect(answer.text == words && filled(answer, b))
        again.toggleMemory(answer)
        #expect(b.memories.all.isEmpty)
    }
    @Test func aTemporaryChatSavesNothing() async throws {
        let s = try StandIn(.words(words)), (a, _) = try saved(s), c = ChatModel(a, store: try .temporary())
        c.submit("When?"); await c.wait()
        c.toggleMemory(try #require(c.entries.last))
        #expect(a.memories.all.isEmpty && c.app.memories.all.isEmpty && c.savedLast == nil)
        c.close()
    }
}
