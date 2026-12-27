import Foundation
import Network

/// While somebody types, the model on their own computer is started, so that only the message is left when it comes. It behaves as `WarmUp`
/// on Android in when it begins and ends, and only starts the model: it does not let the model read the front of the prompt.
final class Warm {
    /// A program on the computer puts a model away after some minutes. Ollama does after five.
    static let keeps: TimeInterval = 4 * 60

    var now: () -> Date = { .now }
    /// Whether any chat waits for an answer. These go first, always.
    var answering: () -> Bool = { false }
    /// Mobile data, a hotspot and anything else that costs. Not known yet counts as yes.
    var metered: () -> Bool = { true }

    private var task: Task<Void, Never>?
    private var running = false
    private var key: String?
    private var owner: UUID?
    private var since = Date.distantPast
    private var generation = 0
    private let path = NWPathMonitor()
    private var onMobile = true

    init() {
        path.pathUpdateHandler = { [weak self] p in Task { @MainActor in self?.onMobile = p.isExpensive } }
        path.start(queue: .global(qos: .utility))
        metered = { [weak self] in self?.onMobile ?? true }
    }
    deinit { path.cancel() }

    /// `key` is the state of the chat. The same one is started once, and again after a break, when the model may be gone. `load` only reads
    /// what the program says and starts the model, and its faults are left to the message. `anywhere`: also on mobile data.
    func start(_ key: String, by owner: UUID, anywhere: Bool = false, _ load: @escaping () async throws -> Void) {
        if key == self.key, running || now().timeIntervalSince(since) < Self.keeps { return }
        if answering() || metered() && !anywhere { return }
        task?.cancel()
        generation += 1
        let mine = generation
        self.key = key; self.owner = owner; running = true
        task = Task {
            do { try await load() } catch {}
            guard mine == generation else { return }
            running = false; since = now()
            // What was cut short is worth another try, once there is something typed again.
            if Task.isCancelled { self.key = nil }
        }
    }
    /// The message that comes next takes over a start that is on its way, because it would have to wait for the same one.
    func settled() async { await task?.value }
    /// Whether a start is on its way.
    var starting: Bool { running }
    /// The chat is left.
    func left(_ chat: UUID) { if owner == chat { stop() } }
    /// An answer begins in the chat `chat`. One in another chat goes first.
    func answer(in chat: UUID) { if owner != chat { stop() } }
    func stop() { if running { key = nil }; task?.cancel() }
}
