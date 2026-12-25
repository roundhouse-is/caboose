import Foundation

/// The words for "Your computer", all in one place. The Android app says the same, held by `computer/standing.json`.
nonisolated enum ComputerWords {
    /// The line above the composer: how it stands, then what that means for a question.
    struct Line: Equatable, Sendable { let title: String; var rest = "" }

    /// The value of the row in Settings.
    struct Setting: Equatable, Sendable { let value: String; var amber = false }

    static func name(_ given: String?) -> String {
        let name = (given ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return name.isEmpty ? "Home computer" : name
    }

    /// Nil when there is nothing to say, or when the app says it already. `ownAi` is whether this phone has an AI of its own.
    static func line(_ standing: Standing, name given: String?, ownAi: Bool, now: Int, zone: TimeZone = .current) -> Line? {
        let name = name(given), instead = ownAi ? "The AI of this phone answers." : "Your question is not sent."
        switch standing {
        case .noNetwork, .noAi, .ready: return nil
        case .removed: return Line(title: "This phone was removed at \(name).", rest: "Your chats are all here. \(instead)")
        case .visitOver: return Line(title: "\(name) no longer answers this phone.", rest: "Your chats are all here. \(instead)")
        case .waiting: return Line(title: "\(name) has not let this phone in yet.", rest: "Somebody there has to say yes. \(instead)")
        case .off(uninstalled: true): return Line(title: "Caboose was removed from \(name).", rest: "Your chats are all here. \(instead)")
        case .off(uninstalled: false): return Line(title: "Caboose is switched off on \(name).", rest: "Somebody there closed it. Your question is kept until it is opened again.")
        case .connectAgain: return Line(title: "This phone has lost its key for \(name).", rest: "Connect it again. \(instead)")
        case .keyShut: return Line(title: "The key for \(name) does not open right now.", rest: "Your question is kept.")
        case .paused(until: let until?): return Line(title: "\(name) is paused until \(clock(until, now, zone)).", rest: "Your question is kept until then.")
        case .paused(until: nil): return Line(title: "\(name) is paused.", rest: "Your question is kept.")
        case .away: return Line(title: "\(name) cannot be reached.", rest: "It may be asleep or off. Your question is kept and goes out when it is back.")
        case .gettingReady(let seconds): return Line(title: "\(name) is getting ready\(seconds.map { ", " + about($0) } ?? "").", rest: "You can ask already.")
        case .noRoom: return Line(title: "\(name) has no memory free just now.", rest: ownAi ? instead : "Your question is kept.")
        case .switchedOff: return Line(title: "The AI at \(name) is switched off for this phone.", rest: ownAi ? instead : "Your question is kept.")
        case .busy(let before, let seconds):
            return Line(title: "\(name) is busy. " + (before <= 1 ? "You are next." : "\(before) questions are before yours."),
                        rest: seconds.map { let a = about($0); return a.prefix(1).uppercased() + a.dropFirst() + "." } ?? "")
        }
    }

    /// One for each computer that is connected.
    static func setting(_ standings: [Standing]) -> Setting {
        guard let only = standings.first else { return Setting(value: "Not connected") }
        if standings.count > 1 { return Setting(value: "\(standings.count) computers") }
        return switch only {
        case .removed: Setting(value: "Not connected any more", amber: true)
        case .visitOver: Setting(value: "Not connected any more")
        case .waiting: Setting(value: "Not let in yet")
        case .off(uninstalled: true): Setting(value: "Not connected any more")
        case .connectAgain: Setting(value: "Connect again", amber: true)
        case .off: Setting(value: "Switched off")
        case .paused: Setting(value: "Paused")
        case .noNetwork, .keyShut, .away: Setting(value: "Cannot be reached")
        case .gettingReady: Setting(value: "Getting ready")
        case .noAi, .noRoom, .switchedOff, .busy, .ready: Setting(value: "Ready")
        }
    }

    /// Before PDFs are joined or split, unless a look says for each of them what will be lost.
    static let beforeAPdf = "A digital signature does not stay valid in the new PDF, and forms can no longer be filled in. Your PDFs stay as they are."

    /// The same for photos of which new ones are made, and after the end when one of them had `LeftBehind.otherPictures`.
    static let beforeAPhoto = "A photo can hold more than one picture. The new photo has only the main one. The others stay in the old file."

    /// Why a question got no answer, or not all of it. Nil when the app has other words for it, or when a person cannot meet it.
    static func notAnswered(_ why: ComputerWhy, name given: String?) -> String? {
        switch why {
        case .switchedOff: "The AI for this question is switched off for this phone at \(name(given))."
        case .serviceEnded: "The service for this question has ended at \(name(given)). You can ask again."
        default: nil
        }
    }

    static func nobody(_ given: String?) -> String { "No AI answers at \(name(given)) now." }
    static func notConnected(_ given: String?) -> String { "\(name(given)) is not connected any more." }

    /// Above the composer, before the first question goes to this service. It says where the service stands, never where a question ends: that may
    /// be somewhere else.
    static func answers(_ service: ComputerService, name given: String?) -> Line {
        let runs = switch service.runs {
        case .thisComputer: "It runs on \(name(given))."
        case .homeNetwork: "It runs in the network of \(name(given))."
        case .outside: "It runs on the internet."
        case nil: ""
        }
        return Line(title: "\(service.name) answers your questions.", rest: runs)
    }
    static let notThis = "Not this one", goOn = "Go on"
    /// On the page of the computer, with the way back.
    static func refused(_ service: ComputerService) -> String { "This phone does not use \(service.name)." }
    static let useAgain = "Use it again"

    /// What came of putting files into a folder. Files that lay there already are never the same as nothing.
    static func put(_ outcome: ComputerOutcome) -> String {
        let count = outcome.count, already = outcome.alreadyThere ?? 0
        func files(_ n: Int) -> String { n == 1 ? "1 file" : "\(n) files" }
        func were(_ n: Int) -> String { n == 1 ? "was" : "were" }
        if count > 0 { return "\(files(count)) \(were(count)) put there." + (already > 0 ? " \(already) \(were(already)) there already." : "") }
        return already > 0 ? "\(files(already)) \(already == 1 ? "is" : "are") there already." : "Nothing was put there."
    }

    /// Why one file of a work did not work.
    static func notDone(_ why: ComputerWhy) -> String {
        switch why {
        case .notThisKind: "This kind of file does not work yet."
        case .damaged: "The file is damaged."
        case .locked: "It needs a password."
        case .hiddenLayers: "It has layers that are switched off."
        case .nothingInside: "There is no file in it."
        case .noSuchPages: "It does not have all of these pages."
        case .tooMany: "There are too many files in it."
        case .tookTooLong: "It took too long."
        case .changed: "It was changed or is gone."
        case .diskFull: "There is no room at the computer."
        case .folderAway: "Its folder is not there now."
        default: "It did not work."
        }
    }

    /// With its day when that is not today.
    static func clock(_ at: Int, _ now: Int, _ zone: TimeZone) -> String {
        var days = Calendar(identifier: .gregorian)
        days.timeZone = zone
        let then = Date(timeIntervalSince1970: Double(at)), f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = zone
        f.dateFormat = days.isDate(then, inSameDayAs: Date(timeIntervalSince1970: Double(now))) ? "HH:mm" : "EEE d MMM, HH:mm"
        return f.string(from: then)
    }

    static func day(_ at: Int, _ zone: TimeZone) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = zone
        f.dateFormat = "EEE d MMM"
        return f.string(from: Date(timeIntervalSince1970: Double(at)))
    }

    static func about(_ seconds: Int) -> String {
        let minutes = (seconds + 59) / 60
        return seconds < 60 ? "less than a minute" : minutes == 1 ? "about 1 minute" : "about \(minutes) minutes"
    }
}
