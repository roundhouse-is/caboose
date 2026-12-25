import CryptoKit
import Foundation
import Network
import Security

/// A certificate that nobody vouches for, as the server at `place`, a host with its port, showed it. `changed`: another one was trusted there.
nonisolated struct OwnCert: Codable, Hashable, Sendable {
    var place: String, print: String, name = "", changed = false
    var host: String { HomeMail.host(of: place) }
    var title: String { changed ? "The server's certificate has changed" : "This server has a certificate of its own" }
    var line: String {
        changed ? "\(host) shows another certificate than the one you trusted. That is normal after a renewal. If you changed nothing there, do not trust it."
            : "\(host) is in your own network, and nobody else vouches for it. Compare the fingerprint with the one on your server. Caboose then trusts exactly this certificate and asks again when it changes."
    }
    /// What the row of a mailbox says.
    var row: String { changed ? "The server's certificate has changed." : "Look at the server's certificate before Caboose connects." }
}

/// Mail servers at home and in a tailnet, whose certificates a person can trust one by one. Every other server needs one that the iPhone trusts.
nonisolated enum HomeMail {
    static let ask = "The mail server shows a certificate that you have not trusted yet. Open the mailbox in Connections to look at it."
    private static let ends = [".local", ".lan", ".home", ".internal", ".localdomain", ".home.arpa", ".fritz.box", ".ts.net"]

    static func place(_ host: String, _ port: Int) -> String { "\(bare(host)):\(port)" }
    static func host(of place: String) -> String { place.lastIndex(of: ":").map { String(place[..<$0]) } ?? place }
    private static func bare(_ host: String) -> String {
        var h = host.trimmingCharacters(in: .whitespaces).lowercased()
        if h.hasSuffix(".") { h.removeLast() }
        if h.hasPrefix("["), h.hasSuffix("]") { h = String(h.dropFirst().dropLast()) }
        return h
    }

    /// By the written address and never by what a name leads to: a foreign Wi-Fi could send the name of any mail service to an address nearby.
    /// The Android app has the same rule, see `home-certs.json`.
    static func near(_ host: String) -> Bool {
        let h = bare(host), parts = h.split(separator: ".", omittingEmptySubsequences: false)
        if h.contains(":") { return h == "::1" || h.wholeMatch(of: /f[cd][0-9a-f]{2}:.*|fe[89ab][0-9a-f]:.*/) != nil }
        if parts.allSatisfy({ !$0.isEmpty && $0.allSatisfy { ("0"..."9").contains($0) } }) {
            let n = parts.compactMap { Int($0) }
            guard n.count == 4, parts.count == 4, n.allSatisfy({ $0 <= 255 }) else { return false }
            return switch (n[0], n[1]) { case (10, _), (127, _), (172, 16...31), (192, 168), (169, 254), (100, 64...127): true; default: false }
        }
        // A single word that begins with a digit can be a public address written as one number.
        return parts.count == 1 ? h.first.map { ("a"..."z").contains($0) } == true : ends.contains { h.hasSuffix($0) && h.count > $0.count }
    }

    static func print(_ der: Data) -> String { SHA256.hash(data: der).map { String(format: "%02X", $0) }.joined(separator: ":") }

    /// A server often shows one certificate at both its ports, so a trusted one counts for its host.
    static func trusts(_ certs: [String: String], _ host: String, _ print: String) -> Bool { certs.contains { $0.value == print && Self.host(of: $0.key) == bare(host) } }
}

/// Takes a certificate that the person trusted, and asks the iPhone about every other one. `own` is one that the iPhone turned down.
nonisolated final class HomeMailTrust: @unchecked Sendable {
    private let lock = NSLock()
    private var turnedDown: OwnCert?
    var own: OwnCert? { lock.withLock { turnedDown } }

    init(_ options: sec_protocol_options_t, _ host: String, _ port: Int, _ certs: [String: String]) {
        let place = HomeMail.place(host, port)
        sec_protocol_options_set_verify_block(options, { [weak self] _, given, done in
            let trust = sec_trust_copy_ref(given).takeRetainedValue()
            guard let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first else { return done(false) }
            let print = HomeMail.print(SecCertificateCopyData(leaf) as Data)
            if HomeMail.trusts(certs, host, print) { return done(true) }
            SecTrustSetPolicies(trust, SecPolicyCreateSSL(true, host as CFString))
            if SecTrustEvaluateWithError(trust, nil) { return done(true) }
            let name = (SecCertificateCopySubjectSummary(leaf) as String? ?? "").filter { !$0.isNewline }
            self?.lock.withLock { self?.turnedDown = OwnCert(place: place, print: print, name: String(name.prefix(80)), changed: certs[place] != nil) }
            done(false)
        }, DispatchQueue(label: "mail.trust"))
    }
}
