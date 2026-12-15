import Foundation

/// What a server says of the parts of a mail (RFC 3501, BODYSTRUCTURE), so that every attachment is named and weighed before a byte of it is loaded.
nonisolated enum MailParts {
    private enum Node {
        case word(String), list([Node])
        var text: String { if case .word(let w) = self { w } else { "" } }
        var items: [Node] { if case .list(let l) = self { l } else { [] } }
    }
    /// Deeper than any real mail. The shape comes from whoever sent it.
    private static let deepest = 40

    /// The files of the answer to a FETCH. `literals` stand where `text` has a \u{1}. Nil when it cannot be read.
    static func attachments(_ text: String, _ literals: [Data]) -> [Parsed.Attachment]? {
        guard let at = text.range(of: "BODYSTRUCTURE ", options: .caseInsensitive), let root = read(text[at.upperBound...], literals.dropFirst(text[..<at.lowerBound].count { $0 == "\u{1}" })) else { return nil }
        var out: [Parsed.Attachment] = []
        func walk(_ n: Node, _ number: String) {
            let f = n.items
            guard let first = f.first else { return }
            if case .list = first {
                for (i, part) in f.prefix(while: { if case .list = $0 { true } else { false } }).enumerated() { walk(part, number.isEmpty ? "\(i + 1)" : "\(number).\(i + 1)") }
                return
            }
            guard f.count > 6 else { return }
            let type = "\(first.text)/\(f[1].text)".lowercased(), packed = f[5].text.lowercased(), size = Int(f[6].text) ?? 0
            let place = (type == "message/rfc822" ? f.dropFirst(11) : type.hasPrefix("text/") ? f.dropFirst(9) : f.dropFirst(8)).first?.items ?? []
            let name = Mime.name(pairs(place.dropFirst().first), "filename") ?? Mime.name(pairs(f[2]), "name") ?? ""
            guard Mime.attached(place.first?.text ?? "", name, type) else { return }
            // Four signs of base64 are three bytes, and each line of 76 ends with two signs more.
            out.append(.init(name: name.isBlank ? "attachment" : name, size: packed == "base64" ? size * 57 / 78 : size, type: type, part: number.isEmpty ? "1" : number, packed: packed, inline: !(place.first?.text ?? "").lowercased().hasPrefix("attachment") && !f[3].text.isEmpty))
        }
        walk(root, "")
        return out
    }
    private static func pairs(_ n: Node?) -> [(String, String)] {
        let l = n?.items.map(\.text) ?? []
        return stride(from: 0, to: l.count - 1, by: 2).map { (l[$0].lowercased(), l[$0 + 1]) }
    }

    private static func read(_ s: Substring, _ literals: ArraySlice<Data>) -> Node? {
        var open: [[Node]] = [], literals = literals, i = s.startIndex
        while i < s.endIndex {
            let c = s[i]
            var word: String?
            i = s.index(after: i)
            switch c {
            case "(":
                guard open.count < deepest else { return nil }
                open.append([])
            case ")":
                guard let done = open.popLast() else { return nil }
                if open.isEmpty { return .list(done) }
                open[open.count - 1].append(.list(done))
            case "\"":
                var w = ""
                while i < s.endIndex, s[i] != "\"" {
                    if s[i] == "\\" { i = s.index(after: i); if i == s.endIndex { return nil } }
                    w.append(s[i]); i = s.index(after: i)
                }
                guard i < s.endIndex else { return nil }
                i = s.index(after: i); word = w
            case "\u{1}":
                guard let d = literals.popFirst() else { return nil }
                word = String(latin: d)
            case " ": break
            default:
                var w = String(c)
                while i < s.endIndex, !" ()\"".contains(s[i]) { w.append(s[i]); i = s.index(after: i) }
                word = w.uppercased() == "NIL" ? "" : w
            }
            if let word { if open.isEmpty { return nil }; open[open.count - 1].append(.word(word)) }
        }
        return nil
    }
}
