import AVFoundation
import NaturalLanguage

/// Speech as 16-bit mono PCM, from the server or from the iPhone, so that everything behind it is the same for both.
typealias Sound = (pcm: Data, rate: Double)

/// A voice that is on the iPhone. `tag` is its language and region, `usual` marks the one that reads until the person picks another.
nonisolated struct LocalVoice: Equatable {
    let id: String, tag: String, name: String
    var usual = false
    /// More is better, such as a premium voice that the person has loaded.
    var quality = 0
    var language: String { PhoneVoices.language(tag) }
}

/// Which voice of the iPhone reads a text. The rules of `PhoneVoices` on Android. `own` are the languages of the iPhone, its first one first.
nonisolated enum PhoneVoices {
    static func language(_ tag: String) -> String { Locale.Language(identifier: tag).languageCode?.identifier ?? tag }
    static func region(_ tag: String) -> String { Locale(identifier: tag).region?.identifier ?? "" }
    /// What people call a language.
    static func name(_ language: String) -> String { english.localizedString(forLanguageCode: language) ?? language }
    private static let english = Locale(identifier: "en")

    /// The languages that have a voice, those of the iPhone first.
    static func languages(_ all: [LocalVoice], own: [String]) -> [String] {
        let mine = own.map(language)
        return Set(all.map(\.language)).sorted { (mine.firstIndex(of: $0) ?? mine.count, name($0)) < (mine.firstIndex(of: $1) ?? mine.count, name($1)) }
    }
    /// The voices of one language in the order to show them: the region of the iPhone, then the usual one.
    static func of(_ all: [LocalVoice], _ language: String, own: [String]) -> [LocalVoice] {
        let mine = own.filter { self.language($0) == language }.map(region)
        func place(_ v: LocalVoice) -> (Int, String, Int, String) { (mine.firstIndex(of: region(v.tag)) ?? mine.count, v.tag, v.usual ? 0 : 1, v.name) }
        return all.filter { $0.language == language }.sorted { place($0) < place($1) }
    }
    /// The voice for a text in `language`, or nil when the iPhone has none for it. `chosen` is by language. Without a known language it is that
    /// of the iPhone.
    static func pick(_ all: [LocalVoice], _ language: String?, own: [String], chosen: [String: String]) -> LocalVoice? {
        guard let language = language ?? languages(all, own: own).first else { return nil }
        let there = of(all, language, own: own)
        return there.first { $0.id == chosen[language] } ?? there.first(where: \.usual) ?? there.first
    }
    /// Marks the usual voices: those in `engines`, which iOS takes by itself, or one of the same language and region that is better.
    static func usual(_ all: [LocalVoice], engines: Set<String>) -> [LocalVoice] {
        let best = Set(all.filter { engines.contains($0.id) }.map { e in all.filter { $0.tag == e.tag && $0.quality > e.quality }.max { $0.quality < $1.quality }?.id ?? e.id })
        return all.map { var v = $0; v.usual = best.contains(v.id); return v }
    }
    /// The region of a voice, where the voices of its language differ in it.
    static func about(_ v: LocalVoice, among all: [LocalVoice]) -> String? {
        Set(all.map { region($0.tag) }).count > 1 ? english.localizedString(forRegionCode: region(v.tag)) : nil
    }

    static let failed = ToolFault("This iPhone could not read it aloud. Try again.")
    static let stalled = ToolFault("The voice of this iPhone did not answer in time. Try again.")
    static func missing(_ language: String?) -> ToolFault { ToolFault("This iPhone has no \(language.map { name($0) + " " } ?? "")voice.") }
    /// A sentence to try a voice with. The name of the language and the date are words that iOS has in every language.
    static func sample(_ tag: String) -> String {
        if language(tag) == "en" { return "Hello. This is how your answers will sound." }
        let l = Locale(identifier: tag)
        return "\(l.localizedString(forLanguageCode: language(tag)) ?? ""). \(Date.now.formatted(.dateTime.weekday(.wide).day().month(.wide).year().locale(l)))."
    }

    // MARK: The language of a text

    /// The language of `answer`. Few words can be too few to tell, and then the question helps.
    static func language(of answer: String, question: String, own: [String]) -> String? { tell(answer, own: own) ?? tell("\(question) \(answer)", own: own) }
    /// Nil when iOS cannot tell it well enough. The languages of the iPhone are only a hint.
    static func tell(_ text: String, own: [String]) -> String? {
        let r = NLLanguageRecognizer()
        r.processString(String(text.prefix(2_000)))
        guard let (found, sure) = r.languageHypotheses(withMaximum: 1).first, found != .undetermined else { return nil }
        let language = language(found.rawValue)
        return sure >= 0.7 || sure >= 0.4 && own.map(Self.language).contains(language) ? language : nil
    }
}

/// The language of an answer that comes in pieces. All that was said so far tells it better than one sentence, and it stays as it was when
/// nobody can tell.
final class LanguageSoFar {
    private let tell: (String) -> String?
    private var heard = "", last: String?
    init(_ tell: @escaping (String) -> String?) { self.tell = tell }
    func of(_ piece: String) -> String? {
        if heard.count < 600 { heard += piece + " "; last = tell(heard) ?? last }
        return last
    }
}

/// How long the engine of iOS may stay silent. It can stall: on the simulator of a busy GitHub Mac the list of voices came after 170 s, and
/// Read aloud or a spoken answer that waits for it would hang. What has not come in time counts as a failure, so the server's voice
/// steps in or the fault is told.
nonisolated struct EnginePatience: Equatable, Sendable {
    /// Seconds for the list of voices, which iOS reads from its files the first time.
    var list = 20.0
    /// Seconds of silence before the first piece of speech and between two: at least `least`, for a voice to load, and `perCharacter` of
    /// the text, for a voice that makes all of it before it gives the first piece. A phone makes speech many times faster than the 15
    /// characters a second that it is spoken at.
    var least = 20.0, perCharacter = 0.05
    func quiet(_ text: String) -> Double { max(least, Double(text.count) * perCharacter) }
}

/// The voices of the iPhone. iOS names only those that are on it, so what they read does not leave the phone. A test puts its own here.
@Observable final class PhoneVoice {
    /// Nil until iOS answered.
    private(set) var voices: [LocalVoice]?
    /// Until iOS answered nothing is hidden, as with the list of a server.
    var ready: Bool { voices?.isEmpty != true }
    @ObservationIgnored var own = Locale.preferredLanguages
    @ObservationIgnored var patience = EnginePatience()
    @ObservationIgnored var installed: @Sendable () async -> [LocalVoice] = { await Mouth.voices() }
    /// Speech for a text. It calls `moved` with each piece that the engine gives.
    @ObservationIgnored var make: (String, LocalVoice, _ moved: @escaping @Sendable () -> Void) async throws -> Sound = { try await Mouth.say($0, $1, moved: $2) }
    /// The list that iOS is reading. One that stalls is not asked for again, and comes when it comes.
    @ObservationIgnored private var listing: Task<Void, Never>?

    /// The person can add and delete voices in the settings of the iPhone.
    func look() async {
        own = Locale.preferredLanguages
        let reading = listing ?? Task {
            let now = await installed()
            if now != voices { voices = now }
            listing = nil
        }
        listing = reading
        _ = try? await Patience.wait(quiet: patience.list) { _ in await reading.value }
    }
    func speak(_ text: String, language: String?, chosen: [String: String]) async throws -> Sound {
        if voices == nil { await look() }
        guard let voices else { throw PhoneVoices.stalled }
        guard let v = PhoneVoices.pick(voices, language, own: own, chosen: chosen) else { throw PhoneVoices.missing(language) }
        return try await say(text, v)
    }
    /// Throws `PhoneVoices.stalled` when the engine is silent for longer than `patience` allows.
    func say(_ text: String, _ v: LocalVoice) async throws -> Sound {
        let make = make
        return try await Patience.wait(quiet: patience.quiet(text)) { moved in try await make(text, v, moved) }
    }
}

/// Waiting for a call into iOS that can stall.
enum Patience {
    /// What `work` gives, while it calls `moved` at least every `quiet` seconds, else `PhoneVoices.stalled`. A call into iOS that hangs
    /// cannot be stopped, so work that stalls is cancelled and left behind, and a stop of the caller does not wait for it either.
    static func wait<T: Sendable>(quiet: Double, _ work: @escaping (@escaping @Sendable () -> Void) async throws -> T) async throws -> T {
        let watch = Watch<T>(quiet: .seconds(quiet))
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                guard watch.wait(c) else { return }
                watch.held(Task { do { watch.give(.success(try await work { watch.moved() })) } catch { watch.give(.failure(error)) } })
                watch.held(Task.detached {
                    while let until = watch.until() { try? await Task.sleep(until: until, clock: .continuous) }
                    watch.give(.failure(PhoneVoices.stalled))
                })
            }
        } onCancel: { watch.give(.failure(CancellationError())) }
    }
}

/// The first of an answer, a stall and a stop.
private nonisolated final class Watch<T: Sendable>: @unchecked Sendable {
    private let lock = NSLock(), quiet: Duration
    private var waiting: CheckedContinuation<T, Error>?, early: Result<T, Error>?, done = false, last = ContinuousClock.now, tasks: [Task<Void, Never>] = []
    init(quiet: Duration) { self.quiet = quiet }

    /// The work and the clock, which end with the first.
    func held(_ t: Task<Void, Never>) { if lock.withLock({ tasks.append(t); return done }) { t.cancel() } }
    /// False when it ended before it was waited for.
    func wait(_ c: CheckedContinuation<T, Error>) -> Bool {
        guard let r = lock.withLock({ () -> Result<T, Error>? in if early == nil { waiting = c }; return early }) else { return true }
        c.resume(with: r)
        return false
    }
    func moved() { lock.withLock { last = .now } }
    /// When the work stalls, or nil when it did or has ended.
    func until() -> ContinuousClock.Instant? { lock.withLock { let at = last + quiet; return done || at <= .now ? nil : at } }
    func give(_ r: Result<T, Error>) {
        let (c, ended) = lock.withLock { () -> (CheckedContinuation<T, Error>?, [Task<Void, Never>]) in
            if done { return (nil, []) }
            done = true
            if waiting == nil { early = r }
            defer { waiting = nil }
            return (waiting, tasks)
        }
        for t in ended { t.cancel() }
        c?.resume(with: r)
    }
}

/// The speech engine of iOS. Its calls that can block leave from a queue of their own, in order, so that one that stalls holds neither the
/// main thread nor those of Swift.
private nonisolated enum Mouth {
    // Without a quality of service the list of voices took 52 s on a simulator, and 0.1 s with this one.
    private static let queue = DispatchQueue(label: "is.roundhouse.caboose.speech", qos: .userInitiated)

    /// Reading the list takes a moment the first time.
    static func voices() async -> [LocalVoice] {
        await withCheckedContinuation { c in
            queue.async {
                // The joke voices sing or whisper.
                let all = AVSpeechSynthesisVoice.speechVoices().filter { !$0.voiceTraits.contains(.isNoveltyVoice) }
                let engines = Set(Set(all.map(\.language)).compactMap { AVSpeechSynthesisVoice(language: $0)?.identifier })
                c.resume(returning: PhoneVoices.usual(all.map { LocalVoice(id: $0.identifier, tag: $0.language, name: $0.name, quality: $0.quality.rawValue) }, engines: engines))
            }
        }
    }

    @concurrent static func say(_ text: String, _ voice: LocalVoice, moved: @escaping @Sendable () -> Void) async throws -> Sound {
        let (pieces, sink) = AsyncThrowingStream<Sound, any Error>.makeStream()
        let engine = Engine()
        queue.async {
            guard let v = AVSpeechSynthesisVoice(identifier: voice.id) else { sink.finish(throwing: PhoneVoices.failed); return }
            let words = AVSpeechUtterance(string: text)
            words.voice = v
            let held = AVSpeechSynthesizer()
            engine.held = held
            held.write(words) { b in
                moved()
                // An empty one is the end.
                if let b = b as? AVAudioPCMBuffer, b.frameLength > 0 { sink.yield((Wave.mono(b), b.format.sampleRate)) } else { sink.finish() }
            }
        }
        defer { queue.async { engine.held?.stopSpeaking(at: .immediate) } }
        var pcm = Data(), rate = 0.0
        for try await p in pieces { pcm.append(p.pcm); rate = p.rate }
        try Task.checkCancellation()
        if pcm.isEmpty { throw PhoneVoices.failed }
        return (pcm, rate)
    }
}

/// An engine that is only made and used on the queue of `Mouth`, and lives until it was stopped there.
private nonisolated final class Engine: @unchecked Sendable {
    var held: AVSpeechSynthesizer?
}
