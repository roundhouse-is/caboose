import Foundation

/// What the line over the message box shows of the last tap on Try again, for the server that tap asked.
struct ChatRetry: Equatable {
    enum Stage: Equatable { case away, trying, still }
    var stage: Stage = .away
    var server = ""
    var started = Date.distantPast
    var at = Date.distantPast
    var token = 0
    /// The failed result shows only after a tap and only while the phone has a network; without one the line says No internet.
    func stillShowing(network: Bool) -> Bool { stage == .still && network }
    /// What VoiceOver says when the tap has settled.
    func spoken(network: Bool) -> String { network ? Self.stillWords : Self.noInternet }
    /// The words stay up at least this long, also when the check fails at once.
    static let tryTime: TimeInterval = 0.5
    /// "Tried just now." is not said after this.
    static let justNow: TimeInterval = 60
    static let stillWords = "Still not answering. Tried just now."
    static let noInternet = "No internet."
    static let away = ChatRetry()
    /// What this line shows now: nothing after another server or an answer, and not "just now" after a minute.
    func shown(server: String, link: AppModel.Link, now: Date) -> ChatRetry {
        if self.server != server || link != .down || (stage == .still && now.timeIntervalSince(at) >= Self.justNow) { return .away }
        return self
    }
}
