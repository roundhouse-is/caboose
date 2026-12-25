import ComputerLine
import Foundation
import Synchronization
import Testing
@testable import Caboose

/// The line in Rust, called from Swift. The Android app has the same test. What the line itself does is tried in `line/phone/tests`.
@Suite(.serialized, .timeLimit(.minutes(3))) struct RealLineTests {
    private nonisolated final class Heard: LineEvents {
        let states: AsyncStream<LineState>
        private let tell: AsyncStream<LineState>.Continuation
        init() { (states, tell) = AsyncStream.makeStream() }
        func changed(state: LineState) { tell.yield(state) }
        func hasTunnel() -> Bool { false }
    }
    private struct Late: Error {}

    @Test func theLibraryIsThereAndDialsNothingByItself() async {
        #expect(throws: PairingFault.NotACode) { try lookAtSquare(text: "nothing") }
        #expect(throws: PairingFault.UpdatePhone) { try lookAtSquare(text: "https://caboose.example/connect?w=2#v=9") }
        await #expect(throws: PairingFault.NotACode) { _ = try await pair(text: "nothing", kind: .iphone, tunnel: false, stop: nil) }
        #expect(throws: PairingFault.Failed) { _ = try PhoneLine(key: "no key", events: Heard()) }
    }

    /// The window of a pretend computer that was started with `--line 0`, in `.scratch/pretend-computer.json` as `line`.
    private nonisolated static let window = PretendTalk.at("line")?.window

    @Test(.enabled(if: window != nil, "No pretend computer for line in .scratch/pretend-computer.json")) func aRealLine() async throws {
        let window = try #require(Self.window)
        func does(_ path: String, _ what: String) async throws {
            var r = URLRequest(url: URL(string: "\(window)/api/\(path)")!)
            r.httpMethod = "POST"; r.httpBody = Data(what.utf8); r.setValue("application/json", forHTTPHeaderField: "Content-Type")
            #expect((try await URLSession.shared.data(for: r).1 as? HTTPURLResponse)?.statusCode == 204, "\(what)")
        }
        func step(_ name: String) async throws -> JSON? {
            JSON.parse(String(decoding: try await URLSession.shared.data(from: URL(string: "\(window)/api/view")!).0, as: UTF8.self))?["flow"]?["step"]?[name]
        }
        func soon<T>(_ look: () async throws -> T?) async throws -> T {
            let end = ContinuousClock.now + .seconds(30)
            while ContinuousClock.now < end { if let it = try await look() { return it }; await Task.yield() }
            throw Late()
        }

        try await does("intent", #"{"kind":"addPhone"}"#)
        let square = try await soon { try await step("link")?.text.flatMap { $0.isEmpty ? nil : $0 } }
        let paired = try await pair(text: square, kind: .iphone, tunnel: false, stop: nil)
        let words = try await soon { try await step("words")?.items?.compactMap(\.text) }
        #expect(paired.words().contains(words))
        await #expect(throws: PairingFault.UsedByAnother) { _ = try await pair(text: square, kind: .iphone, tunnel: false, stop: nil) }

        let heard = Heard(), line = try PhoneLine(key: paired.key(), events: heard)
        func until(_ kind: LineIs) async throws -> LineState {
            for await s in heard.states where s.line == kind { return s }
            throw Late()
        }
        func hello() async throws -> JSON {
            let reply = try await line.request(method: "GET", path: "/caboose/hello", headers: [], body: nil, boundMs: 30_000, stop: nil)
            #expect(reply.status() == 200)
            var all = Data()
            while let piece = try await reply.next(boundMs: 30_000) { all += piece }
            return try #require(JSON.parse(String(decoding: all, as: UTF8.self)))
        }
        await #expect(throws: RequestFault.NoLine) { _ = try await line.request(method: "GET", path: "/caboose/hello", headers: [], body: nil, boundMs: 50, stop: nil) }
        line.connect(); _ = try await until(.open)
        #expect(try await hello()["computer"]?.text == line.computer())
        #expect(paired.computer() == line.computer())
        try await does("intent", #"{"kind":"yes"}"#)
        _ = try await soon { try await hello()["standing"]?["type"]?.text == "in" ? true : nil }

        // What the app cancels ends at once, and the line stays.
        // Swift does not tell Rust that a task was cancelled, so the app says it with a `Stop`.
        let stop = Stop()
        let live = Task {
            try await withTaskCancellationHandler {
                let it = try await line.request(method: "GET", path: "/caboose/3/live?after=0", headers: [], body: nil, boundMs: 30_000, stop: stop)
                while try await it.next(boundMs: nil) != nil {}
            } onCancel: { stop.stop() }
        }
        _ = try await line.request(method: "GET", path: "/caboose/3/state", headers: [], body: nil, boundMs: 30_000, stop: nil).next(boundMs: nil)
        live.cancel()
        await #expect(throws: RequestFault.Stopped) { try await live.value }
        #expect(line.state().lines == 1)

        try await does("happen", #"{"kind":"lineBreaks"}"#); _ = try await until(.waiting)
        try await does("happen", #"{"kind":"lineIsBack"}"#); #expect(try await until(.open).lines > 1)
        line.rest(); _ = try await until(.resting)
    }
}
