import CryptoKit
import Foundation

/// The servers that turned a realtime session away, so that Live does not ask them again and again. Kept while the app runs, with the key
/// they were asked with and as long as `RealtimeProbeRules.no` says: after a restart it tries once more.
@MainActor final class Refusals {
    static let shared = Refusals()
    /// `list`: it ends with the next list of the server.
    private struct No { var url: String, until: Date, key: String, list = false }
    private var all: [String: No] = [:]

    /// How often in a row a server took the socket and closed it, by model and key. One such may pass; from `mostCloses` on it rests an hour.
    private var closes: [String: Int] = [:]
    static let mostCloses = 3, hour: TimeInterval = 3_600
    private static func row(_ url: String, _ model: String, _ key: String) -> String { "\(url) \(model) \(hash(key))" }

    /// A session opened: what closed before it was no lasting fault.
    func opened(_ url: String, _ model: String, key: String) { closes[Self.row(url, model, key)] = nil }

    func refuse(_ url: String, _ model: String, key: String, status: Int, code: String = "", now: Date = .now) {
        let no = RealtimeProbeRules.no(status, code)
        if no == .passes {
            guard status == 0, code == RealtimeProbeRules.closed else { return }
            let row = Self.row(url, model, key), n = closes[row, default: 0] + 1
            closes[row] = n
            if n >= Self.mostCloses { all["\(url) \(model)"] = No(url: url, until: now + Self.hour, key: Self.hash(key)) }
            return
        }
        all["\(url) \(model)"] = No(url: url, until: no == .day ? now + RealtimeProbeRules.day : .distantFuture, key: Self.hash(key), list: no == .list)
    }
    func refused(_ url: String, _ model: String, key: String, now: Date = .now) -> Bool {
        guard let n = all["\(url) \(model)"] else { return false }
        return n.until > now && n.key == Self.hash(key)
    }
    /// The server gave its list again: one that did not answer may answer now.
    func listed(_ url: String) { all = all.filter { !($0.value.list && $0.value.url == url) } }
    private static func hash(_ key: String) -> String { SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined() }
}

struct RealtimeRoute: Equatable { let server: ModelServer, model: ServerModel }

extension AppModel {
    /// Resolves the Live voice pick on the Live voice server, falling back to the automatic pick when disappeared or refused.
    func realtimeResolved() -> (server: ModelServer, resolved: RealtimePicker.Resolved)? {
        openToLive().map { ($0.server, RealtimePicker.resolve($0.open, picked: settings.pick(.live).model, refused: $0.refused)) }
    }
    /// That the model Live would talk to did not start lately, see `RealtimePicker.refusedLine`. Nil where there is nothing to say.
    var liveRefused: String? { liveRefusal(turns: false) }
    /// `turns`: Live goes one at a time now.
    func liveRefusal(turns: Bool) -> String? {
        guard let l = openToLive() else { return nil }
        let line = RealtimePicker.refusedLine(l.open, picked: settings.pick(.live).model, refused: l.refused, turns: turns)
        return line.isEmpty ? nil : line
    }
    /// The server of Live, its open models, and those that refused.
    private func openToLive() -> (server: ModelServer, open: [ServerModel], refused: Set<String>)? {
        let s = settings.of(.live), key = states[s.url].key
        guard !s.needsKey, !ChatGpt.owns(s.url), let list = states[s.url].list else { return nil }
        let open = list.models.filter { !list.closed($0.id) }
        return (s, open, Set(open.filter { Refusals.shared.refused(s.url, $0.id, key: key) }.map(\.id)))
    }

    func talkerRoute() -> RealtimeRoute? {
        guard let (s, r) = realtimeResolved(), let m = r.model else { return nil }
        return RealtimeRoute(server: s, model: m)
    }

    /// The model Live talks to in one session, on the server of the Live voice job (Chat until set).
    func talker() -> ServerModel? { realtimeResolved()?.resolved.model }
}
