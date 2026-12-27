import Foundation

/// Whether two names, or a mail and a name, are one company. Only whole words count, and nothing here knows a company by its name.
nonisolated enum Firm {
    private static func words(_ s: String) -> [String] { s.lowercased().split { !($0.isLetter || $0.isNumber) }.map(String.init) }
    private static func within(_ part: [String], _ all: [String]) -> Bool {
        guard !part.isEmpty, part.count <= all.count, part.reduce(0, { $0 + $1.count }) >= 3 else { return false }
        return (0...all.count - part.count).contains { all[$0..<$0 + part.count].elementsEqual(part) }
    }

    /// "Kestrel Cars" and "Kestrel Cars GmbH" are one company.
    static func alike(_ a: String, _ b: String) -> Bool { let x = words(a), y = words(b); return within(x, y) || within(y, x) }

    /// True when `text` has the `name` in it.
    static func named(_ text: String, _ name: String) -> Bool { within(words(name), words(text)) }

    /// True when the sender of `m` goes by `name`, in words or in the address. What the person sent on says nothing about its first sender.
    static func sent(_ m: FolderMail, _ name: String) -> Bool {
        if m.own || name.isBlank { return false }
        if alike(m.name, name) { return true }
        if FolderFit.sender(m.sender).contains("@") { return false }
        let labels = Providers.domain(m.sender).split(separator: "."), host = labels.count > 1 ? String(labels[labels.count - 2]) : "", n = words(name)
        // "kestrelcars" are the first words of "Kestrel Cars Selvhaven", and "rail" is none of "Railco".
        return alike(host, name) || host.count >= 3 && n.indices.contains { n[...$0].joined() == host }
    }

    /// True when `a` and `b` came from one sender: one domain, or one address where anybody can have one.
    static func oneSender(_ a: FolderMail, _ b: FolderMail) -> Bool { !a.own && !b.own && FolderFit.sender(a.sender) == FolderFit.sender(b.sender) }
}
