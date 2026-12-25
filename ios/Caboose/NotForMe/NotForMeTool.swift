import Foundation
import SwiftData

/// The person says a place is not for them, or may be suggested again. It changes only what Caboose suggests, on this phone, and is
/// undone in one tap, so it asks nothing first: a receipt with Undo stands in the chat.
enum NotForMeTool {
    nonisolated static let name = "not_for_me"
    static let description = "The user says a place, business or person to go to is not for them (\"not Brenner, he is too far\"), or that it may be suggested again (again: yes). " +
        "It is then left out of searches and suggestions on this phone. Give its name and what you know of its address, web site and phone; reason only when the user gave one."
    private static let undoAction = "not_for_me"

    static func place(_ s: (String) -> String) -> NotForMe.Place {
        NotForMe.Place(name: s("name"), address: s("address"), host: s("site"), phone: s("phone"), reason: s("reason"))
    }

    static let tool = Tool(name: name, label: "Not for me", icon: "hand.raised", description: description, usual: .auto, levels: [.auto, .off],
        parameters: [("name", "Name of the place, business or person", true), ("address", "Street address, if known", false), ("site", "Web site, if known", false),
                     ("phone", "Phone number, if known", false), ("reason", "Only the reason the user gave, in a few words", false), ("again", "yes when the user says it may be suggested again", false)],
        ask: { a in a.text("name") }) { a, c in
        func s(_ k: String) -> String { a.text(k).trimmingCharacters(in: .whitespacesAndNewlines) }
        var p = place(s)
        let again = ["yes", "true", "1"].contains(s("again").lowercased())
        // A wrong site would leave out somebody else.
        if !again, !p.host.isEmpty, await !c.found().site(NotForMe.host(p.host)) { p.host = "" }
        guard !p.name.isEmpty else { throw ToolFault("Give the name of the place.") }
        guard let context = c.memories?.context else { throw ToolFault("Not for me is not available here.") }
        let list = NotSuggestedStore(context: context)
        if again { list.remove(p) } else { list.add(p) }
        let target = JSON.obj(("name", .string(p.name)), ("address", .string(p.address)), ("site", .string(p.host)), ("phone", .string(p.phone)), ("reason", .string(p.reason))).encoded
        c.setUndo(SelfHelp.encodeUndo(SelfHelpUndo(action: undoAction, target: target, old: again ? "again" : "add")))
        let said = again ? "It may be suggested again." : "It is left out of searches and suggestions on this phone from now on."
        return NotForMe.receipt(p, again: again) + "\n\n" + "\(said) A receipt with Undo is on the screen. Say so in one short sentence."
    }

    /// What the receipt says: the receipt part of the result.
    static func receipt(_ result: String) -> String {
        let head = result.components(separatedBy: "\n\n").first ?? result
        let lines = head.components(separatedBy: "\n")
        guard let first = lines.first else { return head }
        return lines.count > 1 ? first + ": " + lines.dropFirst().joined(separator: ", ") : first
    }

    /// Takes back a call from its receipt. Nil when `u` is not one of this tool's.
    static func undo(_ u: SelfHelpUndo, _ context: ModelContext) -> String? {
        guard u.action == undoAction, let o = JSON.parse(u.target), o.fields != nil else { return nil }
        let p = place { (o[$0]?.text ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
        let list = NotSuggestedStore(context: context)
        if u.old == "again" { list.add(p); return NotForMe.note(p.name) }
        list.remove(p); return NotForMe.againNote(p.name)
    }
}

/// The one step where web search results leave out the places the person said were not for them.
/// The results come as `Web.list` writes them, so they are read back in that same shape.
nonisolated enum NotForMeSearch {
    struct Out { let text: String; let trace: SearchTrace?; let leftOut: [String] }

    private struct Hit { let title: String, url: String, snippet: String }

    /// Splits `Web.list` text into what stands before the results and the results.
    private static func read(_ text: String) -> (head: [String], hits: [Hit])? {
        let lines = text.components(separatedBy: "\n")
        var head: [String] = [], hits: [Hit] = [], i = 0
        while i < lines.count {
            let l = lines[i]
            if let dot = l.firstIndex(of: "."), !l.hasPrefix(" "), let n = Int(l[..<dot]), n == hits.count + 1, l[l.index(after: dot)...].hasPrefix(" "), i + 2 < lines.count,
               lines[i + 1].hasPrefix("   "), lines[i + 2].hasPrefix("   ") {
                hits.append(Hit(title: String(l[l.index(dot, offsetBy: 2)...]), url: String(lines[i + 1].dropFirst(3)), snippet: String(lines[i + 2].dropFirst(3))))
                i += 3
            } else if hits.isEmpty { head.append(l); i += 1 } else { return nil }
        }
        return hits.isEmpty ? nil : (head, hits)
    }

    static func apply(_ text: String, _ trace: SearchTrace?, _ list: [NotForMe.Place]) -> Out {
        guard !list.isEmpty, let (head, hits) = read(text) else { return Out(text: text, trace: trace, leftOut: []) }
        let kept = NotForMe.filter(hits, list, title: \.title, url: \.url, snippet: \.snippet)
        guard !kept.leftOut.isEmpty else { return Out(text: text, trace: trace, leftOut: []) }
        let body = kept.kept.isEmpty ? "No results." : kept.kept.enumerated().map { "\($0 + 1). \($1.title)\n   \($1.url)\n   \($1.snippet)" }.joined(separator: "\n")
        let note = "Left out, the user said not for them: \(kept.leftOut.joined(separator: ", "))."
        var t = trace
        if t != nil {
            let gone = Set(hits.map(\.url)).subtracting(kept.kept.map(\.url))
            t!.sources = t!.sources.filter { !gone.contains($0.url) }
            t!.leftOut = kept.leftOut
        } else { t = SearchTrace(sources: [], leftOut: kept.leftOut) }
        return Out(text: (head + [body, note]).joined(separator: "\n"), trace: t, leftOut: kept.leftOut)
    }
}
