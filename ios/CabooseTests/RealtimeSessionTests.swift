import Foundation
import Testing
@testable import Caboose

/// A session on the wire with the stand-in, without sound: the socket and the talk of the app against a server that speaks the GA events.
@MainActor struct RealtimeSessionTests {
    private let clock = JSON.parse(#"{"type":"function","name":"clock","description":"The time in a place.","parameters":{"type":"object","properties":{"zone":{"type":"string"}},"required":["zone"]}}"#)!

    /// Runs one session until a turn is saved or it fails, and returns the effects that are not sends.
    private func talk(_ talks: RealtimeStandIn, transcribe: String? = nil, ran: ((RealtimeTalk.Call) -> Void)? = nil) async throws -> (turns: [RealtimeTalk.Turn], said: [String], server: StandIn) {
        let server = try StandIn()
        server.realtime = talks
        let socket = RealtimeSocket(try #require(Realtime.url(server.url, model: "talk-2b")), key: "test-key")
        var talk = RealtimeTalk(.init(instructions: "You are Caboose.", tools: [clock], history: [("user", "Hi"), ("assistant", "Hello.")], transcribe: transcribe))
        var turns: [RealtimeTalk.Turn] = [], said: [String] = [], speaks = false
        func apply(_ all: [RealtimeTalk.Effect]) async throws {
            for out in all {
                switch out {
                case .send(let j): try await socket.send(j)
                case .ready: speaks = true
                case .tail: try await apply(talk.take(.tail("Now: 10:00, Monday.")))
                case .calls(let calls): calls.forEach { ran?($0) }; try await apply(talk.take(.results(calls.map { ($0.id, "10:00") })))
                case .turn(let t): turns.append(t)
                default: break
                }
                if let w = RealtimeTests.word(out) { said.append(w) }
            }
        }
        defer { socket.close() }
        for try await e in socket.open() {
            try await apply(talk.take(.server(e)))
            // Half a second of sound once the session is ready, as the microphone sends it.
            if speaks { speaks = false; for _ in 0..<13 { try await socket.send(Realtime.append(Data(count: Realtime.part))) } }
            // There is no player here, so what came is heard at once.
            if e["type"]?.text == "response.done" { try await apply(talk.take(.playedAll)) }
            if !turns.isEmpty || said.contains(where: { $0.hasPrefix("failed") }) { break }
        }
        return (turns, said, server)
    }

    @Test(.timeLimit(.minutes(1))) func aCallGoesBackAndTheAnswerIsSaved() async throws {
        let talks = RealtimeStandIn(.init(heard: "What time is it in Tokyo?", call: ("clock", #"{"zone":"Asia/Tokyo"}"#), answer: "It is ten in Tokyo.", seconds: 0.2))
        let (turns, said, server) = try await talk(talks)
        #expect(said.prefix(3) == ["ready", "tail", "calls clock"])
        let t = try #require(turns.first)
        #expect(t.user == "What time is it in Tokyo?" && t.assistant == "It is ten in Tokyo." && !t.cut)
        #expect(t.calls.map(\.name) == ["clock"] && t.calls.first?.output == "10:00" && t.calls.first?.arguments == #"{"zone":"Asia/Tokyo"}"#)
        #expect(talks.events.prefix(5) == ["session.update", "conversation.item.create", "conversation.item.create", "conversation.item.create", "input_audio_buffer.append"])
        // The result goes in as an item before the next answer is asked for.
        let e = talks.events, asked = try #require(e.lastIndex(of: "response.create"))
        #expect(e[asked - 1] == "conversation.item.create")
        #expect(talks.sessions.count == 1 && talks.sessions[0].contains("You are Caboose.") && talks.sessions[0].contains("\"clock\""))
        let upgrade = try #require(server.requests.first { $0.path.hasPrefix("/v1/realtime") })
        #expect(upgrade.path == "/v1/realtime?model=talk-2b" && upgrade.headers["authorization"] == "Bearer test-key")
    }

    /// The person said only "Oh,", written down after the model called a tool: the call is not run, and nothing leaves the phone.
    @Test(.timeLimit(.minutes(1))) func aCallOnAFragmentIsNotRun() async throws {
        let talks = RealtimeStandIn(.init(heard: "Oh,", call: (Realtime.ask, #"{"question":"heating sensor fallback"}"#), answer: "Yes?", seconds: 0.2, late: true), waits: true)
        var ran: [RealtimeTalk.Call] = []
        let (turns, _, _) = try await talk(talks, transcribe: "transcribe") { ran.append($0) }
        #expect(ran.isEmpty)
        let outputs = talks.created.compactMap { JSON.parse($0)?["item"] }.filter { $0["type"]?.text == "function_call_output" }
        #expect(outputs.map { $0["output"]?.text } == [Realtime.fragment])
        #expect(turns.first?.user == "Oh," && turns.first?.assistant == "Yes?" && turns.first?.calls == [])
    }

    @Test(.timeLimit(.minutes(1))) func aSessionThatCannotOpenFailsAtOnce() async throws {
        let (turns, said, _) = try await talk(RealtimeStandIn(refuse: "not_implemented"))
        #expect(turns.isEmpty && said == ["failed not_implemented"])
    }
}
