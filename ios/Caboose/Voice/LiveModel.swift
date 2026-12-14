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
    /// Who speaks, where that is not the server.
    private(set) var note: String?
    private(set) var denied = false
    /// Nobody can listen yet, and the iPhone can after a download. Live waits until the person starts it.
    private(set) var deaf = false
    private(set) var started = Date.now
    private(set) var turns = 0
    var muted = false { didSet { if muted { ear?.cancel() } } }

    let chat: ChatModel
    private let microphone = Microphone(), speaker = Speaker()
    /// That the iPhone took over is said once in a session.
    private var stepped = false
    private var heardInstead = false
    /// What is said about the iPhone in the first talk.
    private var first: String?
    private var loop: Task<Void, Never>?
    private var ear: Task<Data?, Error>?
    /// The model wrote its thinking as an answer once, so the voice waits for the whole answer from then on.
    private var thinksAloud = false
    var level: Double { max(microphone.level, speaker.level) }

    init(_ chat: ChatModel) { self.chat = chat }

    func start() {
        guard loop == nil else { return }
        let app = chat.app, hears = app.hearers.first, speaks = app.speakers.first
        deaf = hears == nil && app.ear.can == .load
        guard !deaf else { return }
        problem = nil; started = .now; stepped = false; heardInstead = false
        first = hears == .phone && !app.settings.phoneHearsTold || speaks == .phone && !app.settings.phoneSpeaksTold ? Who.live(hears: hears, speaks: speaks) : nil
        note = first
        if hears == .phone { app.ear.hold(true) }
        loop = Task { await run(); loop = nil }
    }

    func end() {
        loop?.cancel(); ear?.cancel()
        chat.heard = nil; chat.unheard = nil
        chat.resolve(.stopped); chat.stop()
        chat.app.ear.hold(false)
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
                problem = error.told("The microphone is not available."); phase = .fault
                return
            }
            // What was heard up to a mute is dropped and not sent.
            guard let wav, !muted, !Task.isCancelled else { continue }
            phase = .thinking
            do {
                var instead = false
                let text = try await chat.app.hear(wav) { instead = true }
                guard !text.isEmpty else { continue }
                if first != nil {
                    if chat.app.speakers.first == .phone { chat.app.settings.phoneSpeaksTold = true }
                    if chat.app.hearers.first == .phone { chat.app.settings.phoneHearsTold = true }
                    first = nil
                }
                said = text; caption = ""; problem = nil; note = nil
                if instead, !heardInstead { heardInstead = true; note = Who.heardInstead }
                await turn(text)
            } catch {
                guard !Task.isCancelled else { return }
                problem = error.told("Something went wrong. Try again.")
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }

    /// Speaks sentence by sentence while the answer is still coming.
    private func turn(_ text: String) async {
        let name = chat.app.voice, own = chat.app.phone.own
        let language = LanguageSoFar { PhoneVoices.language(of: $0, question: text, own: own) }
        let voice = LiveVoice(chat.app.voiceMaker(language.of) { [unowned self] in if !stepped { stepped = true; note = Who.steppedIn } }, words: {
            Speakable.Stream(before: text) { LocalNumbers.of(PhoneVoices.tell($0, own: own), own: own) }
        }) { [unowned self] words, sound in
            phase = .speaking; caption = words
            try await speaker.play(sound, speed: chat.app.settings.speed)
        } failed: { [unowned self] in caption = ""; problem = Speech.why($0, voice: name) }
        voice.patient = thinksAloud
        chat.heard = { voice.add($0) }
        chat.unheard = { [unowned self] in
            thinksAloud = true; voice.patient = true
            voice.unsay(); caption = ""; phase = .thinking
        }
        chat.submit(text, waits: false)
        turns += 1
        await withTaskCancellationHandler {
            await chat.wait()
            chat.heard = nil; chat.unheard = nil
            if let last = chat.entries.last, last.kind == .fault { problem = last.text }
            await voice.end()
        } onCancel: { Task { @MainActor in voice.stop() } }
    }
}
