import Foundation
import Testing
@testable import Caboose

/// A stand-in that answers as DeepSeek does: a request with tools whose earlier answers lack their reasoning_content is refused, and
/// `toolless` refuses every request with tools.
private nonisolated final class Rule: ChatBackend, @unchecked Sendable {
    private let lock = NSLock()
    private var sent: [ChatRequest] = []
    private let toolless: Bool
    init(toolless: Bool = false) { self.toolless = toolless }
    var requests: [ChatRequest] { lock.withLock { sent } }

    func chat(_ r: ChatRequest) -> AsyncThrowingStream<ChatEvent, Error> {
        lock.withLock { sent.append(r) }
        return AsyncThrowingStream { c in
            let unthought = r.messages.contains { $0["role"]?.text == "assistant" && $0["reasoning_content"] == nil }
            if !r.tools.isEmpty, toolless || unthought { c.finish(throwing: ServerError(kind: .refused, code: 400, message: "Missing reasoning_content")); return }
            if r.messages.last?["role"]?.text == "tool" || r.tools.isEmpty {
                c.yield(.reasoning("Done.", echo: true)); c.yield(.text("It is A."))
            } else {
                c.yield(.reasoning("Look it up.", echo: true)); c.yield(.calls([ToolCall(id: "c\(r.messages.count)", name: "look", arguments: "{}")]))
            }
            c.yield(.done(finish: "stop", model: nil)); c.finish()
        }
    }
}

@MainActor
struct AgentLoopTests {
    private let look = Tool(name: "look", label: "Look", icon: "eye", description: "Looks it up.", usual: .auto, parameters: []) { _, _ in "A" }

    private func agent(_ backend: Rule) -> Agent {
        Agent(backend: backend, model: "m", session: "s", budget: .of(window: 131_072), tools: [look], context: { _ in ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }) },
              level: { _ in .auto }, autoMode: { true }, ask: { _ in .once })
    }

    /// What one turn keeps, as `ChatModel` keeps it.
    private func turn(_ a: Agent, _ front: [JSON]) async throws -> (KeptTurn, [Bool]) {
        var rounds: [KeptRound] = [], thought = "", tools: [Bool] = []
        try await a.run(front) { e in
            switch e {
            case .rounds(let r): rounds = r
            case .thought(let t): thought = t
            case .tools(let yes): tools.append(yes)
            default: break
            }
        }
        return (KeptTurn(rounds: rounds, thought: thought), tools)
    }

    @Test func deepSeekTakesEveryTurnBack() async throws {
        let s = Rule(), a = agent(s)
        let (first, told) = try await turn(a, [Prompt.message(.user, "What is it?")])
        #expect(first.thought == "Done." && first.rounds.map(\.thought) == ["Look it up."] && told == [true])
        let kept = try JSONDecoder().decode(KeptTurn.self, from: JSONEncoder().encode(first))
        let front = Prompt.replay([Turn(role: .user, text: "What is it?", kept: kept), Turn(role: .assistant, text: "It is A."), Turn(role: .user, text: "Sure?")]) { _ in nil }
        _ = try await turn(a, front)
        #expect(s.requests.count == 4 && s.requests.allSatisfy { !$0.tools.isEmpty })
    }

    @Test func aModelThatAnswersOnlyWithoutToolsIsRecorded() async throws {
        let s = Rule(toolless: true)
        let (_, told) = try await turn(agent(s), [Prompt.message(.user, "Hi")])
        #expect(told == [false] && s.requests.map(\.tools.isEmpty) == [false, true])
    }
}
