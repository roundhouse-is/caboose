import AVFoundation
import SwiftUI

/// The spoken loop: listen, write down, answer, speak. What was said goes into the chat it was opened from.
@Observable final class LiveModel {
    enum Phase { case idle, listening, thinking, speaking, fault }
    private(set) var phase = Phase.idle
    private(set) var said = ""
    /// The sentence the voice is at.
    private(set) var caption = ""
    private(set) var problem: String?
    private(set) var denied = false
    private(set) var started = Date.now
    private(set) var turns = 0
    var muted = false { didSet { if muted { ear?.cancel() } } }

    let chat: ChatModel
    private let microphone = Microphone(), speaker = Speaker()
    private var loop: Task<Void, Never>?
    private var ear: Task<Data?, Error>?
    var level: Double { max(microphone.level, speaker.level) }

    init(_ chat: ChatModel) { self.chat = chat }

    func start() {
        guard loop == nil else { return }
        problem = nil; started = .now
        loop = Task { await run(); loop = nil }
    }

    func end() {
        loop?.cancel(); ear?.cancel()
        chat.heard = nil
        chat.resolve(.stopped); chat.stop()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    private func run() async {
        guard await AVAudioApplication.requestRecordPermission() else { denied = true; phase = .fault; return }
        do {
            let s = AVAudioSession.sharedInstance()
            try s.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetoothHFP])
            try s.setActive(true)
        } catch { problem = "The microphone is not available."; phase = .fault; return }
        while !Task.isCancelled {
            if muted { phase = .idle; try? await Task.sleep(for: .milliseconds(150)); continue }
            phase = .listening
            let wav: Data?
            let listening = Task { try await microphone.hear() }
            ear = listening
            do { wav = try await withTaskCancellationHandler { try await listening.value } onCancel: { listening.cancel() } } catch is CancellationError { continue } catch {
                problem = error.localizedDescription; phase = .fault
                return
            }
            // What was heard up to a mute is dropped and not sent.
            guard let wav, !muted, !Task.isCancelled else { continue }
            phase = .thinking
            do {
                let text = try await chat.app.server.transcribe(wav: wav, model: chat.app.model(.hear))
                guard !text.isEmpty else { continue }
                said = text; caption = ""; problem = nil
                await turn(text)
            } catch {
                guard !Task.isCancelled else { return }
                problem = error.localizedDescription
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }

    /// Speaks sentence by sentence while the answer is still coming.
    private func turn(_ text: String) async {
        let (sentences, queue) = AsyncStream<String>.makeStream()
        var rest = ""
        func cutSentences(done: Bool) {
            while case let n = breath(rest, done: done), n > 0 {
                let words = spoken(String(rest.prefix(n)))
                rest = String(rest.dropFirst(n))
                if words.count > 1 { queue.yield(words) }
            }
        }
        chat.heard = { rest += $0; cutSentences(done: false) }
        let voice = Task {
            for await words in sentences {
                do {
                    let sound = try await chat.app.server.speech(words, model: chat.app.model(.speak), voice: chat.app.voice)
                    phase = .speaking; caption = words
                    try await speaker.play(sound.pcm, rate: sound.rate)
                } catch {
                    // One failure is told and ends the speech of this turn. The answer is on the screen.
                    if !Task.isCancelled { caption = ""; problem = "Could not speak the answer. \(error.localizedDescription)" }
                    return
                }
            }
        }
        chat.submit(text)
        turns += 1
        await withTaskCancellationHandler {
            await chat.wait()
            chat.heard = nil
            cutSentences(done: true); queue.finish()
            if let last = chat.entries.last, last.kind == .fault { problem = last.text }
            await voice.value
        } onCancel: { voice.cancel() }
    }
}
