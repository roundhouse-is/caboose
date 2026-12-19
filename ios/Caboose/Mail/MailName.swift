import Foundation

/// The name a mailbox shows on screen: its provider, plus the part before the at sign when another has the same provider.
nonisolated enum MailName {
    struct Box: Equatable, Sendable { let address: String, provider: String }

    static func of(_ box: Box, _ all: [Box]) -> String {
        let address = box.address.trimmingCharacters(in: .whitespaces)
        let domain = address.split(separator: "@", omittingEmptySubsequences: false).last.map { $0.lowercased() } ?? ""
        let provider = box.provider.trimmingCharacters(in: .whitespaces)
        let named = provider.isEmpty ? "Other" : provider
        let base = named.lowercased() == "other" ? domain : named
        guard !base.isEmpty else { return address }
        let same = all.filter { other in
            let p = other.provider.trimmingCharacters(in: .whitespaces)
            let n = p.isEmpty ? "Other" : p
            if n.lowercased() == "other" {
                let d = other.address.trimmingCharacters(in: .whitespaces).split(separator: "@", omittingEmptySubsequences: false).last.map { $0.lowercased() } ?? ""
                return d == base
            }
            return n == base
        }.count
        guard same > 1 else { return base }
        let local = address.split(separator: "@", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
        return local.isEmpty ? base : "\(base), \(local)"
    }
}
