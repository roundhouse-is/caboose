import Foundation
import Testing
@testable import Caboose

/// A whole talk with a pretend computer of the desktop project, a program for developers that CI does not have. It runs when
/// `.scratch/pretend-computer.json` of this checkout has the two addresses that the program prints, `{"window": "...", "door": "..."}`, and needs
/// a program that was just started. The Android app has the same talk.
@MainActor struct PretendComputerTests {
    private nonisolated struct At: Decodable { let window: String, door: String }
    private nonisolated static var at: At? {
        let file = URL(filePath: #filePath).deletingLastPathComponent().appending(path: "../../.scratch/pretend-computer.json").standardizedFileURL
        return (try? Data(contentsOf: file)).flatMap { try? JSONDecoder().decode(At.self, from: $0) }
    }

    /// The talk as it goes on: who we are to the computer, and what the phone remembers.
    @MainActor private final class Talk {
        let at: At
        var met: PlainLine.Met?
        var book = ComputerBook()
        init(_ at: At) { self.at = at }

        var now: Int { Int(Date().timeIntervalSince1970) }

        func request(_ url: String, _ body: String? = nil) throws -> URLRequest {
            var r = URLRequest(url: try #require(URL(string: url)))
            if let body { r.httpMethod = "POST"; r.httpBody = Data(body.utf8); r.setValue("application/json", forHTTPHeaderField: "Content-Type") }
            if let met, url.hasPrefix(at.door) { r.setValue("Bearer \(met.key)", forHTTPHeaderField: "Authorization") }
            // Only a bound for a failure. `hello` waits up to 30 seconds.
            r.timeoutInterval = 40
            return r
        }

        func text(_ url: String, _ body: String? = nil) async throws -> (String, Int) {
            let (data, response) = try await URLSession.shared.data(for: request(url, body))
            return (String(decoding: data, as: UTF8.self), (response as? HTTPURLResponse)?.statusCode ?? 0)
        }

        func atTheWindow(_ kind: String, _ more: String = "", path: String = "intent") async throws {
            #expect(try await text("\(at.window)/api/\(path)", #"{"kind":"\#(kind)"\#(more)}"#).1 == 204, "\(kind)")
        }

        func cut(after bytes: Int) async throws { _ = try await text("\(at.window)/api/door/cut", #"{"phone":\#(try #require(met).phone),"after":\#(bytes)}"#) }

        func arrived(_ id: String) async throws -> Int? {
            let all = try await JSON.parse(text("\(at.window)/api/door").0)?.items ?? []
            return all.first { $0["phone"]?.count == met?.phone && $0["request"]?.text == id }?["times"]?.count
        }

        func hello(wait: Int = 0) async throws -> ComputerHello {
            try await JSONDecoder().decode(ComputerHello.self, from: Data(text("\(at.door)/caboose/hello?wait=\(wait)").0.utf8))
        }

        func call(_ id: String, _ call: String) async throws {
            let answered = try await JSONDecoder().decode(ComputerAnswered.self, from: Data(text("\(at.door)/caboose/1/call", #"{"id":"\#(id)","call":\#(call)}"#).0.utf8))
            #expect(answered.id == id)
            guard case .done = answered.result else { Issue.record("\(id) was not done"); return }
        }

        /// What came of an answer until its end or until the line was cut.
        struct Got {
            var bytes = Data(), status: Int?, by: String?
            private var said: [String] {
                String(decoding: bytes, as: UTF8.self).split(separator: "\n").filter { $0.hasPrefix("data:") }.map { $0.dropFirst(5).trimmingCharacters(in: .whitespaces) }
            }
            /// The last line may be cut in the middle.
            var text: String { said.compactMap { JSON.parse($0)?["choices"]?.items?.first?["delta"]?["content"]?.text }.joined() }
            var whole: Bool { said.last == "[DONE]" }
            var refusal: Refusal? { status == 200 ? nil : Refusal.read(String(decoding: bytes, as: UTF8.self)) }
        }

        private func got(_ r: URLRequest) async throws -> Got {
            var got = Got()
            do {
                let (bytes, response) = try await URLSession.shared.bytes(for: r)
                let http = try #require(response as? HTTPURLResponse)
                got.status = http.statusCode
                got.by = http.value(forHTTPHeaderField: "Caboose-By")
                for try await b in bytes { got.bytes.append(b) }
            } catch is URLError {}
            return got
        }

        func ask(_ id: String) async throws -> Got {
            var r = try request("\(at.door)/v1/chat/completions", #"{"model":"answers","stream":true,"messages":[{"role":"user","content":"Pack for three rainy days in March"}]}"#)
            r.setValue(id, forHTTPHeaderField: "Caboose-Request")
            r.setValue("1", forHTTPHeaderField: "Caboose-Keep")
            return try await got(r)
        }

        /// The computer keeps no answer yet, so this says only what became of the question.
        func takeUp(_ id: String) async throws -> Refusal.Repeat? { try await got(request("\(at.door)/caboose/1/answer/\(id)?from=0")).refusal?.repeat }

        func stands(connected: Bool = true) throws -> Standing {
            let id = try #require(met).computer
            return Standing.of(try #require(book[id]), network: true, connected: connected, turn: nil, now: now)
        }

        func live() async throws -> Live {
            let id = try #require(met).computer, seen = try #require(book[id]).seen
            let (bytes, response) = try await URLSession.shared.bytes(for: request("\(at.door)/caboose/1/live?after=\(seen)"))
            #expect((response as? HTTPURLResponse)?.statusCode == 200)
            return Live(talk: self, id: id, lines: bytes.lines.makeAsyncIterator())
        }
    }

    /// The live line, each message put into the book.
    @MainActor private final class Live {
        let talk: Talk, id: String
        var lines: AsyncLineSequence<URLSession.AsyncBytes>.AsyncIterator
        init(talk: Talk, id: String, lines: AsyncLineSequence<URLSession.AsyncBytes>.AsyncIterator) { self.talk = talk; self.id = id; self.lines = lines }

        /// The next message, or false when the line has ended.
        private func hears() async throws -> Bool {
            var own = lines
            defer { lines = own }
            do {
                while let line = try await own.next(isolation: #isolation) {
                    guard line.hasPrefix("data:") else { continue }
                    let live = try JSONDecoder().decode(ComputerLive.self, from: Data(line.dropFirst(5).utf8))
                    _ = talk.book.hears(id, live, now: talk.now)
                    return true
                }
            } catch is URLError {}
            return false
        }

        func until(_ want: Standing) async throws {
            while try talk.stands() != want { guard try await hears() else { break } }
            #expect(try talk.stands() == want)
        }

        func untilItEnds() async throws { while try await hears() {} }
    }

    @Test(.enabled(if: at != nil, "No pretend computer: .scratch/pretend-computer.json is missing"), .timeLimit(.minutes(2))) func aFirstTalk() async throws {
        let t = try Talk(#require(Self.at))

        // Connect with a code as a person types it.
        try await t.atTheWindow("addPhone")
        try await t.atTheWindow("typeCode")
        let shown = try #require(await JSON.parse(t.text("\(t.at.window)/api/view").0)?["flow"]?["step"]?["code"]?.text)
        let code = try #require(ContractRules.typedCode(shown.lowercased())), line = PlainLine(door: t.at.door)
        func refused(_ typed: String) async -> Refusal.Code? {
            do { _ = try await line.meet(typed); return nil } catch { return (error as? PlainLine.Refused)?.refusal?.code }
        }
        #expect(await refused((code.first == "A" ? "B" : "A") + code.dropFirst()) == .typeAgain)
        let met = try await line.meet(code)
        t.met = met
        #expect(met.words.count == 3 && !"\(met)".contains(met.key))
        #expect(await refused(code) == .lookForNew)

        // Nothing is connected before the yes at the computer.
        try await t.book.connected(t.hello(), now: t.now)
        #expect(t.book.computers.isEmpty)
        try await t.atTheWindow("yes")
        let hello = try await t.hello(wait: 30)
        let phone = try JSONDecoder().decode(ComputerVersions.self, from: Data(#"{"oldest":1,"newest":1}"#.utf8))
        #expect(ContractRules.common(phone: phone, computer: hello.contract) == .use(phone.newest))
        t.book.connected(hello, now: t.now)
        #expect(t.book.computers.map(\.id) == [met.computer])
        try await t.call("k-1", #"{"type":"introduce","content":{"contract":{"oldest":1,"newest":1},"system":"iphone","app":"0.17.0","language":"en"}}"#)

        // The state, before the AI is there and after.
        let state = try await JSONDecoder().decode(ComputerState.self, from: Data(t.text("\(t.at.door)/caboose/1/state").0.utf8))
        #expect(state.ai.answers == .computer)
        let live = try await t.live()
        try await live.until(.gettingReady(seconds: 240))
        // A question that is asked already waits. A second one with its id is not asked, and the first one gets the answer.
        async let waiting = t.ask("q-1")
        // It has no turn yet, so only the computer knows when it has come. The time limit of the test bounds this.
        while try await t.arrived("q-1") == nil {}
        #expect(try await t.ask("q-1").refusal?.repeat == .wait)
        #expect(try await t.takeUp("q-1") == .wait)
        try await t.atTheWindow("timePasses", #","seconds":7200"#, path: "happen")
        try await live.until(.ready)

        let first = try await waiting
        #expect(first.whole && !first.text.isEmpty && first.by == "computer")
        #expect(try await t.ask("q-1").refusal?.why == .expired)

        // Paused for this phone: refused before anybody had it, so it goes out later with its own id.
        try await t.call("k-2", #"{"type":"pauseForMe","content":{"on":true}}"#)
        try await live.until(.paused(until: nil))
        let refused = try await t.ask("q-2")
        #expect(refused.refusal?.why == .paused && refused.status == 503)
        #expect(try await t.takeUp("q-2") == .sendAgain)
        try await t.call("k-3", #"{"type":"pauseForMe","content":{"on":false}}"#)
        try await live.until(.ready)
        #expect(try await t.ask("q-2").whole)

        // Cut off in the middle. It came, so it is not sent again. Taking it up comes with the next stage of the computer.
        try await t.cut(after: 200)
        let half = try await t.ask("q-3")
        #expect(!half.whole && half.bytes.count == 200 && !half.text.isEmpty && first.text.hasPrefix(half.text))
        #expect(try await t.takeUp("q-3") == .tell)
        // Cut off before the first byte. The phone cannot see whether it came: the computer says so, and refuses a second one.
        try await t.cut(after: 0)
        let none = try await t.ask("q-4")
        #expect(none.status == nil && none.bytes.isEmpty)
        #expect(try await t.arrived("q-4") == 1, "the app sent it again by itself")
        #expect(try await t.takeUp("q-4") == .tell)
        #expect(try await t.ask("q-4").refusal?.repeat == .tell)
        #expect(try await t.takeUp("q-5") == .sendAgain)

        // The line breaks and comes back.
        try await t.atTheWindow("lineBreaks", path: "happen")
        try await live.untilItEnds()
        guard case .away = try t.stands(connected: false) else { Issue.record("a broken line is not away"); return }
        await #expect(throws: URLError.self) { try await t.hello() }
        try await t.atTheWindow("lineIsBack", path: "happen")
        try await t.book.hears(t.hello(), now: t.now)
        let again = try await t.live()
        try await again.until(.ready)

        // Removed at the computer, which asks first, and put back.
        try await t.atTheWindow("removePhone", #","phone":\#(met.phone)"#)
        try await t.atTheWindow("yes")
        try await again.untilItEnds()
        guard case .removed(let r) = try await t.hello().standing else { Issue.record("hello does not say removed"); return }
        #expect(try t.stands() == .removed(until: Int(r.until)))
        #expect(try await t.ask("q-6").refusal?.why == .removed)
        try await t.atTheWindow("putBack", #","phone":\#(met.phone)"#)
        let back = try await t.live()
        try await back.until(.ready)

        // Disconnected on the phone.
        try await t.call("k-4", #"{"type":"disconnect"}"#)
        try await back.until(.removed(until: nil))
        guard case .unknown = try await t.hello().standing else { Issue.record("hello still knows this phone"); return }
    }
}
