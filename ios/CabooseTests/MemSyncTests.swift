import Foundation
import Testing
@testable import Caboose

/// The cases of `MemSyncTest` of the Android app.
@MainActor struct MemSyncTests {
    private final class World {
        static let min = 60_000
        var clock = 1_000 * min, state = MemSyncState(since: 900 * min), chats: [String: [MemLine]] = [:], order: [String] = []
        var threads: [String: [(String, String)]] = [:], pushes: [MemPush] = [], fault: MemFault?, only = "", allowed = true, space = "", gone: Set<String> = []
        private var tick = 0
        func say(_ chat: String, _ role: Turn.Role, _ text: String, at: Int = 950) {
            tick += 1
            if chats[chat] == nil { order.append(chat) }
            chats[chat, default: []].append(MemPlan.line(role, text, at: at * Self.min + tick)!)
        }
        var heads: [MemPlan.Head] { order.map { MemPlan.Head(id: $0, last: chats[$0]!.map(\.at).max()!) } }
        private func take(_ p: MemPush) throws -> Int {
            if let fault, only.isEmpty || p.thread.hasSuffix(only) { throw fault }
            pushes.append(p)
            if let n = p.expected, threads[p.thread]?.count != n { throw MemFault(kind: .failed, words: "conflict") }
            for l in p.lines where threads[p.thread]?.contains(where: { $0.0 == l.external }) != true { threads[p.thread, default: []].append((l.external, l.content)) }
            return threads[p.thread]!.count
        }
        func pass(_ server: String = "http://mem.invalid") async {
            await MemPass(heads: { self.heads }, all: { Set(self.order) }, chat: { id in self.chats[id].map { ("Title of \(id)", $0) } }, state: { self.state }, change: { $0(&self.state) }, server: server,
                send: { try self.take($0) }, allowed: { self.allowed }, now: { self.clock }, space: { self.space }, gone: { self.gone.contains($0) }).run()
        }
        func words(_ chat: String) -> [String] { threads["caboose-\(chat)"]?.map(\.1) ?? [] }
    }
    private let w = World()

    @Test func aQuietChatIsSentOnceAndThenOnlyWhatIsNew() async {
        w.say("a", .user, "hello"); w.say("a", .assistant, "hi")
        await w.pass(); #expect(w.pushes.count == 1 && w.pushes[0].expected == nil)
        await w.pass(); #expect(w.pushes.count == 1)
        w.say("a", .user, "more", at: 985)
        await w.pass()
        #expect(w.pushes[1].lines.map(\.content) == ["more"] && w.pushes[1].expected == 2 && w.words("a") == ["hello", "hi", "more"] && w.state.cursors["a"]?.count == 3)
    }
    @Test func onlyFinishedChatsSinceTheSwitchAreDue() async {
        w.say("busy", .user, "x", at: 995); w.say("old", .user, "x", at: 800); w.say("ok", .user, "x"); w.say("no", .user, "x")
        w.state.skip = ["no"]
        await w.pass()
        #expect(w.pushes.map(\.thread) == ["caboose-ok"] && MemPlan.due(w.heads, MemSyncState(), now: w.clock).isEmpty && w.state.skip == ["no"])
        #expect(MemPlan.next(w.heads, w.state).map { ($0 - w.clock) / World.min } == 5)
    }
    @Test func equalMessagesAreBothKept() async {
        w.say("a", .user, "yes"); w.say("a", .assistant, "ok"); w.say("a", .user, "yes")
        await w.pass(); #expect(w.words("a").count == 3)
    }
    @Test func downMeansStopAndTryLater() async {
        w.say("a", .user, "x"); w.say("b", .user, "y")
        w.fault = .away
        await w.pass()
        #expect(w.state.cursors.isEmpty && MemSync.words(w.state) == "Last sync failed. Cannot reach Mem. It tries again later.")
        w.fault = nil
        await w.pass(); #expect(w.threads.count == 2 && w.state.error.isEmpty)
    }
    @Test func oneRefusedChatDoesNotHoldBackTheOthers() async {
        w.say("a", .user, "x"); w.say("b", .user, "y")
        w.fault = MemFault(kind: .failed, words: "Mem answered 422.", code: 422); w.only = "-a"
        await w.pass(); #expect(Set(w.threads.keys) == ["caboose-b"])
        w.fault = nil
        await w.pass(); #expect(Set(w.threads.keys) == ["caboose-b"], "a waits an hour")
        w.clock += MemPlan.again
        await w.pass(); #expect(w.threads.count == 2)
    }
    @Test func aChatChangedInMemIsSentAgainInFull() async {
        w.say("a", .user, "one"); await w.pass()
        w.threads = [:]; w.say("a", .assistant, "two"); await w.pass()
        #expect(w.words("a") == ["one", "two"] && w.pushes.last?.expected == nil)
    }
    @Test func aNewAddressAddsNothingTwice() async {
        w.say("a", .user, "one"); w.say("a", .assistant, "two"); await w.pass()
        await w.pass("http://other.invalid")
        #expect(w.pushes.count == 2 && w.pushes[1].expected == nil && w.words("a").count == 2)
    }
    @Test func aChatStaysInTheSpaceItWentToFirst() async {
        w.say("a", .user, "one"); await w.pass()
        w.space = "work"; w.say("a", .assistant, "two"); w.say("b", .user, "new"); await w.pass()
        #expect(w.pushes.map(\.thread) == ["caboose-a", "caboose-a", "caboose-b"] && w.pushes.map(\.space) == ["", "", "work"])
        w.threads = [:]; w.space = "home"; w.say("b", .assistant, "more"); await w.pass()
        #expect(w.pushes.dropFirst(3).allSatisfy { $0.space == "work" })
    }
    @Test func aLostAnswerDoesNotMoveAChatButAServerThatWasDownDoes() async {
        w.say("a", .user, "x"); w.say("b", .user, "y")
        w.fault = MemFault(kind: .unreachable, words: "Cannot reach Mem.", lost: true); await w.pass()
        w.fault = .away; w.state.skip = ["a"]; await w.pass()
        w.fault = nil; w.state.skip = []; w.space = "work"; await w.pass()
        #expect(Dictionary(w.pushes.map { ($0.thread, $0.space) }) { $1 } == ["caboose-a": "", "caboose-b": "work"])
    }
    @Test func aChatWhoseSpaceIsGoneStartsAgain() async {
        w.space = "work"; w.say("a", .user, "one"); await w.pass()
        w.threads = [:]; w.gone = ["work"]; w.space = ""; w.say("a", .assistant, "two"); await w.pass()
        #expect(w.pushes.last?.space == "" && w.pushes.last?.expected == nil && w.words("a") == ["one", "two"] && w.state.cursors["a"]?.space == "")
    }
    @Test func switchingOffStopsARun() async {
        w.say("a", .user, "x"); w.allowed = false
        await w.pass(); #expect(w.pushes.isEmpty && w.state.cursors.isEmpty)
    }
    @Test func aLongChatGoesInParts() async {
        for i in 0..<300 { w.say("a", .user, "m\(i)") }
        #expect(MemPlan.parts(w.chats["a"]!).map(\.count) == [128, 128, 44])
        await w.pass(); #expect(w.words("a").count == 300 && w.pushes.allSatisfy { $0.expected == nil })
    }
    @Test func onlyWordsLeaveThePhone() throws {
        let store = try Store.temporary()
        func e(_ role: Turn.Role, _ kind: Entry.Kind, _ text: String, file: String? = nil) -> Entry { let e = Entry(order: 0, role: role, kind: kind, text: text, file: file); store.context.insert(e); return e }
        let read = e(.user, .text, "Read this"), doc = Attached(order: 0, name: "Lease.pdf", text: FileText(pages: ["private body"]))
        store.context.insert(doc); doc.entry = read
        #expect(read.memLine?.content == "Read this\n[attached: Lease.pdf]")
        #expect(e(.user, .text, "", file: "p.jpg").memLine?.content == Prompt.photoPlaceholder && e(.assistant, .picture, "a red train").memLine?.content == "[image] a red train")
        for none in [e(.user, .photo, "", file: "p.jpg"), e(.system, .fault, "boom"), e(.system, .card, "{}"), e(.system, .memory, "x"), e(.system, .document, "d"), e(.assistant, .text, " ")] { #expect(none.memLine == nil) }
    }
    @Test func importReadsTheOneRow() {
        #expect(MemParse.imported(#"{"success":true,"results":[{"success":true,"message_count":7}]}"#) == 7)
        #expect(MemParse.imported(#"{"success":false,"results":[{"success":false,"message_count":0}]}"#) == nil && MemParse.imported("{}") == nil)
        #expect(MemPush(thread: "t", title: "T", lines: w.chats["a"] ?? [], expected: 6).retry.count == 64)
    }
    /// A redirect must not carry a chat to another place.
    @Test func aChatIsNeverSentOn() async throws {
        let s = try StandIn()
        s.on("/threads/import") { _ in .init(code: 307, type: "text/plain", headers: ["Location": "/elsewhere"], pieces: []) }
        await #expect(throws: MemFault.self) { try await MemClient(url: s.url, key: "k", space: "").importChat(MemPush(thread: "t", title: "T", lines: [], expected: nil)) }
        #expect(!s.paths.contains("/elsewhere") && s.paths.count { $0 == "/threads/import" } == 1)
    }
    @Test func howItStands() {
        let utc = TimeZone(identifier: "UTC")!, at = 14 * 3_600_000 + 2 * World.min, s = MemSyncState(lastAt: at, lastChats: 1)
        #expect(MemSync.words(s, now: Date(milliseconds: at + 5_000), utc) == "Last sync 14:02 \u{b7} 1 chat" && MemSync.words(s, now: Date(milliseconds: at + 86_400_000), utc) == "Last sync 1 Jan 14:02 \u{b7} 1 chat")
        #expect(MemSync.words(MemSyncState()) == "Nothing synced yet." && !Settings().mem.syncs && !MemSettings(url: "http://mem.invalid", sync: true).syncs)
    }
}
