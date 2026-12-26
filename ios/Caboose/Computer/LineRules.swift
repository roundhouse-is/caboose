#if DEBUG
import ComputerLine
import Foundation

/// What the phone makes of the line to a computer. The Android app has the same rules, held by `computer/line.json`.
nonisolated enum LineRules {
    enum Trouble: String, Sendable {
        /// The computer has deleted this phone.
        case revoked = "Revoked"
        case notChecked = "NotChecked", later = "Later", notReached = "NotReached"

        var fault: any Error {
            switch self {
            case .revoked: ComputerRevoked()
            case .notChecked: ComputerNotVerified()
            case .later: ComputerTooMuch()
            case .notReached: URLError(.cannotConnectToHost)
            }
        }
    }

    /// Why nobody has to wait any longer for this line, or nil as long as it may still come. `failed` is how many times it was lost or not
    /// reached since somebody asked: once is too soon to say, because the first try can meet a network that is just coming up.
    static func trouble(_ line: LineIs, _ why: WhyNot, failed: Int) -> Trouble? {
        switch (line, why) {
        case (.revoked, _): .revoked
        // The pauses of the line grow, and asking for it now would cut them short.
        case (.waiting, .tooMuch): .later
        // Somebody took this phone out. Only `hello` on the next line says what that means.
        case (.waiting, .takenOut): nil
        case (.waiting, .otherKeyOrClock): failed < 1 ? nil : .notChecked
        case (.waiting, _): failed < 2 ? nil : .notReached
        default: nil
        }
    }

    static func why(_ fault: PairingFault) -> NotConnected {
        switch fault {
        case .UpdatePhone: .updatePhone
        case .NotReached: .noSuchComputer
        case .OtherKey: .notChecked
        case .UsedByAnother: .usedByAnother
        case .CodeOver: .codeOver
        case .BrokeOff: .brokeOff
        case .Stopped: .lost
        case .NotACode, .OtherComputer, .Failed: .other
        }
    }

    static let wait = 30
    /// With `wait` the computer answers as soon as somebody there has said yes or no, or after that many seconds. `model` helps that person to
    /// see whether the right phone has come.
    static func hello(wait: Bool, model: String) -> String {
        let model = plain(model)
        let words = (wait ? ["wait=\(Self.wait)"] : []) + (model.isEmpty ? [] : ["model=\(encoded(model))"])
        return "/caboose/hello" + (words.isEmpty ? "" : "?" + words.joined(separator: "&"))
    }
    /// As the computer cleans it too: 40 letters, digits and signs of ASCII.
    private static func plain(_ model: String) -> String {
        let words = model.unicodeScalars.split { $0.properties.isWhitespace }.map { String(String.UnicodeScalarView($0.filter { ("!"..."~").contains($0) })) }
        return String(words.filter { !$0.isEmpty }.joined(separator: " ").prefix(40)).trimmingCharacters(in: .whitespaces)
    }
    private static func encoded(_ plain: String) -> String {
        plain.utf8.map { b in
            let c = Character(UnicodeScalar(b))
            return c.isLetter || c.isNumber || "-._~".contains(c) ? String(c) : String(format: "%%%02X", b)
        }.joined()
    }

    /// What this phone is called. The iPhone tells an app only a code, and one that is not in this list is an iPhone all the same.
    static func model(_ code: String) -> String { names[code].map { "iPhone \($0)" } ?? "iPhone" }
    private static let names = [
        "iPhone12,1": "11", "iPhone12,3": "11 Pro", "iPhone12,5": "11 Pro Max", "iPhone12,8": "SE (2nd generation)",
        "iPhone13,1": "12 mini", "iPhone13,2": "12", "iPhone13,3": "12 Pro", "iPhone13,4": "12 Pro Max",
        "iPhone14,2": "13 Pro", "iPhone14,3": "13 Pro Max", "iPhone14,4": "13 mini", "iPhone14,5": "13", "iPhone14,6": "SE (3rd generation)", "iPhone14,7": "14", "iPhone14,8": "14 Plus",
        "iPhone15,2": "14 Pro", "iPhone15,3": "14 Pro Max", "iPhone15,4": "15", "iPhone15,5": "15 Plus",
        "iPhone16,1": "15 Pro", "iPhone16,2": "15 Pro Max",
        "iPhone17,1": "16 Pro", "iPhone17,2": "16 Pro Max", "iPhone17,3": "16", "iPhone17,4": "16 Plus", "iPhone17,5": "16e",
        "iPhone18,1": "17 Pro", "iPhone18,2": "17 Pro Max", "iPhone18,3": "17", "iPhone18,4": "Air", "iPhone18,5": "17e",
        "iPhone19,2": "18 Pro", "iPhone19,3": "18 Pro Max", "iPhone19,4": "Duo",
    ]
    static var thisPhone: String {
        var u = utsname()
        uname(&u)
        return ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] ?? withUnsafeBytes(of: &u.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
    }

    /// What the computer said to a call. A refusal comes without the call around it. Nil when it cannot be read, or is about another call.
    static func answer(ok: Bool, _ text: String, id: String) -> ComputerCallResult? {
        if ok { return ContractReading.read(ComputerAnswered.self, text).flatMap { $0.id == id ? $0.result : nil } }
        return Refusal.read(text).map { .fault(.init(why: $0.why, seconds: $0.seconds, until: $0.until.map { Int64($0) })) }
    }

    /// How long to wait before the same is asked again by itself, or nil when a person hears of it. A computer that has not caught up with this
    /// phone says a second. A longer time is no hiccup.
    static func waits(_ why: ComputerWhy, _ seconds: Int?) -> Duration? {
        guard why == .tooMany, let seconds, (1...2).contains(seconds) else { return nil }
        return .seconds(seconds)
    }
    /// So many times in a row.
    static let patience = 5

    /// Whether a network of this phone is a private one such as Tailscale: a tunnel with an address of the kind that those give out. Some mobile
    /// providers give their customers the same, on another kind of network.
    static func isTunnel(_ network: String, _ address: [UInt8]) -> Bool { network.hasPrefix("utun") && address.count == 4 && address[0] == 100 && address[1] & 0xC0 == 64 }
    static var hasTunnel: Bool {
        var first: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&first) == 0 else { return false }
        defer { freeifaddrs(first) }
        return sequence(first: first, next: { $0?.pointee.ifa_next }).contains { one in
            guard let one = one?.pointee, one.ifa_flags & UInt32(IFF_UP) != 0, let at = one.ifa_addr, at.pointee.sa_family == UInt8(AF_INET) else { return false }
            let address = at.withMemoryRebound(to: sockaddr_in.self, capacity: 1) { withUnsafeBytes(of: $0.pointee.sin_addr) { Array($0) } }
            return isTunnel(String(cString: one.ifa_name), address)
        }
    }

    struct TooLong: Error {}
    // The longest answers that the phone takes into its memory, in bytes. Files go another way.

    /// A greeting has less than 1 KB.
    static let hello = 64 << 10
    /// One message of the live line too. With 100 folders it has 30 KB, and with 25 works that each name 200 files 1 to 3 MB.
    static let state = 4 << 20
    /// An answer that names one thing at most. The longest has 0.5 KB.
    static let call = 64 << 10
    /// One that names files. A page of 200 has 80 to 250 KB, and a list may name 500.
    static let list = 8 << 20
    static func most(_ call: ComputerCall) -> Int {
        switch call {
        case .introduce, .seen, .disconnect, .pauseForMe, .answer, .useService, .addFolder, .removeFolder, .open, .take, .typeInTerminal, .resizeTerminal, .endTerminal, .endJob: self.call
        default: list
        }
    }

    /// The messages in what comes piece by piece. Each stands on one line.
    struct Events {
        /// A line without an end does not fill the memory.
        var most = LineRules.state
        private var line = Data()
        init(most: Int = LineRules.state) { self.most = most }

        mutating func take(_ piece: Data) throws -> [String] {
            var said: [String] = []
            var rest = piece[...]
            while let end = rest.firstIndex(of: 10) {
                line += rest[rest.startIndex..<end]
                rest = rest[rest.index(after: end)...]
                guard line.count <= most else { throw TooLong() }
                let text = String(decoding: line, as: UTF8.self)
                line.removeAll()
                guard text.hasPrefix("data:") else { continue }
                let message = text.dropFirst(5).trimmingCharacters(in: .whitespacesAndNewlines)
                if !message.isEmpty { said.append(message) }
            }
            line += rest
            guard line.count <= most else { throw TooLong() }
            return said
        }
    }
}
#endif
