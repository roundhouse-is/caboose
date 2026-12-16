import CryptoKit
import Foundation

/// The servers that turned a realtime session away, so that Live does not ask them again and again. Kept while the app runs: after a restart
/// it tries once more. A refused key counts until the key is another one, anything else for a day.
@MainActor final class Refusals {
    static let shared = Refusals()
    private struct No { var until: Date, key: String? }
    private var all: [String: No] = [:]

    func refuse(_ url: String, _ model: String, key: String, code: Int?) {
        let keyed = code == 401 || code == 403
        all["\(url) \(model)"] = No(until: keyed ? .distantFuture : .now + 86_400, key: keyed ? Self.hash(key) : nil)
    }
    func refused(_ url: String, _ model: String, key: String) -> Bool {
        guard let n = all["\(url) \(model)"], n.until > .now else { return false }
        return n.key.map { $0 == Self.hash(key) } ?? true
    }
    private static func hash(_ key: String) -> String { SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined() }
}

extension AppModel {
    /// The model Live talks to in one session, on the server that chats run on: the first that its list states, and that has not turned a
    /// session away. No setting picks it.
    func talker() -> ServerModel? {
        let s = settings.of(.chat), key = states[s.url].key
        guard !s.needsKey, let list = states[s.url].list else { return nil }
        return list.models.first { $0.realtime == true && !Refusals.shared.refused(s.url, $0.id, key: key) }
    }
}
