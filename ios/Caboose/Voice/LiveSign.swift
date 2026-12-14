import ActivityKit
import UIKit

/// Shows Live on the Lock Screen for as long as the microphone is open. Live works without it, when the person does not allow it.
final class LiveSign {
    /// By its id, because the activity itself cannot be handed from one thread to another.
    private var sign: String?, shown = LiveTalk.ContentState(), at = Date.distantPast, asked = false
    /// So that it does not say ON AIR for hours when iOS has ended Caboose.
    private static let holds = 180.0

    func show(since started: Date, muted: Bool) {
        let now = LiveTalk.ContentState(muted: muted)
        if sign != nil, now == shown, Date.now.timeIntervalSince(at) < Self.holds / 3 { return }
        shown = now; at = .now
        let content = ActivityContent(state: now, staleDate: .now + Self.holds)
        if let sign { Task { await Self.update(sign, content) } } else if !asked { asked = true; sign = try? Activity.request(attributes: LiveTalk(started: started), content: content).id }
    }
    func end() { asked = false; if let sign { self.sign = nil; Self.end([sign]) } }
    /// What an app left behind that iOS ended.
    static func clear() { end(Activity<LiveTalk>.activities.map(\.id)) }
    private static func end(_ all: [String]) {
        guard !all.isEmpty else { return }
        // With the sound iOS takes the time of an app that is not on the screen.
        let grace = UIApplication.shared.beginBackgroundTask()
        Task { await stop(all); UIApplication.shared.endBackgroundTask(grace) }
    }
    @concurrent private nonisolated static func update(_ id: String, _ content: ActivityContent<LiveTalk.ContentState>) async {
        for a in Activity<LiveTalk>.activities where a.id == id { await a.update(content) }
    }
    @concurrent private nonisolated static func stop(_ all: [String]) async {
        for a in Activity<LiveTalk>.activities where all.contains(a.id) { await a.end(nil, dismissalPolicy: .immediate) }
    }
}
