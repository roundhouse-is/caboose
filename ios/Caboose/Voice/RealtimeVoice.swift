import Foundation
import os

/// Live as one realtime session: the microphone streams to the model while Live is on and not muted, the model answers with its own voice,
/// and its calls go through the gate of the chat. When it cannot open, or drops twice, Live goes on in the loop. See docs/design/realtime-voice.md.
@MainActor final class RealtimeVoice {
    enum End: Equatable { case ended, fallback(String) }
    static let didNotStart = "Talk anytime did not start, so Live goes one at a time."
    static let switched = "Talk anytime stopped, so Live goes one at a time."
    static let toSee = "Live goes one at a time, so it can see."
    /// How long a server may say nothing at all before Live goes on without it. A session goes on at `session.updated`, not after a wait.
    static let opening = Duration.seconds(15)
    /// How many times that a model may take to load: three minutes.
    private static let loadings = 12
    var opening = RealtimeVoice.opening
    /// Whether the server says that the model of the session is not loaded yet, see `RealtimeProbeRules.loads`.
    private func loads() async -> Bool {
        guard let body = try? await app.client(server ?? app.settings.of(.live)).page() else { return false }
        return RealtimeProbeRules.loads(body, model.id)
    }

    struct Show {
        var phase: (LiveModel.Phase) -> Void = { _ in }
        /// The words of the answer so far.
        var caption: (String) -> Void = { _ in }
        /// What the person said.
        var heard: (String) -> Void = { _ in }
        /// Why the last answer did not come, or nil once the next one begins.
        var lost: (String?) -> Void = { _ in }
        /// Whether the server still loads the model of the session.
        var loads: (Bool) -> Void = { _ in }
    }

    let chat: ChatModel, model: ServerModel, server: ModelServer?
    weak var live: LiveModel?
    private var asks: LiveAsk? { live?.cards.asks }
    /// Resumed once what the app said by itself through the sound of the session is out.
    private var told: CheckedContinuation<Bool, Never>?
    private var spoke = false, noises = 0, counted = false
    /// The calls of a session that is gone, whose card still waits. What comes of them is said and kept.
    private var last: Task<[(id: String, output: String)], Never>?
    var show = Show()
    /// Nothing is sent while it is true.
    var muted: () -> Bool = { false }
    var loud: Double { audio.loud }
    private(set) var sees = false

    private let audio: any RealtimeSound
    private var talk: RealtimeTalk?
    private var setup: RealtimeSetup?
    private var socket: RealtimeSocket?
    private var steps: [Step] = []
    /// The person's words of the saved turns, by the turn's key, for words that are written down only after it.
    private var asked: [String: Entry] = [:]
    private var leaving: String?
    /// The session was closed because the server said nothing until the bound.
    private var silent = false
    private let clock = ContinuousClock()
    /// When the last answer ended.
    private var answered = ContinuousClock.now
    /// What goes to the server, in the order it was written.
    /// What goes to the server, in order: the event, and how many seconds of kept sound it has, see `KeptPace`. `behind`: kept sound waits there,
    /// so the server did not get the quiet after it yet.
    private var outbox: AsyncStream<(JSON, Double)>.Continuation?
    @ObservationIgnored private var behind = false

    init(chat: ChatModel, model: ServerModel, server: ModelServer? = nil, audio: (any RealtimeSound)? = nil) {
        self.chat = chat; self.model = model; self.server = server; self.audio = audio ?? RealtimeAudio()
    }

    /// Over the loudspeaker the iPhone may not hear the person over its own answer, see `EchoGuard`, so a tap speaks over it.
    var tapToSpeak: Bool { !audio.headset }
    private var guardian = EchoGuard()
    /// Hears the turns where the server does not, and what the person says during a look-up. A new session starts with new ones.
    private var ear = TurnEar(), hold = HoldEar()
    /// How many look-ups were called off: one that ends later is of an older number.
    private var halted = 0
    private var stoppingWork = false
    /// Set when a Talk-anytime turn finishes so the next direct reply without `ask` starts a new Live rich turn.
    private var turnEnded = false
    /// The tap: the answer stops, the server forgets what was not heard, and the microphone opens.
    func interrupt() {
        guard talk != nil else { return }
        _ = talk?.take(.played(ms: audio.playedMs))
        event("tap")
        apply(talk?.take(.interrupt) ?? [])
        tell()
    }

    /// Cancels running tool work from the Live working row Stop button without ending the session.
    func cancelWork() {
        guard talk != nil else { return }
        halted += 1
        last?.cancel(); last = nil
        chat.stop()
        stoppingWork = true
        apply(talk?.take(.cancelCalls) ?? [])
        stoppingWork = false
        live?.rich.finishStop()
        tell()
    }

    /// Ends the session and moves Live to the loop with this line.
    func leave(_ line: String) { leaving = line; socket?.close() }

    /// Flushes any spoken words in the active session into the chat before Live closes.
    func keepNow() {
        guard var activeTalk = talk else { return }
        talk = nil
        endLog()
        let played = audio.playedMs
        _ = activeTalk.take(.played(ms: played))
        for case .turn(let t) in activeTalk.close() {
            keep(t)
        }
    }

    /// The last of what goes into the chat. An answer waits there until its links are judged, so each turn comes after the one before it.
    private var saving: Task<Void, Never>?
    private func save(_ work: @escaping () async -> Void) {
        let before = saving
        saving = Task { await before?.value; await work() }
    }
    private func keep(_ t: RealtimeTalk.Turn) {
        guard let setup else { return }
        let steps = steps
        save { [self] in
            let e = await chat.realtimeKeep(t, steps: steps, setup)
            if !t.key.isEmpty { asked[t.key] = e }
        }
    }

    /// `stopped`: the server answered no more, each time with an error. It is no refusal to keep.
    private enum Outcome { case ended, refused(RealtimeFault), stopped, dropped, left(String) }

    func run() async -> End {
        guard let first = await chat.realtimeSetup(model, on: server), !Task.isCancelled else { return Task.isCancelled ? .ended : .fallback(Self.didNotStart) }
        setup = first; sees = first.sees
        do { try await audio.open() } catch { return .fallback(Self.didNotStart) }
        let stream = audio.gate.open()
        audio.drained = { [weak self] in if let self { answered = clock.now }; self?.out(); self?.apply(self?.talk?.take(.playedAll) ?? []) ; self?.tell() }
        let sending = Task { [weak self] in for await p in stream { self?.heard(p) } }
        defer { sending.cancel(); audio.gate.close(); audio.close() }
        var reopened = false
        speakHere()
        while true {
            let end = await session()
            await saving?.value
            if asks?.open == true, !Task.isCancelled { audio.close(); await settle()
                guard !Task.isCancelled, (try? await audio.open()) != nil else { return Task.isCancelled ? .ended : .fallback(Self.switched) }
                speakHere()
            }
            switch end {
            case .ended: return .ended
            case .left(let line): return .fallback(line)
            case .refused(let f):
                if !reopened { Refusals.shared.refuse(first.serverURL, model.id, key: first.key, status: f.status ?? 0, code: f.code) }
                return .fallback(reopened ? Self.switched : Self.didNotStart)
            case .stopped: return .fallback(Self.switched)
            case .dropped:
                if reopened || Task.isCancelled { return Task.isCancelled ? .ended : .fallback(Self.switched) }
                reopened = true
                // A new session gets the turns of this one, which are in the chat now.
                guard let again = await chat.realtimeSetup(model, on: server) else { return .fallback(Self.switched) }
                setup = again
            }
        }
    }
    private var app: AppModel { chat.app }

    /// The questions of the cards go through the sound of the session, so that the guard knows them.
    private func speakHere() {
        guard let live, let asks else { return }
        asks.plays = { [weak self] in self?.audio.playing == true }
        asks.say = { [weak self] in await self?.say($0) ?? false }
        asks.aside = { [weak self, unowned live] in let words = await live.cards.answer($0, live: live); _ = await self?.say(words) }
    }
    /// The app says something in the place of the model, see `Effect.say`.
    @ObservationIgnored private var own: Task<Void, Never>?
    private func out() { asks?.sounded(); told?.resume(returning: true); told = nil }
    /// Says `words` with the voice of the iPhone or the server. True when they were heard to their end.
    private func say(_ words: String) async -> Bool {
        show.caption(words)
        let own = app.phone.own, maker = app.voiceMaker({ PhoneVoices.language(of: $0, question: words, own: own) }, steppedIn: {})
        guard let sounds = try? await maker.make(Speakable.of(words)), maker.whole, !Task.isCancelled else { return false }
        var pcm = Data()
        for s in sounds { pcm += Pcm.resample(s.pcm, from: s.rate, to: Double(Realtime.rate)) }
        guard !pcm.isEmpty else { return false }
        return await withTaskCancellationHandler {
            await withCheckedContinuation { c in told?.resume(returning: false); told = c; audio.play(pcm); tell() }
        } onCancel: { Task { @MainActor in self.told?.resume(returning: false); self.told = nil; self.audio.stop() } }
    }
    /// A card outlives its session: until it is answered the iPhone asks and listens by itself, and what came of it is said and kept.
    private func settle() async {
        guard let live, let asks else { return }
        asks.lost()
        asks.plays = { false }
        asks.say = { [unowned live] in await live.say($0) }
        asks.aside = { [unowned live] in let words = await live.cards.answer($0, live: live); _ = await live.say(words) }
        let ear = Task { await live.answers() }
        defer { ear.cancel() }
        asks.back()
        if let results = await last?.value, let said = results.last?.output, !Task.isCancelled {
            let words = ChatModel.aloud(said, steps)
            chat.kept(asked: nil, said: words, steps: steps); steps = []
            _ = await live.say(words)
        }
        last = nil
        await asks.wait { !asks.open }
    }

    private func session() async -> Outcome {
        guard let setup else { return .ended }
        guard ServerKey.fits(setup.key) else { return .refused(RealtimeFault(status: 401, code: "bad_key")) }
        let socket = RealtimeSocket(setup.url, key: setup.key)
        var config = setup.config
        config.interrupt = audio.headset
        self.socket = socket; talk = RealtimeTalk(config); ear = TurnEar(); hold = HoldEar(); gone = GoneEar(); events = 0; steps = []; silent = false; spoke = false; noises = 0; counted = false
        show.phase(.starting)
        let arriving = socket.open()
        let (out, box) = AsyncStream<(JSON, Double)>.makeStream()
        outbox = box
        behind = false
        let writing = Task { [weak self, clock] in
            var pace = KeptPace()
            let begun = clock.now
            for await (j, kept) in out {
                if kept > 0 {
                    let s = pace.wait(kept, at: (clock.now - begun) / .seconds(1))
                    if s > 0 { self?.behind = true; try? await Task.sleep(for: .seconds(s)); self?.behind = false }
                }
                if Task.isCancelled { return }
                try? await socket.send(j)
            }
        }
        let bound = Task { [weak self] in
            // While the server says that it still loads the model, and for one bound after that, it goes on, up to `loadings` bounds: a model that finds no room says so for ever.
            guard let wait = self?.opening, var loading = await self?.loads() else { return }
            if loading, !Task.isCancelled, self?.talk?.ready == false { self?.show.loads(true) }
            for _ in 0..<Self.loadings where !Task.isCancelled {
                try? await Task.sleep(for: wait)
                let before = loading
                loading = await self?.loads() ?? false
                if !before, !loading { break }
            }
            if !Task.isCancelled, let self, talk?.ready == false { silent = true; socket.close() }
        }
        defer {
            // What was answered so far is kept, also when End or back cut it short.
            keepNow(); show.loads(false)
            own?.cancel(); bound.cancel(); box.finish(); writing.cancel(); socket.close(); audio.stop(); self.socket = nil; outbox = nil
        }
        do {
            for try await e in arriving {
                events += 1
                let type = e["type"]?.text
                if type == "input_audio_buffer.speech_started" { _ = talk?.take(.played(ms: audio.playedMs)); _ = talk?.take(.since(clock.now - answered)); _ = talk?.take(.sounding(guardian.sounding)) }
                if type == "response.output_item.added", e["item"]?["type"]?.text == "message" { endLog(); audio.begin(); beginLog() }
                guard let out = talk?.take(.server(e)) else { break }
                if let why = out.lazy.compactMap({ if case .failed(let w) = $0 { w } else { nil } }).first {
                    apply(out)
                    return talk?.lost.isEmpty == false ? .stopped : .refused(RealtimeFault(status: nil, code: why))
                }
                apply(out)
                rules()
                tell()
            }
        } catch let f as RealtimeFault {
            return outcome(f)
        } catch {
            return outcome(RealtimeFault(status: nil, code: "unreachable"))
        }
        if let leaving { return .left(leaving) }
        return outcome(RealtimeFault(status: nil, code: RealtimeProbeRules.closed))
    }
    private func outcome(_ f: RealtimeFault) -> Outcome {
        if Task.isCancelled { return .ended }
        if let leaving { return .left(leaving) }
        return talk?.ready == true ? (silent ? .stopped : .dropped) : .refused(silent ? RealtimeFault(status: nil, code: RealtimeProbeRules.silent) : f)
    }

    private func apply(_ effects: [RealtimeTalk.Effect]) {
        for e in effects {
            switch e {
            case .send(let j): outbox?.yield((j, 0))
            case .ready:
                ear = TurnEar(soft: talk?.own != true)
                if let setup { Refusals.shared.opened(setup.serverURL, model.id, key: setup.key) }
                show.phase(.listening); show.loads(false)
            case .tail:
                // The town may be looked up for a moment. Until then the talk waits for its tail, as on Android.
                Task {
                    let here = await chat.app.townLine(chat: chat.chat?.id, about: chat.about)
                    apply(talk?.take(.tail(Realtime.tail(here: here))) ?? [])
                }
            case .play(let pcm):
                audio.play(pcm)
            case .stop: own?.cancel(); own = nil; audio.stop(); event("stop")
            case .duck(let on): audio.duck(on); event(on ? "duck" : "restore")
            case .calls(let calls): turnEnded = false; last = Task { await run(calls) }
            case .turn(let t):
                answered = clock.now
                endLog()
                keep(t)
                steps = []
                turnEnded = true
            case .reheard(let key, let user):
                save { [self] in if let e = asked[key] { chat.realtimeReheard(e, user) } }
                if talk?.heard.isEmpty != false { show.heard(user) }
            case .failed: break
            case .sound(let pcm): outbox?.yield((Realtime.append(pcm), Double(pcm.count) / Double(Realtime.rate * 2)))
            case .write(let id, let pcm): write(id, pcm)
            case .judge(let of, let person, let answer, let claims): judge(of, person, answer, claims)
            case .weigh(let of, let calls, let pcm): weigh(of, calls, pcm)
            case .say(let words): own?.cancel(); own = Task { [words = ChatModel.aloud(words, steps)] in _ = await say(words) }
            case .wait(let of): Task { [socket] in
                try? await Task.sleep(for: .seconds(Realtime.lostWait))
                guard let socket, self.socket === socket else { return }
                apply(talk?.take(.unanswered(of: of)) ?? [])
                tell()
            }
            case .halt: halted += 1; last?.cancel(); last = nil; if !stoppingWork { live?.rich.supersedeTurn() }; chat.stop()
            }
        }
    }

    /// What the person said, written down by Parakeet where it is the one that hears today: the sound stays on this iPhone.
    private func write(_ id: String, _ pcm: Data) {
        guard app.hearers.first == .phone, let socket else { return }
        let wav = wav(pcm)
        Task {
            guard let words = try? await app.ear.hear(wav), !words.isBlank, self.socket === socket else { return }
            apply(talk?.take(.server(Realtime.written(id, words))) ?? [])
            tell()
        }
    }

    private func wav(_ pcm: Data) -> Data { Wave.wav(Pcm.resample(pcm, from: Double(Realtime.rate), to: Wave.rate), rate: Wave.rate) }

    /// What the person meant with words said during a look-up. Whoever writes them down in Live one at a time does it here too.
    private func weigh(_ of: Int, _ calls: [RealtimeTalk.Call], _ pcm: Data) {
        guard let socket else { return }
        let wav = wav(pcm), asked = calls.compactMap { Realtime.question($0.arguments) }.joined(separator: " ")
        // The sound begins a little before the words.
        let since = clock.now - .milliseconds(pcm.count * 500 / Realtime.rate - TurnEar.leadParts * 40), waits = asks?.open == true
        Task {
            let heard = try? await app.hear(wav, steppedIn: {})
            // While a card waits its words are for the card, and the voice model never gets them.
            if waits || asks?.open == true {
                if let heard, !heard.isBlank { show.heard(heard) }
                asks?.heard(heard ?? "", since: since)
                guard self.socket === socket else { return }
                apply(talk?.take(.weighed(of: of, .nothing)) ?? [])
                return tell()
            }
            guard let said = heard else { return }
            var meant = await chat.liveMeant(asked, said)
            // What was changed already is told, and is what these words are about.
            if meant != .nothing, LiveMore.acts(steps + chat.steps) { meant = .more }
            guard self.socket === socket else { return }
            _ = talk?.take(.played(ms: audio.playedMs))
            apply(talk?.take(.weighed(of: of, meant)) ?? [])
            tell()
        }
    }
    private func word(_ question: String, _ data: String, _ seconds: Double) async -> DecideWord? { await chat.liveWord(question, data, seconds) }

    private func judge(_ of: Int, _ person: String, _ answer: String, _ claims: Bool) {
        guard let socket else { return }
        Task {
            let on = await RealtimeOwes.ask(person, answer, claims: claims) { await app.decide($0, $1, seconds: $2) } word: { await word($0, $1, $2) }
            guard self.socket === socket else { return }
            apply(talk?.take(.owes(of: of, on)) ?? [])
            tell()
        }
    }

    /// One after the other, as a turn of the loop runs them.
    @discardableResult private func run(_ calls: [RealtimeTalk.Call]) async -> [(id: String, output: String)] {
        guard let setup else { return [] }
        let socket = socket
        await saving?.value
        var results: [(id: String, output: String)] = []
        var done = steps
        let before = halted
        for c in calls where halted == before {
            let words = talk?.heard ?? "", asked = words.isBlank ? Realtime.question(c.arguments) ?? "" : words
            if let back = await live?.cards.undoes(asked) { results.append((c.id, back)) } else { results.append((c.id, await chat.realtimeRun(c, setup, &done, heard: words))) }
        }
        guard halted == before else { return [] }
        steps = done
        // Its session is gone: a new one knows nothing of these calls.
        guard !Task.isCancelled, self.socket === socket else { return results }
        last = nil
        apply(talk?.take(.results(results)) ?? [])
        tell()
        return []
    }

    /// How many seconds an answer that is ready waits for the end of what is said.
    @ObservationIgnored private var waited = 0.0
    @ObservationIgnored private var gone = GoneEar()
    /// How many events the server of this session sent.
    @ObservationIgnored private var events = 0
    /// The microphone's parts go out in order, as `EchoGuard` lets them, and none while muted.
    private func heard(_ pcm: Data) {
        guard talk?.ready == true else { return }
        let db = EchoGuard.db(pcm), go = guardian.hear(pcm, mic: db, out: audio.outDb, headset: audio.headset)
        let sig = guardian.signal()
        let quiet = muted(), heard = quiet ? ear.mute() : ear.hear(go, db: db, whose: guardian.whose, sig: sig)
        waited = talk?.ripe == true ? waited + 0.04 : 0
        if waited > Realtime.patience { waited = 0; apply(talk?.take(.enough) ?? []); tell() }
        let kept = talk?.own == true || hold.keeps(heard, holds: talk?.holds == true, stirs: ear.stirs)
        // The server heard words begin, and gets no sound now that these stay here or the person muted: it finds the end only in quiet, and
        // until then the answer waits.
        if talk?.listens == true, kept || quiet { outbox?.yield((Realtime.append(Data(count: pcm.count)), 0)) }
        if gone.hear(listens: talk?.listens == true, events: events, quiet: !behind && (kept || quiet || !go.isEmpty && heard.isEmpty && !ear.stirs)) { silent = true; socket?.close() }
        if kept {
            // The guard's word goes first: it stops the answer that the person speaks over.
            if !quiet, let sig { signal(sig) }
            for h in heard {
                switch h {
                case .start: _ = talk?.take(.played(ms: audio.playedMs)); apply(talk?.take(.spoke) ?? [])
                case .sound(let p): apply(talk?.take(.sound(p)) ?? [])
                case .end(let real): apply(talk?.take(.ended(real: real)) ?? [])
                }
            }
            if !heard.isEmpty { tell() }
            return
        }
        guard !quiet else { return }
        // The voice goes out before the stop it starts: the server has the person's first syllables before the cancel.
        for p in go { outbox?.yield((Realtime.append(p), 0)) }
        if let sig { signal(sig) }
    }
    private func signal(_ sig: EchoGuard.Sig) {
        guard talk != nil else { return }
        switch sig {
        case .open: apply(talk?.take(.loud) ?? [])
        case .confirm: _ = talk?.take(.played(ms: audio.playedMs)); apply(talk?.take(.confirmed) ?? [])
        case .close: apply(talk?.take(.quiet) ?? [])
        }
        rules()
        tell()
    }

    // One line per answer in debug builds, in the log under the category `realtime`: what the guard measured and did, when the answer was
    // turned down, up or stopped, and the echo rule's scores. Numbers only, never words or sound.
    private var logOpen = false, logEvents: [String] = [], logRules: [String] = []
    private func beginLog() {
        #if DEBUG
        guardian.begin(); logEvents = []; logRules = []; logOpen = true
        #endif
    }
    private func event(_ what: String) {
        #if DEBUG
        if logOpen { logEvents.append("\(what)@\(guardian.note.ms)") }
        #endif
    }
    /// The echo rule may judge words after their answer ended: then they get a line of their own.
    private func rules() {
        #if DEBUG
        guard let n = talk?.notes(), !n.isEmpty else { return }
        if logOpen { logRules += n } else { Self.log.debug("late rule=\(n.joined(separator: ";"), privacy: .public)") }
        #endif
    }
    private func endLog() {
        #if DEBUG
        guard logOpen else { return }
        logOpen = false
        logRules += talk?.notes() ?? []
        let line = "answer \(guardian.numbers()) events=\(logEvents.isEmpty ? "-" : logEvents.joined(separator: ",")) rule=\(logRules.isEmpty ? "-" : logRules.joined(separator: ";"))"
        Self.log.debug("\(line, privacy: .public)")
        #endif
    }
    private static let log = Logger(subsystem: "is.roundhouse.caboose", category: "realtime")

    /// Why the last answer did not come.
    private(set) var lost: String?
    private func tell() {
        guard let talk else { return }
        if talk.speaks != spoke {
            spoke = talk.speaks
            if spoke { counted = asks?.open == true; if counted { asks?.began() } } else if counted, talk.noises > noises { asks?.nothing() }
        }
        noises = talk.noises
        let line = RealtimeProbeRules.lostLine(talk.lost)
        if line != lost { lost = line; show.lost(line) }
        if turnEnded, talk.answering, !talk.asking {
            turnEnded = false
            live?.rich.beginTurn()
        }
        // The question of a card and the answer to it stay to be read until the card is answered.
        if asks?.open != true { show.heard(talk.question); show.caption(spoken(talk.said)) }
        show.phase(audio.playing ? .speaking : asks?.open == true && talk.ready ? .listening : talk.answering || talk.asking ? .thinking : talk.ready ? .listening : .starting)
    }
}
