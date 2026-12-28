import CryptoKit
import CryptoTokenKit
import Foundation
import LocalAuthentication
import Synchronization

/// With it the person picks a file that the computer found: each one gets a signature that is good for that file alone and only
/// once, and face, finger or code hold for a few minutes, see `PickUnlock`. See `ContractRules.pickText`. Each computer has its own, so no two of them can tell by it that they know the same phone,
/// and it goes with its computer.
nonisolated protocol PickKey: Sendable {
    /// The public half as the computer takes it, made at the first time. Nil when this phone has no code.
    func open(_ computer: ComputerId) async -> String?
    /// What there is of it already, and none is made. Nil when that cannot be told now.
    func kept(_ computer: ComputerId) async -> KeptPickKey?
    /// Nil when the person did not confirm it. `reads` is what they read, see `ComputerPageWords.confirm`.
    func sign(_ text: String, _ computer: ComputerId, _ reads: ComputerPageWords.Line) async -> String?
}

/// `key` is nil when there is none.
nonisolated struct KeptPickKey: Sendable { let key: String? }

/// One unlock holds for some minutes, whichever file or computer it was for. `Open` is what the person has opened.
nonisolated final class PickUnlock<Open: Sendable>: Sendable {
    private let held = Mutex<(open: Open, at: Int64)?>(nil), now: @Sendable () -> Int64
    init(now: @escaping @Sendable () -> Int64) { self.now = now }
    /// `sign` asks the person when what it gets was not opened yet, and is nil when they said no. `quiet`: this was opened before, and iOS may have
    /// let go of it. Then it asks nobody and is nil, so the person is asked once, by a new one.
    @concurrent func sign(new: @Sendable () -> Open, _ sign: @Sendable (Open, _ quiet: Bool) async -> String?) async -> String? {
        let kept = held.withLock { h in if let at = h?.at, !(0..<pickHolds).contains(now() - at) { h = nil }; return h?.open }
        if let kept, let signed = await sign(kept, true) { return signed }
        held.withLock { $0 = nil }
        let open = new()
        guard let signed = await sign(open, false) else { return nil }
        held.withLock { $0 = (open, now()) }
        return signed
    }
}
/// In milliseconds.
nonisolated let pickHolds: Int64 = 5 * 60_000

/// The key in the Secure Enclave. It signs only after face, finger or code, and is worth nothing once the phone has no code any more.
nonisolated struct PhonePickKey: PickKey {
    @concurrent func open(_ computer: ComputerId) async -> String? {
        guard LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil), Keychain.look(computer, in: .pick) != .notNow, let key = Self.kept(computer) ?? Self.new(computer) else { return nil }
        return key.publicKey.derRepresentation.base64EncodedString()
    }
    @concurrent func kept(_ computer: ComputerId) async -> KeptPickKey? {
        guard Keychain.look(computer, in: .pick) != .notNow else { return nil }
        guard LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) else { return .init(key: nil) }
        return .init(key: Self.kept(computer)?.publicKey.derRepresentation.base64EncodedString())
    }
    private static func kept(_ computer: ComputerId, _ asks: LAContext = LAContext()) -> SecureEnclave.P256.Signing.PrivateKey? {
        guard let data = Keychain.read(computer, in: .pick).flatMap({ Data(base64Encoded: $0) }) else { return nil }
        return try? SecureEnclave.P256.Signing.PrivateKey(dataRepresentation: data, authenticationContext: asks)
    }
    private static func new(_ computer: ComputerId) -> SecureEnclave.P256.Signing.PrivateKey? {
        guard let only = SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly, [.privateKeyUsage, .userPresence], nil),
              let key = try? SecureEnclave.P256.Signing.PrivateKey(accessControl: only), (try? Keychain.save(key.dataRepresentation.base64EncodedString(), for: computer, in: .pick)) != nil else { return nil }
        return key
    }

    /// Only `computers` keep theirs.
    static func keepOnly(_ computers: Set<ComputerId>) { for id in Keychain.accounts(in: .pick) ?? [] where !computers.contains(id) { Keychain.remove(id, in: .pick) } }

    static func isDead(_ error: any Error) -> Bool {
        let e = error as NSError
        return e.domain == TKErrorDomain && [TKError.Code.corruptedData.rawValue, TKError.Code.objectNotFound.rawValue].contains(e.code)
    }

    @concurrent func sign(_ text: String, _ computer: ComputerId, _ reads: ComputerPageWords.Line) async -> String? {
        await Self.unlock.sign(new: { Hand() }) { await signed(text, computer, reads, $0.asks, quiet: $1) }
    }
    /// What the person has opened. The system takes it on any thread.
    private struct Hand: @unchecked Sendable { let asks = LAContext() }
    /// One for the whole app. It counts on while the phone sleeps.
    private static let unlock = PickUnlock<Hand> { Int64(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW) / 1_000_000) }

    private func signed(_ text: String, _ computer: ComputerId, _ reads: ComputerPageWords.Line, _ asks: LAContext, quiet: Bool) async -> String? {
        asks.interactionNotAllowed = quiet
        asks.localizedReason = "\(reads.title). \(reads.rest)"
        guard let key = Self.kept(computer, asks) else { return nil }
        do { return try key.signature(for: Data(text.utf8)).derRepresentation.base64EncodedString() } catch {
            // It may be the person, or a moment in which the key does not open. Only one from before the code was taken off goes, and the next search
            // makes a new one. A good key says that it has to ask first.
            let quiet = LAContext()
            quiet.interactionNotAllowed = true
            if let probe = Self.kept(computer, quiet) { do { _ = try probe.signature(for: Data()) } catch { if Self.isDead(error) { Keychain.remove(computer, in: .pick) } } }
            return nil
        }
    }
}
