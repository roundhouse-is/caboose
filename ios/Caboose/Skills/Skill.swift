import CryptoKit
import Foundation

/// The limits of docs/architecture/skills.md. They are those of Android, so that a skill fits on both phones.
nonisolated enum SkillLimits {
    static let skills = 100, name = 64, about = 1_024, trigger = 100, body = 20_000, why = 300, versions = 20
    static let files = 20, fileBytes = 32 * 1_024, allBytes = 256 * 1_024, depth = 3, zipBytes = 2 * 1_024 * 1_024, zipEntries = 200, unpacked = 8 * 1_024 * 1_024
    static let drafts = 3
    static let types: Set<String> = ["md", "txt", "js", "json", "csv", "yaml", "yml"]
}

/// One text file beside the steps of a skill.
nonisolated struct SkillFile: Codable, Equatable, Identifiable {
    var path: String, text: String
    var id: String { path }
    var bytes: Int { text.utf8.count }
    /// As Android names it.
    var kind: String { path.hasPrefix("scripts/") ? "SCRIPT" : path.hasPrefix("assets/") ? "ASSET" : "REF" }
}

/// What one version of a skill says. `extra` keeps the lines at its head that Caboose does not use, as they were written.
nonisolated struct SkillText: Equatable {
    struct Extra: Codable, Equatable { var key: String, value: String }
    var name: String, about: String, body: String
    var tools: [String] = [], extra: [Extra] = [], files: [SkillFile] = []

    /// The file `SKILL.md`. The export and the hash use exactly this text, and Android writes the same.
    var markdown: String {
        "---\nname: \(name)\ndescription: \(Self.quoted(about))\n" + (tools.isEmpty ? "" : "allowed-tools: \(Self.quoted(tools.joined(separator: " ")))\n")
            + extra.map { "\($0.key):\($0.value.hasPrefix("\n") ? "" : " ")\($0.value)\n" }.joined() + "---\n" + body
    }
    /// Of the steps and of every file. A skill counts as read only while this is what was read.
    var hash: String {
        var all = SHA256()
        all.update(data: Data(markdown.utf8))
        for f in files.sorted(by: { $0.path.utf16.lexicographicallyPrecedes($1.path.utf16) }) { all.update(data: Data("\0\(f.path)\0\(f.text)".utf8)) }
        return all.finalize().map { String(format: "%02x", $0) }.joined()
    }
    private static func quoted(_ s: String) -> String {
        "\"" + s.replacing("\\", with: "\\\\").replacing("\"", with: "\\\"").replacing("\n", with: "\\n").replacing("\t", with: "\\t") + "\""
    }
}

/// Something that is wrong with a skill. The codes are those of docs/architecture/skills.md.
nonisolated struct SkillFault: Told, Equatable {
    var code: String, field = "skill", words: String
    var errorDescription: String? { words }
}

/// Reads the head of a `SKILL.md`: the small part of YAML that such files use.
nonisolated enum SkillHead {
    struct Parsed { var fields: [String: String] = [:], extra: [SkillText.Extra] = [], toolsAreWords = true, body = "" }
    private static func fault(_ words: String) -> SkillFault { SkillFault(code: "fm.parse", words: words) }

    static func parse(_ raw: String) throws -> Parsed {
        let text = (raw.hasPrefix("\u{FEFF}") ? String(raw.dropFirst()) : raw).replacingOccurrences(of: "\r\n", with: "\n")
        guard text.hasPrefix("---\n") else { throw fault("Frontmatter is missing.") }
        let lines = text.dropFirst(4).split(separator: "\n", omittingEmptySubsequences: false).map(String.init)
        guard let close = lines.firstIndex(where: { trimmedEnd($0) == "---" }) else { throw fault("Frontmatter is not closed by ---.") }
        // Each key with the indented or empty lines that follow it.
        var blocks: [(key: String, lines: [String])] = []
        for l in lines[..<close] {
            if l.isBlank || l.drop(while: \.isWhitespace).hasPrefix("#") { if !blocks.isEmpty { blocks[blocks.count - 1].lines.append(l) }; continue }
            if l.hasPrefix(" ") || l.hasPrefix("\t") || l.hasPrefix("- ") {
                if l.hasPrefix("\t") { throw fault("Tabs cannot indent YAML.") }
                if blocks.isEmpty { throw fault("Indented line before any key.") }
                blocks[blocks.count - 1].lines.append(l); continue
            }
            guard let m = l.wholeMatch(of: /([A-Za-z0-9_.\-]+)\s*:(.*)/) else { throw fault("Not a key: value line.") }
            blocks.append((String(m.1), [String(m.2)]))
        }
        var out = Parsed()
        out.body = lines[(close + 1)...].joined(separator: "\n")
        for b in blocks {
            let first = b.lines[0].trimmingCharacters(in: .whitespaces)
            var rest = Array(b.lines.dropFirst())
            while rest.last?.isBlank == true { rest.removeLast() }
            if ["name", "description", "allowed-tools"].contains(b.key) {
                if let s = try scalar(first, rest) { out.fields[b.key] = s } else if b.key == "allowed-tools" { out.toolsAreWords = false } else { out.fields[b.key] = "" }
            } else { out.extra.append(.init(key: b.key, value: rest.isEmpty ? first : "\(first)\n\(rest.joined(separator: "\n"))")) }
        }
        return out
    }
    private static func trimmedEnd(_ s: String) -> String { String(s.reversed().drop(while: \.isWhitespace).reversed()) }

    /// A plain, quoted or block value. Nil for a list or a map.
    private static func scalar(_ first: String, _ rest: [String]) throws -> String? {
        if ["|", ">", "|-", ">-"].contains(first) {
            guard let indent = rest.first(where: { !$0.isBlank })?.prefix(while: { $0 == " " }).count else { return "" }
            let all = rest.map { $0.count >= indent ? String($0.dropFirst(indent)) : $0.trimmingCharacters(in: .whitespaces) }
            return first.hasPrefix("|") ? trimmedEnd(all.joined(separator: "\n")) : all.joined(separator: " ").split(separator: " ").joined(separator: " ")
        }
        if rest.contains(where: { !$0.isBlank }) {
            // A plain value may go on in indented lines, a list or a map may not.
            if first.isEmpty || rest.contains(where: { $0.drop(while: \.isWhitespace).hasPrefix("- ") || $0.firstMatch(of: /^\s*[A-Za-z0-9_.\-]+\s*:(\s|$)/) != nil }) { return nil }
            return ([first] + rest.map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }).joined(separator: " ")
        }
        if first.hasPrefix("[") || first.hasPrefix("{") { return nil }
        if first.hasPrefix("\"") { return try unquoted(first) }
        if first.hasPrefix("'") {
            guard first.count > 1, first.hasSuffix("'") else { throw fault("Unclosed quote.") }
            return String(first.dropFirst().dropLast()).replacing("''", with: "'")
        }
        return (first.range(of: " #").map { String(first[..<$0.lowerBound]) } ?? first).trimmingCharacters(in: .whitespaces)
    }
    private static func unquoted(_ s: String) throws -> String {
        var out = "", all = s.dropFirst(), closed = false
        while let c = all.popFirst() {
            if c == "\"" { closed = true; break }
            guard c == "\\" else { out.append(c); continue }
            switch all.popFirst() {
            case "n": out.append("\n")
            case "t": out.append("\t")
            case "\"": out.append("\"")
            case "\\": out.append("\\")
            case let e?: out += "\\\(e)"
            case nil: break
            }
        }
        guard closed else { throw fault("Unclosed quote.") }
        guard all.isEmpty else { throw fault("Stray quote.") }
        return out
    }
}

/// What every name, description and text must meet before it is kept.
nonisolated enum SkillRules {
    /// What this phone has of a tool that a skill names.
    enum Has { case ready, off, missing }

    static func named(_ n: String) -> Bool { n.count <= SkillLimits.name && n.wholeMatch(of: /[a-z0-9]+(-[a-z0-9]+)*/) != nil }
    static let nameRule = "lowercase letters, digits and hyphens."
    static func described(_ d: String) -> Bool { !d.isEmpty && d.utf16.count <= SkillLimits.about && !d.contains { $0 == "<" || $0 == ">" } }

    private static func scalars(_ r: ClosedRange<UInt32>...) -> Set<UInt32> { Set(r.joined()) }
    private static let unseen = scalars(0x200B...0x200D, 0x2060...0x2060, 0xFEFF...0xFEFF)
    /// Characters that steer a terminal or the direction of text, so that it reads another way than it looks.
    private static let steering = scalars(0x00...0x08, 0x0B...0x1F, 0x7F...0x7F, 0x202A...0x202E, 0x2066...0x2069, 0x200E...0x200F, 0x061C...0x061C)
    private static func has(_ s: String, _ set: Set<UInt32>) -> Bool { s.unicodeScalars.contains { set.contains($0.value) } }

    private static let secrets = [
        #"\bBearer\s+[A-Za-z0-9._~+/=-]{16,}"#, #"\bsk-[A-Za-z0-9_-]{16,}"#, #"\b(ghp|gho|ghu|ghs)_[A-Za-z0-9]{20,}"#, #"\bgithub_pat_[A-Za-z0-9_]{20,}"#,
        #"\bxox[abprs]-[A-Za-z0-9-]{10,}"#, #"\bAKIA[0-9A-Z]{16}\b"#, #"-----BEGIN [A-Z ]*-----"#,
        #"(?i)(key|token|secret)["']?\s*[:=]?\s*["']?(?=[A-Za-z0-9+/=_-]*\d)[A-Za-z0-9+/=_-]{41,}"#,
    ]
    private static func hit(_ s: String, _ pattern: String) -> Bool { s.range(of: pattern, options: .regularExpression) != nil }
    static func links(_ s: String) -> [String] { s.matches(of: /https?:\/\/[^\s)>\]"']+/).map { String($0.0) } }
    private static func personal(_ s: String) -> Bool {
        hit(s, #"[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}"#)
            || s.matches(of: /\+?\d[\d ().\-]{7,}\d/).contains { m in
                (9...15).contains(m.0.count(where: \.isNumber)) && s[..<m.range.lowerBound].last.map { $0.isLetter || $0.isNumber || "._".contains($0) } != true && s[m.range.upperBound...].first.map { $0.isLetter || $0.isNumber || $0 == "_" } != true
            }
    }

    /// `faults` keep a skill from being saved, `notes` are shown beside it.
    static func check(_ t: SkillText, has state: (String) -> Has = { _ in .ready }) -> (faults: [SkillFault], notes: [SkillFault]) {
        var faults: [SkillFault] = [], notes: [SkillFault] = []
        if !named(t.name) { faults.append(.init(code: "fm.name", field: "name", words: "The name: \(nameRule)")) }
        if !described(t.about) { faults.append(.init(code: "fm.description", field: "description", words: "When to use it: at least 1 and at most \(SkillLimits.about) letters, without < and >.")) }
        if t.body.utf16.count > SkillLimits.body { faults.append(.init(code: "body.limit", field: "body", words: "The steps are longer than 20,000 letters. Move detail to a file.")) }
        if t.files.count > SkillLimits.files { faults.append(.init(code: "file.count", field: "files", words: "A skill has at most \(SkillLimits.files) files.")) }
        for f in t.files where f.bytes > SkillLimits.fileBytes { faults.append(.init(code: "file.size", field: f.path, words: "\(f.path): over 32 KB.")) }
        if t.body.utf8.count + t.files.reduce(0, { $0 + $1.bytes }) > SkillLimits.allBytes { faults.append(.init(code: "file.size", field: "files", words: "The files are larger than 256 KB together.")) }
        let all = [("name", t.name), ("description", t.about), ("body", t.body)] + t.files.map { ($0.path, $0.text) } + t.extra.map { ($0.key, $0.value) } + [("allowed-tools", t.tools.joined(separator: " "))]
        if let at = all.first(where: { s in secrets.contains { hit(s.1, $0) } }) { faults.append(.init(code: "save.secret", field: at.0, words: "Looks like a secret. Remove it.")) }
        if let at = all.first(where: { has($0.1, steering) }) { faults.append(.init(code: "save.control", field: at.0, words: "Contains control or direction characters.")) }
        if all.contains(where: { has($0.1, unseen) }) { notes.append(.init(code: "save.hidden", field: "body", words: "Hidden characters were removed.")) }
        let found: [String] = all.flatMap { (_, words) -> [String] in links(words) }
        let hosts = found.compactMap { l in l.split(separator: "/").dropFirst().first?.split(separator: "?").first.map(String.init) }.reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        if !hosts.isEmpty { notes.append(.init(code: "save.link", field: "body", words: "Links: \(hosts.joined(separator: ", ")). Check before saving.")) }
        if all.contains(where: { personal($0.1) }) { notes.append(.init(code: "save.personal", field: "body", words: "Contains personal details.")) }
        for n in t.tools where state(n) == .missing { notes.append(.init(code: "save.tool", field: "allowed-tools", words: "Not available here: \(n)")) }
        return (faults, notes)
    }
    /// As it is kept, without characters that nobody can see.
    static func tidy(_ t: SkillText) -> SkillText {
        func clean(_ s: String) -> String { has(s, unseen) ? String(String.UnicodeScalarView(s.unicodeScalars.filter { !unseen.contains($0.value) })) : s }
        return SkillText(name: clean(t.name), about: clean(t.about), body: clean(t.body), tools: t.tools, extra: t.extra.map { .init(key: $0.key, value: clean($0.value)) }, files: t.files.map { .init(path: $0.path, text: clean($0.text)) })
    }
}
