import AVFoundation
import SwiftUI

/// A forgotten microphone is worse than starting again, so Live ends after five minutes without a word. On the screen it never does,
/// because there it can be seen.
nonisolated struct Quiet {
    static let most = 300.0
    var word: Date
    /// Since when Caboose is not on the screen.
    var left: Date?
    func over(_ now: Date) -> Bool { left.map { now.timeIntervalSince(max($0, word)) >= Quiet.most } ?? false }
}

/// Where Live was opened from, which decides where back and End land.
nonisolated enum LiveOrigin: Equatable, Sendable {
    case chat
    case chats
}

/// Single rule for back in Live across both ways (Talk anytime and One at a time).
nonisolated enum LiveBack {
    enum Action: Equatable {
        case closeWaySheet
        case closeVoiceSheet
        case closeLookSheet
        case closeApprovalSheet
        case endTalk
    }
    struct State: Equatable {
        var waySheetOpen: Bool = false
        var voiceSheetOpen: Bool = false
        var lookSheetOpen: Bool = false
        var approvalSheetOpen: Bool = false
    }
    static func decide(_ state: State) -> Action {
        if state.waySheetOpen { return .closeWaySheet }
        if state.voiceSheetOpen { return .closeVoiceSheet }
        if state.lookSheetOpen { return .closeLookSheet }
        if state.approvalSheetOpen { return .closeApprovalSheet }
        return .endTalk
    }
    /// Leading-edge horizontal swipe right on the full-screen Live cover.
    static func isBackSwipe(startX: CGFloat, dx: CGFloat, dy: CGFloat) -> Bool {
        startX <= 40 && dx >= 60 && abs(dy) < dx * 0.7
    }
}

/// The spoken loop: listen, write down, answer, speak. What was said goes into the chat it was opened from.
@Observable final class LiveModel {
    enum Phase { case idle, starting, listening, thinking, speaking, fault }
    private(set) var phase = Phase.idle
    private(set) var said = ""
    /// The sentence the voice is at.
    private(set) var caption = ""
    private(set) var problem: String?
    /// Who speaks, where that is not the server.
    private(set) var note: String?
    private(set) var denied = false
    /// Our plain line stands before iOS asks for the microphone.
    private(set) var askingMic = false
    @ObservationIgnored private var micReasonShown = false
    /// Nobody can listen yet, and the iPhone can after a download. Live waits until the person starts it.
    private(set) var deaf = false
    private(set) var started = Date.now
    private(set) var turns = 0
    private(set) var muted = false
    /// It has ended, so its screen goes.
    private(set) var over = false
    /// The model Live talks to in one session, while it does, see `RealtimeVoice`.
    private(set) var talker: String?
    @ObservationIgnored private var realtime: RealtimeVoice?
    /// Which way runs, and the moves between them, see `LiveWay`.
    let drive: LiveDrive

    let chat: ChatModel
    let origin: LiveOrigin
    let look: LookSession
    /// The first line: which chat the words go to. It stays as it was when Live began.
    let into: String
    nonisolated static let silent = "Live ended after 5 minutes without a word.", called = "Live stopped for a call. Tap the microphone to go on.", inChat = "I put it in the chat."
    /// The server still loads the model of the session.
    private var loads = false
    /// What Live waits for, until the answer begins. Nil when that is nothing worth telling.
    var waits: String? {
        if loads { return LiveText.loadsVoice }
        guard phase == .thinking, chat.busy, chat.streaming.isEmpty, chat.approval == nil else { return nil }
        return chat.waitsFor ?? (chat.quiet ? Silence.line : nil)
    }
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private(set) var quiet: Quiet
    @ObservationIgnored private let sign = LiveSign()
    /// The microphone was opened and no fault has closed it since.
    @ObservationIgnored private var opened = false
    /// What runs beside the loop: the clock, and what iOS says about the sound.
    @ObservationIgnored private var beside: [Task<Void, Never>] = []
    /// The loop while the microphone is off, until it is on again.
    @ObservationIgnored private var unmuted: CheckedContinuation<Void, Never>?
    /// After a failure, so that a server that fails at once is not asked again and again, and the problem can be read.
    private static let afterProblem = Duration.seconds(2)
    /// Ends the voice of this turn. The answer goes on.
    @ObservationIgnored private var hush: (() -> Void)?
    private let microphone = Microphone(), speaker: Speaker
    /// That the iPhone took over is said once in a session.
    private var stepped = false
    private var heardInstead = false
    /// What is said about the iPhone in the first talk.
    private var first: String?
    private var loop: Task<Void, Never>?
    private var ear: Task<Data?, Error>?
    /// The model wrote its thinking as an answer once, so the voice waits for the whole answer from then on.
    private var thinksAloud = false
    var level: Double { max(microphone.level, speaker.level, realtime?.level ?? 0) }

    init(_ chat: ChatModel, origin: LiveOrigin = .chat, look: LookSession = LookSession(), speaker: Speaker = Speaker(), now: @escaping () -> Date = { .now }) {
        self.speaker = speaker; self.chat = chat; self.origin = origin; self.look = look; self.now = now
        drive = LiveDrive(chosen: { [unowned chat] in chat.app.settings.liveWay }, keep: { [unowned chat] in chat.app.settings.choose($0) })
        quiet = Quiet(word: now()); into = Self.into(chat)
    }
    static func into(_ c: ChatModel) -> String {
        if c.temporary { return "In your temporary chat" }
        guard let t = c.chat?.title else { return "New chat" }
        return t.isBlank ? "In this chat" : "In the chat: \(t)"
    }

    func start() {
        guard loop == nil else { return }
        let app = chat.app, hears = app.hearers.first, speaks = app.speakers.first
        deaf = hears == nil && app.ear.can == .load && app.talker() == nil
        guard !deaf else { return }
        if let why = app.liveNeeds { problem = why; phase = .fault; return }
        if AVAudioApplication.shared.recordPermission == .undetermined, !micReasonShown { askingMic = true; return }
        askingMic = false
        problem = nil; started = .now; stepped = false; heardInstead = false
        app.audio.pause()
        first = (hears == .phone || hears == .system) && !app.settings.phoneHearsTold || speaks == .phone && !app.settings.phoneSpeaksTold ? Who.live(hears: hears, speaks: speaks, anytime: app.settings.liveWay == .anytime && app.talker() != nil) : nil
        note = first
        app.ear.hold(true, first: hears == .phone)
        chat.talking = self; quiet.word = now()
        EndLive.ended = { [weak self] in self?.finish() }
        if beside.isEmpty { chat.prepare(); chat.warmLive(); watch() }
        loop = Task { await run(); loop = nil }
    }
    private func watch() {
        let all = NotificationCenter.default
        beside = [
            Task { [weak self] in while (try? await Task.sleep(for: .seconds(1))) != nil { self?.tick() } },
            Task { [weak self] in
                for await kind in all.notifications(named: AVAudioSession.interruptionNotification).map({ $0.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt }) where kind == AVAudioSession.InterruptionType.began.rawValue { self?.interrupted() }
            },
            // All sound is gone then, so the microphone is opened again.
            Task { [weak self] in for await _ in all.notifications(named: AVAudioSession.mediaServicesWereResetNotification).map({ _ in }) { self?.microphone.close(); self?.ear?.cancel() } },
        ]
    }

    func mute(_ on: Bool) {
        guard on != muted else { return }
        muted = on
        if on { ear?.cancel() } else { if note == Self.called { note = nil }; wake() }
        show()
    }
    private func turnedOn() async {
        await withTaskCancellationHandler {
            await withCheckedContinuation { c in if muted, !Task.isCancelled { unmuted = c } else { c.resume() } }
        } onCancel: { Task { @MainActor in self.wake() } }
    }
    private func wake() { unmuted?.resume(); unmuted = nil }
    /// Words that the server heard. They can come after a call took the microphone.
    func heard(_ words: String) {
        guard !words.isEmpty else { return }
        said = words; quiet.word = now(); tell(realtime?.lost)
    }
    /// Another line under the circle, or none. What stopped for a call stands until the person goes on.
    private func tell(_ line: String?) { if !muted || note != Self.called { note = line } }
    /// A call took the microphone. iOS gives no word about its end that can be relied on, so a person goes on.
    func interrupted() {
        guard !over, phase != .fault else { return }
        hush?(); realtime?.interrupt(); microphone.close(); mute(true)
        note = Self.called
    }
    /// Caboose is not on the screen any more. Live goes on, and the camera does not.
    func left() { quiet.left = now(); look.off() }
    func back() { quiet.left = nil }

    /// Once a second.
    func tick() {
        look.tick()
        let t = now()
        // An answer on its way is no silence. A question that waits for an OK is.
        if chat.busy && chat.approval == nil || phase == .speaking { quiet.word = t }
        if quiet.over(t) { finish(Self.silent) } else { show() }
    }
    /// The Lock Screen shows it only while the microphone is open.
    private func show() { if opened { sign.show(since: started, muted: muted) } }
    /// The person allowed our line; now iOS asks.
    func allowMic() {
        micReasonShown = true; askingMic = false; start()
    }
    /// Ends without the button on the screen. `why` is told in the chat.
    func finish(_ why: String? = nil) {
        guard !over else { return }
        micReasonShown = false; askingMic = false
        end(); over = true
        if let why { chat.hint = why }
    }

    func end() {
        beside.forEach { $0.cancel() }; beside = []
        opened = false; look.off(); sign.end(); chat.reached = nil; chat.talking = nil
        realtime?.keepNow()
        loop?.cancel(); ear?.cancel(); microphone.close()
        chat.heard = nil; chat.unheard = nil; chat.waits = nil
        chat.resolve(.stopped); chat.stop()
        chat.app.ear.hold(false)
        AudioSession.stop()
    }

    private func run() async {
        guard await AVAudioApplication.requestRecordPermission() else { denied = true; phase = .fault; return }
        defer { if phase == .fault { opened = false; microphone.close(); sign.end() } }
        let app = chat.app
        var routeServer: ModelServer?
        let line = await drive.run(route: { [unowned self] in app.talkerRoute().flatMap { r in
            guard !look.state.camera || r.model.vision == true else { return nil }
            routeServer = r.server; return r.model
        } },
                                   refused: { app.liveRefusal(turns: true) }, turnsCan: { app.caps.loop }, anytime: { [unowned self] in await talk($0, on: routeServer) }, turns: { [unowned self] in await turns() },
                                   told: { [unowned self] in tell($0) })
        // The loop cannot run either: nobody hears or speaks but the model that did not answer.
        if let line, !Task.isCancelled { problem = line; phase = .fault }
    }

    /// The loop until it is cancelled: by End, or by a pick of the other way. An answer on its way stops then, and a waiting question is stopped without answering yes or no.
    private func turns() async {
        await withTaskCancellationHandler { await listen() } onCancel: {
            Task { @MainActor in self.ear?.cancel(); self.hush?(); if self.chat.approval != nil { self.chat.resolve(.stopped) }; self.chat.stop(); self.wake() }
        }
    }

    private func listen() async {
        while !Task.isCancelled {
            // After a call the microphone is closed until somebody wants it again.
            if !muted || note != Self.called {
                do { try await microphone.open(); opened = true } catch { problem = error.told("The microphone is not available."); phase = .fault; return }
            }
            if muted { phase = .idle; await turnedOn(); continue }
            phase = .listening; show()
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
            // Taken when the words end, so that it shows what they are about.
            let seen = await look.take()
            do {
                var instead = false
                let text = try await chat.app.hear(wav) { instead = true }
                guard !text.isEmpty else { look.sent(false); continue }
                guard !Task.isCancelled else { return }
                quiet.word = now()
                if first != nil {
                    if chat.app.speakers.first == .phone { chat.app.settings.phoneSpeaksTold = true }
                    if chat.app.hearers.first == .phone || chat.app.hearers.first == .system { chat.app.settings.phoneHearsTold = true }
                    first = nil
                }
                said = text; caption = ""; problem = nil; tell(nil)
                if instead, !heardInstead { heardInstead = true; tell(Who.heardInstead) }
                await turn(text, look: look.state.camera ? seen : nil)
            } catch {
                look.sent(false)
                guard !Task.isCancelled else { return }
                problem = error.told("Something went wrong. Try again.")
                try? await Task.sleep(for: Self.afterProblem)
            }
        }
    }

    /// One realtime session, until it ends or hands Live over to the loop.
    private func talk(_ m: ServerModel, on server: ModelServer?) async -> RealtimeVoice.End {
        let v = RealtimeVoice(chat: chat, model: m, server: server)
        v.muted = { [unowned self] in muted }
        v.show = .init(phase: { [unowned self] p in phase = p; if p == .speaking { quiet.word = now() } },
                       caption: { [unowned self] in caption = $0 },
                       heard: { [unowned self] in heard($0) }, lost: { [unowned self] in tell($0) }, loads: { [unowned self] in loads = $0 })
        realtime = v; talker = m.named ?? m.id; opened = true; show()
        let end = await v.run()
        realtime = nil; talker = nil; caption = ""; loads = false
        return end
    }
    /// A tap on the circle speaks over the answer: only in a realtime session on an iPhone that cannot hear the person while it speaks.
    var speaksOver: Bool { realtime?.tapToSpeak == true && phase == .speaking && !muted }
    func speakOver() { realtime?.interrupt() }

    /// The camera went on. A model that is not known to read pictures hands Live over to the loop, which sends them to one that does.
    func camera(_ on: Bool) {
        guard on, let v = realtime, !v.sees else { return }
        v.leave(RealtimeVoice.toSee)
    }

    /// Speaks sentence by sentence while the answer is still coming.
    func turn(_ text: String, look seen: Data? = nil) async {
        let name = chat.app.voice, own = chat.app.phone.own
        let language = LanguageSoFar { PhoneVoices.language(of: $0, question: text, own: own) }
        let voice = LiveVoice(chat.app.voiceStreamMaker(language.of) { [unowned self] in if !stepped { stepped = true; tell(Who.steppedIn) } }, words: {
            Speakable.Stream(before: text) { LocalNumbers.of(PhoneVoices.tell($0, own: own), own: own) }
        }, play: { [unowned self] words, sound in
            try await speaker.play(sound, speed: chat.app.settings.speed) {
                self.phase = .speaking; self.caption = words
            }
        }, failed: { [unowned self] in caption = ""; problem = Speech.why($0, voice: name) }, close: { $0.cancel() })
        voice.patient = thinksAloud
        chat.heard = { voice.add($0) }
        chat.unheard = { [unowned self] in
            // Words that nobody heard yet did no harm.
            if !voice.patient { thinksAloud = true; voice.patient = true }
            voice.unsay(); caption = ""; phase = .thinking
        }
        var held = false
        chat.waits = { [unowned self] in held = $0; voice.patient = $0 || thinksAloud; voice.add("") }
        chat.reached = { [look] in look.sent(seen != nil) }
        hush = { voice.stop() }
        chat.submit(text, waits: false, look: seen, spoken: true)
        turns += 1
        await withTaskCancellationHandler {
            await chat.wait()
            chat.heard = nil; chat.unheard = nil; chat.waits = nil; chat.reached = nil
            look.sent(false)
            if let last = chat.entries.last, last.kind == .fault {
                problem = last.text
                // Cut off before it was checked, so it can say that something is done that is not.
                if held { voice.unsay() }
            }
            if chat.onlyCard { caption = Self.inChat; voice.add(Self.inChat) }
            await voice.end()
        } onCancel: { Task { @MainActor in voice.stop() } }
        hush = nil
    }
}
