#if DEBUG
import CryptoKit
import Foundation
import Network
import UIKit
import UserNotifications

/// What a debug build takes from its launch environment. A release build has none of this. The names are in docs/reference/debug-flags.md.
enum Debug {
    private nonisolated static let env = ProcessInfo.processInfo.environment
    static var fresh: Bool { env["CABOOSE_FRESH"] != nil }
    /// The test scheme sets it for the app that holds the unit tests.
    static var hostsTests: Bool { env["CABOOSE_TEST_HOST"] != nil }
    static var undo: Double? { env["CABOOSE_UNDO_SECONDS"].flatMap(Double.init) }
    static var notice: Double? { env["CABOOSE_NOTICE_SECONDS"].flatMap(Double.init) }

    /// Starts as after an install.
    static func reset() {
        Keychain.clear()
        Inbox.shared()?.clear()
        UNUserNotificationCenter.current().removeAllPendingNotificationRequests()
        UserDefaults.standard.removePersistentDomain(forName: Bundle.main.bundleIdentifier ?? "")
        try? FileManager.default.removeItem(at: .applicationSupportDirectory.appending(path: "Caboose"))
    }

    /// Skips setup on a simulator.
    static func connect(_ app: AppModel) async {
        guard let raw = env["CABOOSE_SERVER_URL"], let at = Address.clean(raw) else { return }
        let key = env["CABOOSE_SERVER_KEY"] ?? ""
        guard case .listed(let list) = await Server(url: at.url, key: key).look() else { return }
        try? app.connect(url: at.url, key: key, list: list, chatModel: env["CABOOSE_CHAT_MODEL"])
        app.greeting = false
    }

    /// Asks this in a new chat, as the Shortcut does, so that a screen can be seen without a test runner.
    static func ask() { if let q = env["CABOOSE_ASK"], !q.isBlank { try? Wish.grant(.ask(q)) } }

    /// Uses a search service whose key must not be typed by a test.
    static func search(_ app: AppModel) {
        guard let k = env["CABOOSE_SEARCH"].flatMap(SearchKind.init(rawValue:)), k != .builtIn else { return }
        try? app.useSearch(SearchProvider(k, url: env["CABOOSE_SEARCH_URL"] ?? "", key: env["CABOOSE_SEARCH_KEY"] ?? ""))
    }

    /// Every mail server is a stand-in on this Mac, at these ports for IMAP and SMTP and without TLS.
    nonisolated static let mail: (imap: NWEndpoint.Port, smtp: NWEndpoint.Port)? = {
        guard let p = env["CABOOSE_MAIL_PORTS"]?.split(separator: ":").compactMap({ NWEndpoint.Port(String($0)) }), p.count == 2 else { return nil }
        return (p[0], p[1])
    }()

    /// A stand-in for the speech model: one small file of words, which is what it hears each time.
    static let words = "How long is the platform?"
    static var ear: EarModel? {
        env["CABOOSE_EAR_URL"].map { at in
            EarModel(base: at, files: [EarFile(name: "words.txt", size: Int64(words.utf8.count), sha256: EarFiles.hex(SHA256.hash(data: Data(words.utf8))))]) { try Words(text: String(contentsOf: $0.appending(path: "words.txt"), encoding: .utf8)) }
        }
    }
    private nonisolated final class Words: EarEngine {
        let text: String
        init(text: String) { self.text = text }
        func hear(_ pcm: [Int16]) -> String { text }
    }
    /// A stand-in for Google at this address, for backups to Google Drive.
    nonisolated static let drive = env["CABOOSE_DRIVE"]

    private static let shots = (env["CABOOSE_CAMERA"] ?? "").split(separator: ":").compactMap { try? Data(contentsOf: URL(filePath: String($0))) }
    /// What the camera of the chat photographs.
    static let pages = shots.compactMap { UIImage(data: $0) }
    /// A picture from a file in place of the camera, and whether the sheet that explains it was answered.
    static let camera = shots.first.map { LookStill($0) }
    static var cameraAsked = false

    private static var voices = env["CABOOSE_MIC_WAV"]?.split(separator: ":").map { URL(filePath: String($0)) }
    static var speaksForMicrophone: Bool { voices != nil }
    /// How long the person takes to say each of them, as a person would: the screen tests see Live listen in that time.
    private static let speaking = Duration.seconds(2)
    /// A simulator without a microphone hears these WAV files, one for each turn, and then silence.
    static func hear() async throws -> Data? {
        guard let next = voices?.first else {
            let (never, kept) = AsyncStream<Never>.makeStream()
            for await _ in never {}
            withExtendedLifetime(kept) {}
            throw CancellationError()
        }
        try await Task.sleep(for: speaking)
        voices?.removeFirst()
        return try Data(contentsOf: next)
    }
}
#endif
