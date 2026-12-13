import Foundation

/// One skill of a file that was opened. `text` is nil when it cannot be used, and `faults` then says why.
nonisolated struct SkillFound: Equatable, Identifiable {
    var folder = "", text: SkillText?, faults: [SkillFault] = [], notes: [SkillFault] = []
    let id = UUID()
}

/// Reads and writes skills as folders with a `SKILL.md`, the open form that other assistants use too. The checks are those of Android.
nonisolated enum SkillPack {
    static func read(_ url: URL) throws -> [SkillFound] {
        guard let d = try? Data(contentsOf: url) else { throw ToolFault("This file cannot be opened.") }
        return try d.starts(with: [0x50, 0x4B]) ? zip(d) : files([("SKILL.md", d)])
    }
    static func zip(_ d: Data) throws -> [SkillFound] {
        func refuse(_ code: String, _ words: String) -> SkillFault { SkillFault(code: code, field: "zip", words: words) }
        if d.count > SkillLimits.zipBytes { throw refuse("zip.size", "The zip is over 2 MB.") }
        guard let z = try? Zip(d, most: SkillLimits.unpacked) else { throw refuse("zip.bad", "That is not a readable zip.") }
        let names = z.names.sorted()
        if names.count > SkillLimits.zipEntries { throw refuse("zip.size", "The zip has more than \(SkillLimits.zipEntries) entries.") }
        if let l = z.links.first { throw refuse("zip.path", "A link inside the zip: \(l)") }
        for n in names {
            if n.hasPrefix("/") || n.prefixMatch(of: /[A-Za-z]:/) != nil { throw refuse("zip.path", "An absolute path: \(n)") }
            if n.contains("\\") || n.contains("\0") { throw refuse("zip.path", "A path with a backslash or NUL: \(n)") }
            if n.split(separator: "/").contains("..") { throw refuse("zip.path", "A path outside its folder: \(n)") }
        }
        do { return files(try names.filter { !$0.hasSuffix("/") }.compactMap { n in try z.part(n).map { (n, $0) } }) } catch let e as ToolFault { throw refuse("zip.bad", e.errorDescription ?? "") }
    }
    /// Each folder at the top is one skill. A `SKILL.md` without a folder is one with the name that stands in it.
    static func files(_ all: [(path: String, data: Data)]) -> [SkillFound] {
        var folders: [(name: String, files: [(String, Data)])] = []
        for (p, d) in all where !p.hasPrefix("__MACOSX/") && !p.hasSuffix(".DS_Store") {
            let cut = p.firstIndex(of: "/"), folder = cut.map { String(p[..<$0]) } ?? "", rest = cut.map { String(p[p.index(after: $0)...]) } ?? p
            if let i = folders.firstIndex(where: { $0.name == folder }) { folders[i].files.append((rest, d)) } else { folders.append((folder, [(rest, d)])) }
        }
        return folders.map { skill($0.name, $0.files) }
    }

    private static func skill(_ folder: String, _ files: [(path: String, data: Data)]) -> SkillFound {
        var out = SkillFound(folder: folder)
        func fail(_ code: String, _ words: String) -> SkillFound { out.faults = [SkillFault(code: code, words: words)]; return out }
        guard let md = files.first(where: { $0.path == "SKILL.md" }) else { return fail("skill.missing", "No SKILL.md in \(folder.isEmpty ? "the file" : folder).") }
        guard let raw = String(data: md.data, encoding: .utf8) else { return fail("file.encoding", "SKILL.md is not valid UTF-8.") }
        let head: SkillHead.Parsed
        do { head = try SkillHead.parse(raw) } catch { return fail("fm.parse", error.told("Its first lines cannot be read.")) }
        let name = head.fields["name"] ?? "", about = head.fields["description"] ?? ""
        if !SkillRules.named(name) { return fail("fm.name", "The name: \(SkillRules.nameRule)") }
        if !folder.isEmpty, name != folder { return fail("fm.name.folder", "name \(name) differs from the folder \(folder).") }
        if !SkillRules.described(about) { return fail("fm.description", "Its description has at least 1 and at most \(SkillLimits.about) letters, without < and >.") }
        if !head.toolsAreWords { return fail("fm.allowed", "allowed-tools must be a space-separated string.") }
        var kept: [SkillFile] = []
        func leave(_ code: String, _ path: String, _ words: String) { out.notes.append(.init(code: code, field: path, words: "\(words): \(path)")) }
        for f in files where f.path != "SKILL.md" {
            let type = f.path.split(separator: "/").last.flatMap { $0.contains(".") ? $0.split(separator: ".").last : nil }.map { $0.lowercased() } ?? ""
            if !SkillLimits.types.contains(type) { leave("file.type", f.path, "Not supported"); continue }
            if f.data.count > SkillLimits.fileBytes { return fail("file.size", "\(f.path) is over 32 KB.") }
            guard let words = String(data: f.data, encoding: .utf8) else { leave("file.encoding", f.path, "Not supported"); continue }
            if f.path.count(where: { $0 == "/" }) > SkillLimits.depth { leave("file.depth", f.path, "Too deep"); continue }
            if type == "js" { leave("script", f.path, "A script, which the iPhone keeps and does not run") }
            kept.append(.init(path: f.path, text: words.replacingOccurrences(of: "\r\n", with: "\n")))
        }
        if head.body.utf16.count > SkillLimits.body { return fail("body.limit", "Its steps are longer than 20,000 letters.") }
        let text = SkillText(name: name, about: about, body: head.body, tools: (head.fields["allowed-tools"] ?? "").split(whereSeparator: \.isWhitespace).map(String.init), extra: head.extra, files: kept.sorted { $0.path < $1.path })
        let found = SkillRules.check(text)
        out.notes += found.notes
        if var f = found.faults.first { if f.code.hasPrefix("save.") { f.code = "save.check" }; out.faults = [f]; return out }
        out.text = SkillRules.tidy(text)
        return out
    }

    /// One folder for each skill, zipped. The same skills are always the same bytes.
    static func zipped(_ all: [SkillText]) throws -> Data {
        var out = Data()
        let z = ZipWriter { out += $0 }
        for s in all.sorted(by: { $0.name < $1.name }) {
            try z.add("\(s.name)/SKILL.md", Data(s.markdown.utf8))
            for f in s.files.sorted(by: { $0.path < $1.path }) { try z.add("\(s.name)/\(f.path)", Data(f.text.utf8)) }
        }
        try z.finish()
        return out
    }
}
