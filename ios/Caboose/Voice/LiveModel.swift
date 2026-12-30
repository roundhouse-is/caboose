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
        case closeViewer
        case endTalk
    }
    struct State: Equatable {
        var waySheetOpen: Bool = false
        var voiceSheetOpen: Bool = false
        var lookSheetOpen: Bool = false
        var viewerOpen: Bool = false
    }
    static func decide(_ state: State) -> Action {
        if state.waySheetOpen { return .closeWaySheet }
        if state.voiceSheetOpen { return .closeVoiceSheet }
        if state.lookSheetOpen { return .closeLookSheet }
        if state.viewerOpen { return .closeViewer }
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
    /// What became of an Undo by a tap. It stands in the place of the answer, which says what was true before, until somebody says something new.
    private(set) var tookBack: String?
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
    /// What asks in this talk and what was done.
    let cards: LiveCards
    /// Working row, generated image cards and result rows in this talk.
    let rich: LiveRichState
    let look: LookSession
    /// The first line: which chat the words go to. It stays as it was when Live began.
    let into: String
    nonisolated static let silent = "Live ended after 5 minutes without a word.", called = "Live stopped for a call. Tap the microphone to go on.", inChat = "I put it in the chat."
    /// The server still loads the model of the session.
    private var loads = false
    /// What Live waits for, until the answer begins. Nil when that is nothing worth telling.
    var waits: String? {
        if loads { return LiveText.loadsVoice }
        guard phase == .thinking, chat.busy, chat.streaming.isEmpty, chat.approval == nil, !cards.asks.open else { return nil }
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
    /// Words said while others were worked on.
    @ObservationIgnored private lazy var more = LiveMore(meant: { [unowned self] in await chat.liveMeant($0, $1) }, acted: { [unowned self] in LiveMore.acts(chat.steps + (chat.finished == before ? [] : chat.entries.last?.steps ?? [])) })
    /// How many turns the chat had finished when this one began.
    @ObservationIgnored private var before = 0
    /// The model wrote its thinking as an answer once, so the voice waits for the whole answer from then on.
    private var thinksAloud = false
    /// What is heard now, the person or Caboose: the root mean square of the sound, 1 for full scale.
    var loud: Double { realtime?.loud ?? speaker.loud ?? microphone.level }

    init(_ chat: ChatModel, origin: LiveOrigin = .chat, look: LookSession = LookSession(), speaker: Speaker = Speaker(), rich: LiveRichState? = nil, now: @escaping () -> Date = { .now }) {
        self.speaker = speaker; self.chat = chat; cards = LiveCards(chat); self.origin = origin; self.look = look; self.now = now
        self.rich = rich ?? LiveRichState(nowMs: { now().ms })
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
        if on { ear?.cancel() } else { if note == Self.called { note = nil; cards.asks.back() }; wake() }
        cards.asks.wake()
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
        if words != said { tookBack = nil }
        said = words; quiet.word = now(); tell(realtime?.lost)
    }
    /// Undo on a card.
    func undo(_ id: String) async { if let words = await cards.undo(id) { tookBack = words; AccessibilityNotification.Announcement(words).post() } }
    /// Another line under the circle, or none. What stopped for a call stands until the person goes on.
    private func tell(_ line: String?) { if !muted || note != Self.called { note = line } }
    /// A call took the microphone. iOS gives no word about its end that can be relied on, so a person goes on.
    func interrupted() {
        guard !over, phase != .fault else { return }
        // What is said now is for somebody else. A card that waits stays, and is asked again.
        cards.asks.lost()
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
        rich.reconcile(now: t.ms)
        // An answer on its way is no silence. A question that waits for an OK is.
        if chat.busy && chat.approval == nil || phase == .speaking { quiet.word = t }
        if quiet.over(t) { finish(Self.silent) } else { show() }
    }

    /// Cancels the current turn's long work from the working row Stop button without ending Live.
    func stopWork() {
        rich.requestStop { [weak self] in
            guard let self else { return }
            if let realtime = self.realtime {
                realtime.cancelWork()
            } else {
                self.hush?()
                self.chat.stop()
            }
        }
    }

    func refreshRichFiles() {
        let removed = Set(chat.removal.things.compactMap { thing -> UUID? in
            if case .picture(let e) = thing { return e.id }
            return nil
        })
        let media = chat.store.media
        rich.refreshFiles(exists: { FileManager.default.fileExists(atPath: media.appending(path: $0).path) }, removed: removed)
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
        realtime?.keepNow(); cards.end(); rich.clear()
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
        more.clear()
        while !Task.isCancelled {
            // After a call the microphone is closed until somebody wants it again.
            if !muted || note != Self.called {
                do { try await microphone.open(); opened = true } catch { problem = error.told("The microphone is not available."); phase = .fault; return }
            }
            if muted, !more.waits { phase = .idle; await turnedOn(); continue }
            phase = .listening; show()
            // What was said while other words were worked on comes first.
            if let next = more.takeNext() {
                phase = .thinking
                let seen = await look.take()
                await order(next, look: look.state.camera ? seen : nil); continue
            }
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
            await order(wav: wav, look: look.state.camera ? seen : nil)
        }
    }

    /// One order of the person, with what they still say while it is written down and worked on. `next`: it is written down already.
    private func order(_ next: String? = nil, wav: Data? = nil, look seen: Data?) async {
        // It hears the answers to cards, and what is still said: somebody who goes on after a pause is heard from the first word.
        let listening = Task { await answers(more) }
        defer { listening.cancel() }
        await more.run({
            var text = next ?? ""
            if let wav { text = await written(wav) }
            if text.isEmpty { look.sent(false) } else { said = text; caption = ""; tookBack = nil; problem = nil }
            return text
        }, stop: { [unowned self] in hush?(); chat.stop() }) { words, again in
            if again { said = words; caption = "" } else if let back = await cards.undoes(words) {
                look.sent(false); chat.kept(asked: words, said: back, steps: []); turns += 1
                await more.sounds(); cards.asks.wake()
                _ = await say(back); return
            }
            await turn(words, look: seen, again: again)
        }
    }
    private func written(_ wav: Data) async -> String {
        do {
            var instead = false
            let text = try await chat.app.hear(wav) { instead = true }
            guard !text.isEmpty, !Task.isCancelled else { return "" }
            quiet.word = now()
            if first != nil {
                if chat.app.speakers.first == .phone { chat.app.settings.phoneSpeaksTold = true }
                if chat.app.hearers.first == .phone || chat.app.hearers.first == .system { chat.app.settings.phoneHearsTold = true }
                first = nil
            }
            tell(nil)
            if instead, !heardInstead { heardInstead = true; tell(Who.heardInstead) }
            return text
        } catch {
            guard !Task.isCancelled else { return "" }
            problem = error.told("Something went wrong. Try again.")
            try? await Task.sleep(for: Self.afterProblem)
            return ""
        }
    }

    /// Says `words` of the app itself, and returns true when they were heard to their end.
    func say(_ words: String) async -> Bool {
        let name = chat.app.voice, own = chat.app.phone.own
        var fault = false
        let maker = chat.app.voiceStreamMaker({ PhoneVoices.language(of: $0, question: words, own: own) }) { [unowned self] in if !stepped { stepped = true; tell(Who.steppedIn) } }
        let voice = LiveVoice(maker, words: { Speakable.Stream(before: words) { LocalNumbers.of(PhoneVoices.tell($0, own: own), own: own) } }, play: { [unowned self] shown, sound in
            try await alone { try await self.speaker.play(sound, speed: self.chat.app.settings.speed) { self.phase = .speaking; self.caption = shown } }
        }, failed: { [unowned self] in fault = true; problem = Speech.why($0, voice: name) }, close: { $0.cancel() })
        caption = words; tookBack = nil
        voice.add(words)
        await withTaskCancellationHandler { await voice.end() } onCancel: { Task { @MainActor in voice.stop() } }
        if phase == .speaking { phase = cards.asks.open ? .listening : .thinking }
        return !fault && maker.whole && !Task.isCancelled
    }
    /// One voice at a time: an answer to something else can still be spoken when a tap lets the first one go on.
    @ObservationIgnored private var speaking: Task<Void, Error>?
    private func alone(_ play: @escaping @MainActor () async throws -> Void) async throws {
        let before = speaking, mine = Task {
            _ = await before?.result
            try Task.checkCancellation()
            // The cards hear when it ended, whoever spoke: words that began before that may be the app's own.
            defer { cards.asks.sounded() }
            try await play()
        }
        speaking = mine
        try await withTaskCancellationHandler { try await mine.value } onCancel: { mine.cancel() }
    }

    /// Listens while a card waits, and gives what it hears to the card first. There is no echo cancelling here, so it never listens while the
    /// app itself speaks. Runs until it is cancelled. `more`: it listens until the answer sounds too, and gets what is for no card.
    func answers(_ more: LiveMore? = nil) async {
        let asks = cards.asks
        // In the order in which they were said, while the next words are already recorded.
        var order: Task<Void, Never>?
        while !Task.isCancelled {
            let on = { asks.open || more?.sounded == false }
            await asks.wait { on() && (asks.open || more?.closed != true) && !asks.sounding && !self.muted }
            guard !Task.isCancelled else { return }
            do { try await microphone.open() } catch { problem = error.told("The microphone is not available."); return }
            if asks.open { phase = .listening }
            var since: ContinuousClock.Instant?, card = false
            let hearing = Task { try await microphone.hear { since = .now; more?.began(); card = asks.open; if card { asks.began() } } enough: { more?.closed == true && !asks.open } }
            ear = hearing
            // The microphone shuts as soon as the app speaks, the card is answered or somebody mutes it.
            let shut = Task { await asks.wait { !on() || asks.sounding || self.muted }; if !Task.isCancelled { hearing.cancel() } }
            let wav = try? await withTaskCancellationHandler { try await hearing.value } onCancel: { hearing.cancel() }
            shut.cancel()
            guard let wav, let start = since, !muted else { if let since { if card { asks.heard("", since: since) }; await more?.heard("") }; continue }
            quiet.word = now()
            let before = order
            order = Task {
                await before?.value
                var words = ""
                do { words = try await chat.app.hear(wav) {} } catch { problem = error.told("Something went wrong. Try again.") }
                if !words.isBlank { problem = nil; said = words; tookBack = nil }
                // The card may have been answered since, by the first of these words or by a tap.
                let open = asks.open
                if open, !card { asks.began() }
                if open || more == nil { asks.heard(words, since: start) } else if card { asks.heard("", since: start) }
                await more?.heard(open ? "" : words)
            }
        }
    }

    /// One realtime session, until it ends or hands Live over to the loop.
    private func talk(_ m: ServerModel, on server: ModelServer?) async -> RealtimeVoice.End {
        let v = RealtimeVoice(chat: chat, model: m, server: server)
        v.live = self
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
    func turn(_ text: String, look seen: Data? = nil, again: Bool = false) async {
        let name = chat.app.voice, own = chat.app.phone.own
        let language = LanguageSoFar { PhoneVoices.language(of: $0, question: text, own: own) }
        let voice = LiveVoice(chat.app.voiceStreamMaker(language.of) { [unowned self] in if !stepped { stepped = true; tell(Who.steppedIn) } }, words: {
            Speakable.Stream(before: text) { LocalNumbers.of(PhoneVoices.tell($0, own: own), own: own) }
        }, play: { [unowned self] words, sound in
            // Not into the middle of what the person says.
            if cards.asks.open { await more.pause() } else { await more.sounds(); cards.asks.wake() }
            try Task.checkCancellation()
            try await alone { try await self.speaker.play(sound, speed: self.chat.app.settings.speed) { self.phase = .speaking; self.caption = words } }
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
        let asks = cards.asks
        asks.plays = { [unowned self] in speaker.playing }
        // The question comes after what is said already, not in the middle of it.
        asks.say = { [unowned self] in await voice.drain(); return await say($0) }
        asks.aside = { [unowned self] in let words = await cards.answer($0, live: self); _ = await say(words) }
        before = chat.finished
        if again { chat.again(text, look: seen) } else { chat.submit(text, waits: false, look: seen, spoken: true); turns += 1 }
        // Only track cancellation against rich turns when this Live session owns the chat turn counter.
        let richTurn = chat.talking === self ? chat.richTurn : nil
        await withTaskCancellationHandler {
            await chat.wait()
            chat.heard = nil; chat.unheard = nil; chat.waits = nil; chat.reached = nil
            look.sent(false)
            if let richTurn, rich.isCancelled(richTurn) {
                voice.stop()
                rich.finishStop()
                return
            }
            // It begins again with more words, and nobody heard the start.
            if more.joins { return voice.stop() }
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
