import Foundation

/// Why the computer did not do something. The Android app has the same rules, held by `computer/refusals.json`.
nonisolated struct Refusal: Equatable, Sendable {
    let why: ComputerWhy
    var seconds: Int?
    var until: Int?

    /// What the phone does with a question that it sent before, or whose answer broke off.
    enum Repeat: String, Sendable {
        /// It is still open there: wait for it or take it up.
        case wait
        /// It is over, or whoever should answer is gone. A person may ask again, which is a new question with a new id.
        case tell
        /// It never came. Only then does the phone send it again by itself, with the same id.
        case sendAgain
        /// What the phone knows is old, such as a service that was removed. It takes the state, and sends it again only to whoever answers then.
        case takeState
    }

    /// Nil when the reason says nothing about whether the question came before.
    ///
    /// `switchedOff` comes for a question that nobody had, and for an answer that was cut. A new id is right for both. When the line was lost
    /// and the question had only waited, the computer says `notFound` instead, so the same one goes again.
    var `repeat`: Repeat? {
        switch why {
        case .alreadyAsked: .wait
        case .expired, .switchedOff, .serviceEnded: .tell
        case .notFound: .sendAgain
        case .changed: .takeState
        default: nil
        }
    }

    /// What the page says when a typed code was not taken.
    enum Code: String, Sendable {
        /// Nobody showed that code: a letter is wrong.
        case typeAgain
        /// It was used or ran out: the computer shows a new one.
        case lookForNew
        /// Too many wrong ones: none works until somebody at the computer asks for another.
        case askForNew
    }

    var code: Code? {
        switch why {
        case .notFound: .typeAgain
        case .expired: .lookForNew
        case .tooMany: .askForNew
        default: nil
        }
    }

    /// From the body of an answer, under `/caboose/` or `/v1/`. Nil when it is not from Caboose, such as the fault of a service. A reason that
    /// this app does not know counts as `failed`.
    static func read(_ body: String) -> Refusal? {
        guard let all = JSON.parse(body).map(ContractReading.known), all.fields != nil else { return nil }
        let error = all["error"].flatMap { $0.fields == nil ? nil : $0 }
        if let error, error["type"]?.text != "caboose" { return nil }
        let fault = error ?? all
        guard let why = fault[error == nil ? "why" : "code"]?.text else { return nil }
        return Refusal(why: ComputerWhy(rawValue: why) ?? .failed, seconds: fault["seconds"]?.count, until: fault["until"]?.count)
    }
}

/// The id of a question or a call. The computer refuses any other form.
nonisolated enum RequestId {
    private static let letters = Set("abcdefghijklmnopqrstuvwxyz0123456789-".unicodeScalars)
    /// iOS writes a UUID in capitals.
    static func new() -> String { UUID().uuidString.lowercased() }
    static func fits(_ id: String) -> Bool { (1...64).contains(id.unicodeScalars.count) && id.unicodeScalars.allSatisfy(letters.contains) }
}
