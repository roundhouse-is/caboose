import CryptoKit
import Foundation
import LocalAuthentication

/// With it the person picks a file that the computer found: face, finger or code are asked for each time, and the computer gets a signature that is
/// good for that file alone. See `ContractRules.pickText`. Each computer has its own, so no two of them can tell by it that they know the same phone,
/// and it goes with its computer.
nonisolated protocol PickKey: Sendable {
    /// The public half as the computer takes it, made at the first time. Nil when this phone has no code.
    func open(_ computer: ComputerId) async -> String?
    /// Nil when the person did not confirm it. `file` and `from` are what they read.
    func sign(_ text: String, _ computer: ComputerId, file: String, from: String) async -> String?
}

/// The key in the Secure Enclave. It signs only after face, finger or code, and is worth nothing once the phone has no code any more.
nonisolated struct PhonePickKey: PickKey {
    @concurrent func open(_ computer: ComputerId) async -> String? {
        guard LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil), let key = Self.kept(computer) ?? Self.new(computer) else { return nil }
        return key.publicKey.derRepresentation.base64EncodedString()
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

    @concurrent func sign(_ text: String, _ computer: ComputerId, file: String, from: String) async -> String? {
        let asks = LAContext()
        asks.localizedReason = "\(ComputerPageWords.confirm(file)). \(ComputerPageWords.confirmHow(from))"
        guard let key = Self.kept(computer, asks) else { return nil }
        do { return try key.signature(for: Data(text.utf8)).derRepresentation.base64EncodedString() } catch {
            // Not the person but the key: it is one from before the code was taken off. The next search makes a new one.
            if !(error is LAError), (error as NSError).domain != LAErrorDomain { Keychain.remove(computer, in: .pick) }
            return nil
        }
    }
}
