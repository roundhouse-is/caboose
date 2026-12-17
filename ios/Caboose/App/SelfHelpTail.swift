import Foundation

/// One short line at the tail of the newest user message after the person changed something on a screen opened from this chat.
/// The state before the screen opened is kept per chat; the first message after it compares and clears it.
@MainActor final class SelfHelpTailStore {
    static let shared = SelfHelpTailStore()
    private var before: [String: [String: SelfHelpState]] = [:]
    private var watching: [String: Task<Void, Never>] = [:]

    /// Takes the state of `parts` now, before the screen opens, and keeps the earliest state of each part for `chat`.
    func watch(_ chat: String, _ parts: [String], app: AppModel) {
        guard !chat.isEmpty, !parts.isEmpty else { return }
        let task = Task { @MainActor in
            var now: [String: SelfHelpState] = [:]
            for p in parts { if let st = await app.selfHelpReport(p) { now[p] = st } }
            if now.isEmpty { return }
            var kept = before[chat] ?? [:]
            for (p, st) in now where kept[p] == nil { kept[p] = st }
            before[chat] = kept
        }
        watching[chat] = task
    }

    /// The tail line for `chat` when a watched part changed, else empty. It is used once.
    func take(_ chat: String, app: AppModel) async -> String {
        if let task = watching.removeValue(forKey: chat) { await task.value }
        guard let map = before.removeValue(forKey: chat), !map.isEmpty else { return "" }
        var after: [String: SelfHelpState] = [:]
        for p in map.keys { if let st = await app.selfHelpReport(p) { after[p] = st } }
        guard let line = SelfHelp.changedTail(before: map, after: after) else { return "" }
        return "\n\n[\(line)]"
    }
}
