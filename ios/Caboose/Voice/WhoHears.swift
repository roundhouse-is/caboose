import Foundation

/// Whether the iPhone can write down what is said: not at all, after a download, or now.
nonisolated enum EarCan { case no, load, hear }

nonisolated extension Who {
    /// Who begins to listen, and then who hears the same recording when that one fails. Whoever picked the iPhone did it for a voice that
    /// stays there, so the server is not asked then. Parakeet is used where it fits; where it does not, the system recognizer steps in
    /// when the iPhone has one.
    static func hears(server: Bool, phone: Bool, fits: Bool = true, system: Bool = false, chosen: Bool, down: Bool) -> [Who] {
        let hearer: Who? = fits ? (phone ? .phone : nil) : (system ? .system : nil)
        if let hearer, chosen || down { return [hearer] }
        return (server ? [.server] : []) + (hearer.map { [$0] } ?? [])
    }
    /// Said in Live until the first words of the first talk in which the iPhone has a part.
    /// `anytime`: one model hears, answers and speaks, so the iPhone has none.
    static func live(hears: Who?, speaks: Who?, anytime: Bool = false) -> String? {
        if anytime { return nil }
        return switch (hears, speaks) {
        case (.system, .phone): "\(SystemEar.name) listens. This iPhone speaks. Your server answers."
        case (.system, _): "\(SystemEar.name) listens. Your server answers and speaks."
        case (.phone, .phone): "This iPhone listens and speaks. Your server answers."
        case (.phone, _): "This iPhone listens. Your server answers and speaks."
        case (_, .phone): "Your server listens and answers. This iPhone speaks."
        default: nil
        }
    }
    static let heardInstead = "Your server did not hear this. This iPhone listens for now."

    private static let isoLanguages = Set(Locale.LanguageCode.isoLanguageCodes.map(\.identifier).filter { $0.count == 2 })

    /// OpenAI-compatible ISO-639-1 language hint for server STT: configured language, else the iPhone's preferred language, else nil (omit field).
    static func language(_ setting: String, phone: String? = Locale.preferredLanguages.first) -> String? {
        let own = setting.trimmingCharacters(in: .whitespacesAndNewlines)
        return primaryLanguage(own.isEmpty ? phone ?? "" : own)
    }

    /// Normalizes a language tag to a lowercase ISO-639-1 primary code, or nil when unknown.
    static func primaryLanguage(_ raw: String) -> String? {
        let bare = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            .split(whereSeparator: { $0 == "-" || $0 == "_" }).first.map(String.init) ?? ""
        let code = switch bare { case "iw": "he"; case "in": "id"; case "ji": "yi"; default: bare }
        guard code.count == 2, code.allSatisfy({ ("a"..."z").contains($0) }), isoLanguages.contains(code) else { return nil }
        return code
    }

    /// The answer of the first one that has one. `fell` gets the fault of the one before it, and when all fail the first fault is told.
    @MainActor static func first<T>(_ order: [Who], fell: (Error) -> Void, ask: (Who) async throws -> T) async throws -> T {
        var fault: Error?
        for w in order {
            do {
                let a = try await ask(w)
                if let fault { fell(fault) }
                return a
            } catch {
                if error is CancellationError || Task.isCancelled { throw CancellationError() }
                fault = fault ?? error
            }
        }
        throw fault ?? ToolFault("Neither your server nor this iPhone can listen.")
    }
}

extension AppModel {
    var hearers: [Who] { Who.hears(server: caps.hear, phone: ear.ready, fits: ear.can != .no, system: ear.attached && SystemEar.available, chosen: settings.phoneHears, down: link(of: .hear) == .down) }

    /// Lets the iPhone listen by itself, once at the start of the app.
    func hearing() {
        var model = EarModel.parakeet, memory = ProcessInfo.processInfo.physicalMemory, unfit = false
        #if DEBUG
        model = Debug.ear ?? model
        memory = Debug.earMemory ?? memory
        unfit = Debug.forceEarUnfit
        #endif
        ear.attach(store.home.appending(path: "ear"), model: model, memory: memory, forceUnfit: unfit) {
            let c = URLSessionConfiguration.background(withIdentifier: "is.roundhouse.caboose.ear")
            c.sessionSendsLaunchEvents = false
            return c
        }
    }

    /// The words of a WAV recording. `steppedIn` hears that the server failed and the iPhone did it.
    func hear(_ wav: Data, steppedIn: () -> Void) async throws -> String {
        let language = Who.language(settings.language)
        return try await Who.first(hearers, fell: { e in
            if let e = e as? ServerError, e.kind != .refused { Task { await self.refresh(self.settings.of(.hear), quiet: true) } }
            steppedIn()
        }) { w in
            switch w {
            case .server: try await client(.hear).transcribe(wav: wav, model: model(.hear), language: language)
            case .phone: try await ear.hear(wav)
            case .system: try await SystemEar.hear(wav)
            }
        }
    }
}

/// Whether an iPhone is up to it.
nonisolated enum EarFit {
    static let memory = "This iPhone has too little memory to listen by itself. That needs 6 GB. Use a server that can listen."
    /// An iPhone with 6 GB reports a little less. iOS ends an app on one with 4 GB at about 2.1 GB, and the model alone takes 1.3.
    static func why(memory n: UInt64) -> String? { n < 5_200_000_000 ? memory : nil }
}

/// Cuts a long recording, because the memory it takes to hear one grows with its length.
nonisolated enum EarCut {
    static let rate = 16_000, most = 30 * rate
    private static let least = 15 * rate, quiet = rate * 3 / 10, step = rate / 20

    /// Parts of at most `most` samples that follow each other, cut in the middle of the quietest moment.
    static func parts(_ pcm: [Int16]) -> [Range<Int>] {
        var all: [Range<Int>] = [], at = 0
        while pcm.count - at > most { let to = still(pcm, at + least, at + most); all.append(at..<to); at = to }
        return at < pcm.count ? all + [at..<pcm.count] : all
    }
    private static func still(_ x: [Int16], _ from: Int, _ to: Int) -> Int {
        func loud(_ k: Int) -> Int { x[k..<k + quiet].reduce(0) { $0 + Int($1) * Int($1) } }
        return stride(from: from, through: to - quiet, by: step).map { ($0, loud($0)) }.min { $0.1 < $1.1 }!.0 + quiet / 2
    }
}

/// The model writes silence and a click as a hesitation, and nobody means anything by that alone.
nonisolated enum EarWords {
    private static let hesitation: Set = ["uh", "um", "äh", "ähm"]
    static func said(_ text: String) -> String {
        text.lowercased().split { !$0.isLetter && !$0.isNumber }.allSatisfy { hesitation.contains(String($0)) } ? "" : text
    }
}

/// How long the iPhone may take before it counts as stuck, in seconds.
nonisolated enum EarLimits {
    static let load = 60.0
    /// As long as the recording, and some.
    static func hear(_ samples: Int) -> Double { 10 + Double(samples) / Double(EarCut.rate) }
}
