import Foundation

/// Says an answer in Live while it comes in, sentence by sentence. The answer never waits for the voice: the voice is far slower, and
/// a tag that says the words so far were thinking has to stop the first of them. See `Thinking`.
final class LiveVoice<T: Sendable> {
    private let maker: SpeechMaker<T>, play: (String, T) async throws -> Void, failed: (Error) -> Void, close: (T) -> Void
    private let words: () -> Speakable.Stream
    private var rest = "", clean: Speakable.Stream
    private var queue: AsyncStream<(shown: String, said: String)>.Continuation?
    private var line: Task<Void, Never>?
    /// Speak only once the answer is whole. For a model that has already written its thinking as if it were an answer.
    var patient = false

    init(_ maker: SpeechMaker<T>, words: @escaping () -> Speakable.Stream = { .init() }, play: @escaping (String, T) async throws -> Void, failed: @escaping (Error) -> Void, close: @escaping (T) -> Void = { _ in }) {
        self.maker = maker; self.words = words; clean = words(); self.play = play; self.failed = failed; self.close = close
        begin(after: nil)
    }

    private func begin(after old: Task<Void, Never>?) {
        let (sentences, queue) = AsyncStream<(shown: String, said: String)>.makeStream()
        self.queue = queue; clean = words()
        line = Task { [maker, play, failed, close] in
            await old?.value
            do {
                for await (shown, said) in sentences {
                    let made = try await maker.make(said)
                    for (i, sound) in made.enumerated() {
                        if Task.isCancelled { made[i...].forEach(close); throw CancellationError() }
                        defer { close(sound) }
                        try await play(shown, sound)
                    }
                }
                try Task.checkCancellation()
                try maker.check()
            } catch {
                // One failure is told and ends the speech of this turn. The answer is on the screen.
                if !Task.isCancelled { failed(error) }
            }
        }
    }

    func add(_ text: String) { rest += text; if !patient { cut(done: false) } }
    private func cut(done: Bool) {
        // A card is seen and not heard.
        let (text, free) = CardText.sayable(rest, done: done)
        var open = (text as NSString).substring(to: free)
        rest = (text as NSString).substring(from: free)
        defer { rest = open + rest }
        while case let n = breath(open, done: done), n > 0 {
            let next = clean.of(String(open.prefix(n)))
            open = String(open.dropFirst(n))
            if !next.said.isEmpty { queue?.yield(next) }
        }
    }

    /// Returns when the sentences so far are said. What is held back stays held back.
    func drain() async { if !patient { cut(done: true) }; let was = line; queue?.finish(); begin(after: was); await was?.value }

    /// Stops at once and forgets what was not said yet.
    func unsay() { rest = ""; stop(); begin(after: line) }
    func stop() { line?.cancel(); queue?.finish() }
    /// The answer is whole, so its last words are a sentence too. Returns when all is said.
    func end() async { cut(done: true); queue?.finish(); await line?.value }
}
