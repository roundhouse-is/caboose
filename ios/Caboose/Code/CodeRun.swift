import Foundation

/// The pure parts of `code_run`: what a call asks for and the words of its result. They are those of the Android app, see `code-run.json`.
nonisolated enum CodeRun {
    static let name = "code_run"
    /// The first sentence is all that a small model gets.
    static let description = "Run JavaScript for sums and for tables in files; it cannot draw a chart. Print with console.log; the value of the last expression is returned. No network. To count, add up or sort what is in an attached file, name it in file: the variable text then has all of it, so never copy rows into the code. Stops after 5 seconds."
    static let maxOut = 4_000, maxCode = 20_000, seconds = 5.0

    @MainActor static func run(_ a: Arguments, _ c: ToolContext) async throws -> String {
        try language(a.text("language"))
        let code = try code(a.text("code")), file = a.text("file").isBlank ? nil : try c.whole(a.text("file"))
        let end = try await CodeRoom.run(code, text: file?.text), words = told(end, text: file != nil)
        guard end.good else { throw ToolFault(String(words.dropFirst("Error: ".count))) }
        return words + (file.map { $0.missing.isEmpty ? "" : "\n[\($0.missing)]" } ?? "")
    }

    /// There is only JavaScript here.
    static func language(_ asked: String) throws {
        let l = asked.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard ["", "js", "javascript"].contains(l) else { throw ToolFault("Unknown language \"\(l.prefix(20))\". Use js.") }
    }
    static func code(_ c: String) throws -> String {
        if c.isBlank { throw ToolFault("There is no code to run.") }
        if c.utf16.count > maxCode { throw ToolFault("The code is longer than \(maxCode) characters.") }
        return c
    }

    /// What the worker sent. A script can send words of its own in its place, and then they are what it printed.
    static func read(_ message: String) -> CodeEnd {
        guard let j = JSON.parse(message), j.fields != nil else { return .said(CodeSaid(out: message)) }
        func part(_ k: String) -> String { j[k]?.text ?? "" }
        let s = CodeSaid(out: part("out"), err: part("err"), value: part("value"), why: part("why"))
        return s.why.contains("RangeError: Out of memory") ? .full : .said(s)
    }

    static func shape(_ out: String, _ err: String, _ value: String) -> String {
        var s = out
        func line() { if !s.isEmpty, !s.hasSuffix("\n") { s += "\n" } }
        if !err.isBlank { line(); s += "[stderr]\n" + err }
        if !value.isEmpty { line(); s += "=> " + value }
        s = s.trimmingCharacters(in: .whitespacesAndNewlines)
        if s.isEmpty { return "(no output)" }
        return s.utf16.count <= maxOut ? s : "\(String(decoding: s.utf16.prefix(maxOut), as: UTF16.self))\n[output cut at \(maxOut) characters]"
    }

    /// The whole result for the model. `text` is whether the script had the words of a file.
    static func told(_ end: CodeEnd, text: Bool) -> String {
        switch end {
        case .said(let s) where s.why.isEmpty: return shape(s.out, s.err, s.value)
        case .said(let s):
            let words = "Error: the code stopped before its end.\n" + shape(s.out, s.err.isBlank ? s.why : s.err.trimmingCharacters(in: .newlines) + "\n" + s.why, "")
            return words + (!text && noText.matches(s.why) ? "\nName the file in file, then text is there." : "")
        case .late: return "Error: stopped, the script ran longer than 5 seconds."
        case .full: return "Error: stopped, the script used too much memory."
        case .left: return "Error: stopped, a script runs only while Caboose is open."
        case .broken: return "Error: code cannot run on this iPhone now."
        }
    }
    private static let noText = Pattern(#"Can't find variable: text\b"#)
}
