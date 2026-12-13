import Foundation
import Synchronization

/// Adds up what a service says its answers cost, in dollars. It travels with the task, so one turn counts its rounds, its helpers and its
/// pictures without any of them knowing. Nothing is ever estimated: `total` is nil when no price came.
nonisolated final class CostMeter: Sendable {
    @TaskLocal static var current: CostMeter?
    private let sum = Mutex<Double?>(nil)
    func add(_ cost: Double?) { if let cost { sum.withLock { $0 = ($0 ?? 0) + cost } } }
    var total: Double? { sum.withLock { $0 } }
}

/// Marks for the prompt cache of Claude models, which is off without them. Other models at OpenRouter cache by themselves.
///
/// One mark goes after the system message and one after the last message that the next turn sends again unchanged. That is the one before the
/// newest message of the user, because that one carries the tail that changes. During tool rounds a third one, which OpenRouter places
/// itself, covers what this turn has added. Texts are sent as parts here, so that a message looks the same in the turn that marks it and in
/// the next.
nonisolated enum CacheMarks {
    static let field = JSON.Field("cache_control", .obj(("type", .string("ephemeral"))))

    static func wanted(_ service: Service?, _ model: String) -> Bool { service == .openRouter && model.trimmingPrefix("~").hasPrefix("anthropic/") }

    static func mark(_ messages: [JSON]) -> [JSON] {
        var all = messages.map(parts)
        let user = all.lastIndex { role($0) == "user" } ?? 0
        let ends = [all.firstIndex { role($0) == "system" }, all[..<user].lastIndex { role($0) != "tool" && $0["content"]?.items != nil }]
        for i in Set(ends.compactMap(\.self)) { all[i] = marked(all[i]) }
        return all
    }
    /// True when this turn has added answers and results after the message of the user.
    static func rounds(_ messages: [JSON]) -> Bool { messages.last.map { role($0) != "user" } ?? false }

    private static func role(_ m: JSON) -> String? { m["role"]?.text }
    private static func parts(_ m: JSON) -> JSON {
        guard let t = m["content"]?.text, !t.isEmpty, role(m) != "tool" else { return m }
        return m.with("content", .array([.obj(("type", .string("text")), ("text", .string(t)))]))
    }
    private static func marked(_ m: JSON) -> JSON {
        guard let c = m["content"]?.items, let last = c.last, let f = last.fields else { return m }
        return m.with("content", .array(c.dropLast() + [.object(f + [field])]))
    }
}

nonisolated extension JSON {
    /// This object with another value in the place of one field.
    func with(_ key: String, _ value: JSON) -> JSON { .object((fields ?? []).map { $0.key == key ? Field(key, value) : $0 }) }
    var amount: Double? {
        switch self {
        case .int(let n): Double(n)
        case .number(let s): Double(s)
        default: nil
        }
    }
}
