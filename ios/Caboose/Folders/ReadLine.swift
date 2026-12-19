import Foundation

/// The cause of a mailbox fault, in the words that the status line and the Where to look rows share.
nonisolated enum ReadCause: String, Sendable {
    case slow, unreachable, noInternet = "no_internet", signedOut = "signed_out", askedToSlowDown = "asked_to_slow_down", cert, server, other
}

/// What the one status line at the top of a folder is about.
nonisolated enum ReadState: String, Sendable {
    case allWell = "all_well", reading, nothingFound = "nothing_found", someFailing = "some_failing", allFailingSame = "all_failing_same", allFailingDifferent = "all_failing_different", recovered, noneOn = "none_on"
}

/// One status line: at most two short lines of words, one button, and the lamp beside them.
nonisolated struct ReadLine: Equatable, Sendable {
    let line: String, second: String, button: String, lamp: String

    init(_ line: String, _ second: String = "", _ button: String = "", _ lamp: String = "none") {
        self.line = line; self.second = second; self.button = button; self.lamp = lamp
    }

    /// `iphone` says that iOS decides when the app runs, so no clock time is promised.
    static func of(_ state: ReadState, cause: ReadCause? = nil, name: String = "Gmail", time: String = "18:40",
                   count: Int = 0, of: Int = 0, others: String = "", more: Int = 0, iphone: Bool = true) -> ReadLine {
        let c = cause ?? .other
        switch state {
        case .allWell: return ReadLine("Mail checked today at \(time)")
        case .reading: return ReadLine("Reading your mail: \(count) of about \(of)", "What is found shows below as it comes.", "", "amber")
        case .nothingFound: return ReadLine("No order mails in the last 60 days", "New ones show here when they come.", "Look further back")
        case .recovered: return ReadLine("All read. \(count) orders found.", "", "", "green")
        case .noneOn: return ReadLine("No mailbox is turned on", "", "Where to look")
        case .someFailing:
            let base = causeLine(c, name: name, time: time, count: count, iphone: iphone, plural: false)
            return others.isEmpty ? base : base.with(second: [base.second, others].filter { !$0.isEmpty }.joined(separator: " "))
        case .allFailingSame: return causeLine(c, name: name, time: time, count: count, iphone: iphone, plural: true)
        case .allFailingDifferent: return causeLine(c, name: name, time: time, count: count, iphone: iphone, plural: false).with(line: causeLine(c, name: name, time: time, count: count, iphone: iphone, plural: false).line + " and \(more) more")
        }
    }

    private func with(line: String? = nil, second: String? = nil) -> ReadLine { ReadLine(line ?? self.line, second ?? self.second, button, lamp) }

    private static func causeLine(_ cause: ReadCause, name: String, time: String, count: Int, iphone: Bool, plural: Bool) -> ReadLine {
        let line: String = switch cause {
        case .slow: plural ? "Your mailboxes are slow to answer" : "\(name) is slow to answer"
        case .unreachable: plural ? "Your mailboxes cannot be reached" : "\(name) cannot be reached"
        case .noInternet: "No internet on this phone"
        case .signedOut: plural ? "Your mailboxes need you to sign in again" : "\(name) needs you to sign in again"
        case .askedToSlowDown: plural ? "Your mailboxes ask Caboose to slow down" : "\(name) asks Caboose to slow down"
        case .cert: plural ? "Your mailboxes' secure connection did not check out" : "\(name)'s secure connection did not check out"
        case .server: "Your server did not answer"
        case .other: plural ? "Your mailboxes gave an error Caboose does not know" : "\(name) gave an error Caboose does not know"
        }
        let second: String = switch cause {
        case .slow: iphone ? "Caboose goes on where it stopped, by itself or when you open this folder." : "Caboose goes on where it stopped, at \(time)."
        case .unreachable: "Caboose tries again at \(time)."
        case .noInternet: "Reading goes on when it is back."
        case .signedOut: "Reading goes on after that."
        case .askedToSlowDown: "Reading goes on at \(time)."
        case .cert: "Caboose will not connect. Look at it in Connections."
        case .server: "\(count) mails are on this phone and wait for it. Caboose asks again at \(time)."
        case .other: "Caboose tries again at \(time)."
        }
        let button: String = switch cause {
        case .slow, .unreachable, .server, .other: "Try now"
        case .noInternet, .askedToSlowDown: ""
        case .signedOut: "Sign in again"
        case .cert: "Connections"
        }
        return ReadLine(line, second, button, "amber")
    }

    static func cause(_ fault: MailFault.Kind?, noNetwork: Bool = false, timedOut: Bool = false, server: Bool = false) -> ReadCause {
        if timedOut { return .slow }
        if server { return .server }
        guard let fault else { return .other }
        switch fault {
        case .passwordRefused, .appPasswordsOff, .needsAppPassword, .signInAgain: return .signedOut
        case .cert: return .cert
        case .slow: return .askedToSlowDown
        case .offline: return noNetwork ? .noInternet : .unreachable
        case .other, .unsure: return .other
        }
    }
}
