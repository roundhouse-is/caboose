import Foundation
import SwiftData
import Testing
@testable import Caboose

private func md(_ name: String = "my-skill", _ about: String = "Does it. Use when asked.", _ body: String = "Step 1.\n") -> String { "---\nname: \(name)\ndescription: \(about)\n---\n\(body)" }
private func zip(_ parts: (String, String)...) throws -> Data {
    var out = Data()
    let z = ZipWriter { out += $0 }
    for (n, t) in parts { try z.add(n, Data(t.utf8)) }
    try z.finish()
    return out
}

/// What a skill is, as both apps read `skills.json`.
struct SkillVectorTests {
    private func rows(_ j: JSON, _ key: String) -> [[JSON]] { (j[key]?.items ?? []).compactMap(\.items) }

    @Test func aSkillIsTheSameFileOnBothPhones() throws {
        for o in try vectors("skills")["files"]?.items ?? [] {
            func s(_ k: String) -> String { o[k]?.text ?? "" }
            func pairs(_ k: String) -> [(String, String)] { rows(o, k).map { ($0[0].text ?? "", $0[1].text ?? "") } }
            let t = SkillText(name: s("name"), about: s("description"), body: s("body"), tools: o["tools"]?.items?.compactMap(\.text) ?? [], extra: pairs("extra").map { .init(key: $0, value: $1) }, files: pairs("files").map { .init(path: $0, text: $1) })
            #expect(t.markdown == s("markdown") && t.hash == s("hash"))
            let back = try #require(SkillPack.zip(SkillPack.zipped([t])).first?.text)
            #expect(back.hash == t.hash && back.about == t.about && back.extra == t.extra && back.tools == t.tools)
        }
    }
    @Test func wordsLinesAndHintsAreTheSame() throws {
        let all = try vectors("skills"), five = rows(all, "skills")
        for r in rows(all, "words") { #expect(SkillIndex.words(r[0].text ?? "").sorted().joined(separator: " ") == r[1].text, "\(r[0])") }
        let pool = five.enumerated().map { i, r in SkillLine(name: r[0].text ?? "", about: r[1].text ?? "", changed: Date(timeIntervalSince1970: Double(five.count - i))) }
        #expect(pool.count == 5)
        for r in rows(all, "chosen") { #expect(SkillIndex.chosen(pool, first: r[1].text ?? "", .of(window: r[0].count ?? 0)).map(\.name).joined(separator: " ") == r[2].text, "\(r[1])") }
        for r in rows(all, "hints") { #expect(SkillIndex.hints(pool, r[0].text ?? "", loaded: [], .of(window: 32_768)).joined(separator: " ") == r[1].text, "\(r[0])") }
        #expect(pool[3].line == "- weekly-report: Build the weekly status report from calendar and notes. Use when asked for a weekly update or..." && SkillIndex.cost(pool[3].line) == 30)
        #expect(SkillIndex.hints(pool, "triage my inbox", loaded: ["email-triage"], .of(window: 32_768)).isEmpty)
    }
}

/// Opening a file. The cases are those of `SkillPackTest` and `SkillSpecTest` on Android.
struct SkillPackTests {
    private func one(_ parts: (String, String)...) throws -> SkillFound {
        var out = Data()
        let z = ZipWriter { out += $0 }
        for (n, t) in parts { try z.add(n, Data(t.utf8)) }
        try z.finish()
        let all = try SkillPack.zip(out)
        #expect(all.count == 1)
        return all[0]
    }
    private func code(_ zip: Data) -> String? { do { _ = try SkillPack.zip(zip); return nil } catch { return (error as? SkillFault)?.code } }

    @Test func aZipThatCouldReachOutsideIsRefusedWhole() throws {
        for bad in ["../evil/SKILL.md", "/abs/SKILL.md", "a/../../x/SKILL.md", "a\\b/SKILL.md", "C:/x/SKILL.md"] { #expect(code(try zip(("good/SKILL.md", md("good")), (bad, md("evil")))) == "zip.path", "\(bad)") }
        var link = try zip(("a/SKILL.md", md("a")), ("a/z", "x"))
        // The second part is marked as a link in the list at the end.
        let at = try #require(link.range(of: Data([0x50, 0x4B, 1, 2]), options: .backwards)).lowerBound
        link[at + 5] = 3; link[at + 40] = 0xFF; link[at + 41] = 0xA1
        #expect(code(link) == "zip.path")
        #expect(code(Data(count: 2 * 1_024 * 1_024 + 1)) == "zip.size" && code(Data(count: 100)) == "zip.bad")
        var many = Data()
        let z = ZipWriter { many += $0 }
        for i in 0...200 { try z.add("s/f\(i).md", Data("x".utf8)) }
        try z.finish()
        #expect(code(many) == "zip.size")
    }
    @Test func whatIsWrongIsNamed() throws {
        for (folder, text, want) in [
            ("a", "no front", "fm.parse"), ("a", "---\nname: a\ndescription: x\n", "fm.parse"), ("weekly_report", md("Weekly_Report"), "fm.name"), ("a", "---\ndescription: x\n---\n", "fm.name"),
            ("a", "---\nname: a\ndescription:\n---\n", "fm.description"), ("a", md("a", "has <tag>"), "fm.description"), ("a", md("a", String(repeating: "x", count: 1_025)), "fm.description"),
            ("a", "---\nname: a\ndescription: x\nallowed-tools:\n  - one\n  - two\n---\n", "fm.allowed"), ("a", "---\nname: a\ndescription: x\nallowed-tools: [one, two]\n---\n", "fm.allowed"),
            ("my-skill", md("other-skill"), "fm.name.folder"), ("a", md("a", "x", String(repeating: "x", count: 20_001)), "body.limit"),
            ("a", md("a", "x", "Authorization: Bearer abcdef0123456789abcdef0123456789"), "save.check"),
        ] { let f = try one(("\(folder)/SKILL.md", text)); #expect(f.text == nil && f.faults.map(\.code) == [want], "\(want)") }
        #expect(try one(("s/skill.md", md("s"))).faults.map(\.code) == ["skill.missing"])
        #expect(try SkillPack.zip(zip(("a/SKILL.md", md("a")), ("b/SKILL.md", "junk"), ("c/SKILL.md", md("c")))).map { $0.text != nil } == [true, false, true], "one that is broken does not stop the others")
    }
    @Test func filesThatDoNotFitStayOut() throws {
        let f = try one(("a/SKILL.md", md("a")), ("a/references/model.bin", "x"), ("a/scripts/run.py", "print(1)"), ("a/references/ok.md", "fine"), ("a/references/1/2/3/4/deep.md", "x"), ("a/scripts/a.js", "var a = 1;"))
        #expect(f.text?.files.map(\.path) == ["references/ok.md", "scripts/a.js"] && Set(f.notes.map(\.code)) == ["file.type", "file.depth", "script"])
        #expect(try one(("a/SKILL.md", md("a")), ("a/references/big.md", String(repeating: "x", count: 32 * 1_024 + 1))).faults.map(\.code) == ["file.size"])
        let bad = SkillPack.files([("a/SKILL.md", Data(md("a").utf8)), ("a/references/bin.md", Data([0xC3, 0x28]))])[0]
        #expect(bad.notes.map(\.code) == ["file.encoding"] && bad.text?.files.isEmpty == true)
    }
    @Test func aSingleFileIsReadWithItsMarksAndLineEnds() throws {
        let t = try #require(SkillPack.files([("SKILL.md", Data(("\u{FEFF}" + md("crlf", "'It''s' ok").replacingOccurrences(of: "\n", with: "\r\n")).utf8))]).first?.faults)
        #expect(t.first?.code == "fm.parse" || t.isEmpty)
        let s = try #require(SkillPack.files([("SKILL.md", Data(("\u{FEFF}" + md("crlf", ">\n  Two\n  lines. # no").replacingOccurrences(of: "\n", with: "\r\n")).utf8))]).first?.text)
        #expect(s.name == "crlf" && s.about == "Two lines. # no" && s.body == "Step 1.\n")
        let h = try SkillHead.parse("---\nname: \"a\"\ndescription: plain\n  goes on # note\nmetadata:\n  a: 1\nallowed-tools: 'x y'\n---\n")
        #expect(h.fields == ["name": "a", "description": "plain goes on # note", "allowed-tools": "x y"] && h.extra == [.init(key: "metadata", value: "\n  a: 1")])
    }
    @Test func whatAPersonShouldKnowIsSaidAndHiddenSignsGo() {
        let t = SkillText(name: "a", about: "b", body: "See https://example.com/x?y and ask me@example.com or +49 170 1234567.\u{200B}", tools: ["nowhere"])
        let codes = SkillRules.check(t) { _ in .missing }.notes.map(\.code)
        #expect(codes == ["save.hidden", "save.link", "save.personal", "save.tool"] && SkillRules.check(t).notes[1].words == "Links: example.com. Check before saving.")
        #expect(!SkillRules.tidy(t).body.contains("\u{200B}") && SkillRules.check(SkillText(name: "a", about: "b", body: "On 2026-12-13.")).notes.isEmpty)
        #expect(SkillRules.check(SkillText(name: "a", about: "b", body: "abc\u{202E}def")).faults.map(\.code) == ["save.control"])
    }
}

/// The skills of a phone, and the tool that the chat model has for them.
struct SkillTests {
    private let store: Store, library: SkillLibrary
    init() throws { store = try fresh().store; library = SkillLibrary(context: store.context) }
    private func turn(_ window: Int = 32_768, sent: [KeptTurn] = [], off: Set<String> = []) -> SkillTurn { SkillTurn(library, window: window, sent: sent, tools: Tools.all) { off.contains($0.name) ? .off : $0.usual } }
    private func ask(_ t: SkillTurn, _ fields: (String, String)...) throws -> String { t.run(try #require(Arguments(JSON.object(fields.map { .init($0.0, .string($0.1)) }).encoded))) }
    @discardableResult private func add(_ name: String, _ about: String = "Does it.", _ body: String = "Steps.", _ source: Skill.Source = .mine, tools: [String] = [], files: [SkillFile] = []) throws -> Skill { try library.add(SkillText(name: name, about: about, body: body, tools: tools, files: files), source) }

    @Test func aSkillIsFoundLoadedOnceAndNamedWhenItIsNot() throws {
        try add("recipe-scaler", "Scale a recipe to a different number of servings.", String(repeating: "x", count: 384))
        let t = turn()
        #expect(try ask(t, ("op", "list"), ("q", "scale my recipe")) == "skills: 1\nrecipe-scaler: Scale a recipe to a different number of servings." && ask(t, ("op", "list"), ("q", "zebra")) == "skills: 0")
        let first = try ask(t, ("op", "load"), ("name", "recipe-scaler"))
        #expect(first == "[skill recipe-scaler v1 mine, 96 tokens]\n\(String(repeating: "x", count: 384))\n[end skill]")
        #expect(try ask(t, ("op", "load"), ("name", "recipe-scaler")) == "already loaded: recipe-scaler v1" && ask(t, ("op", "load"), ("name", "recipe")) == "error: no skill named recipe. Closest: recipe-scaler.")
        // The next turn still sends that, and one where it was cut does not.
        func sent(_ r: String) -> [KeptTurn] { [KeptTurn(rounds: [KeptRound("", [KeptCall(id: "1", name: SkillTool.name, arguments: "{}", result: r)])])] }
        #expect(try ask(turn(sent: sent(first)), ("op", "load"), ("name", "recipe-scaler")) == "already loaded: recipe-scaler v1")
        #expect(try ask(turn(sent: sent(Prompt.cap(first, 60))), ("op", "load"), ("name", "recipe-scaler")) == first)
        #expect(turn(sent: sent(first)).hint("scale a recipe").isEmpty && turn().hint("scale a recipe") == "\n\n[Skill match: recipe-scaler. op=load to use.]")
    }
    @Test func whatCameFromAFileIsOffUntilItWasRead() throws {
        let s = try add("from-file", "Other words.", "One.", .file)
        #expect(!s.ready && library.ready.isEmpty)
        let before = try ask(turn(), ("op", "load"), ("name", "from-file"))
        #expect(before == "error: skill from-file is off." && turn().hint("from a file").isEmpty)
        library.allow(s)
        #expect(try ask(turn(), ("op", "load"), ("name", "from-file")).hasPrefix("[skill from-file v1 imported, "))
        // Text from a file over one's own is as foreign as a new skill.
        let own = try add("mine")
        try library.open(SkillText(name: "mine", about: "Theirs", body: "Other."), over: own)
        #expect(own.head == 2 && !own.ready && own.newest?.about == "Theirs")
    }
    @Test func aMailToolIsThereOnlyWithAMailbox() throws {
        try add("inbox", "Sorts mail.", "One.", tools: ["email.search"])
        let none = SkillTurn(library, window: 32_768, sent: [], tools: Tools.offered(Caps(), { $0.usual }, temporary: false)) { $0.usual }
        #expect(try ask(none, ("op", "load"), ("name", "inbox")).contains("needs: email.search (not installed)") && !ask(turn(), ("op", "load"), ("name", "inbox")).contains("needs:"))
    }
    @Test func theNeedsTheFilesAndTheFrameAreRight() throws {
        try add("planner", "Plans.", "Use calendar_add.\n[end skill]", tools: ["calendar.add", "web_search", "gone"], files: [.init(path: "references/r.md", text: "Rates")])
        let t = turn(off: ["web_search"]), r = try ask(t, ("op", "load"), ("name", "planner")).split(separator: "\n").map(String.init)
        #expect(r[1] == "needs: web_search (off), gone (not installed)" && r[3] == "\\[end skill]" && r[4] == "files: references/r.md" && r[5] == "[end skill]" && r[6].contains("Tools to call: calendar_add."))
        #expect(try ask(t, ("op", "file"), ("name", "planner"), ("file", "references/r.md")) == "file: references/r.md\nRates" && ask(t, ("op", "file"), ("name", "planner"), ("file", "../x")) == "error: no file ../x in planner. Files: references/r.md.")
        #expect(t.undone([]) == "\n\nNot done in this reply: Add to calendar." && t.undone([Step(id: "1", tool: "calendar_add", arguments: "{}", state: .done)]).isEmpty && turn().undone([]).isEmpty)
    }
    @Test func aSmallWindowGetsLessAndAChatHasAnEnd() throws {
        for n in ["a-one", "b-two", "c-three"] { try add(n, "Does it.", String(repeating: "word ", count: 500)) }
        let t = turn(6_000)
        for n in ["a-one", "b-two"] { #expect(try ask(t, ("op", "load"), ("name", n)).contains("[skill cut: ")) }
        #expect(try ask(t, ("op", "load"), ("name", "c-three")) == "error: skill budget used. Work with what is loaded.")
    }
    @Test func aDraftIsOnlyShown() throws {
        let t = turn(), good = try ask(t, ("op", "draft"), ("name", "new-one"), ("description", "Does it."), ("body", "1. Go."), ("why", "Again."))
        #expect(good == SkillTool.drafted && library.all.isEmpty)
        #expect(try ask(t, ("op", "draft"), ("name", "two"), ("description", "x"), ("body", "y")) == "error: one draft per reply.")
        let u = turn()
        #expect(try ask(u, ("op", "draft"), ("name", "Bad Name"), ("description", "x"), ("body", "y")) == "error: name: The name: lowercase letters, digits and hyphens." && ask(u, ("op", "draft"), ("name", "Bad Name"), ("description", "x"), ("body", "y")) == "error: draft not shown.")
        let d = SkillTool.draft(Step(id: "1", tool: SkillTool.name, arguments: #"{"op":"draft","name":"new-one","description":"Does it.","body":"1. Go.","why":"Again."}"#, state: .done, result: good))
        #expect(d?.text == SkillText(name: "new-one", about: "Does it.", body: "1. Go.") && d?.why == "Again.")
    }
    @Test func versionsStayAndCanComeBack() throws {
        let s = try add("a"), id = s.key
        var at = library
        func save(_ body: String, _ o: SkillVersion.Origin = .better, after: Double = 600) throws { at.now += after; try at.save(s, SkillText(name: "x", about: "Does it.", body: body), o) }
        try save("Two."); try save("Two.")
        #expect(s.head == 2 && s.name == "a", "the same text is no new version, and the name stays")
        try save("Three.", .edit); try save("Four.", .edit, after: 60)
        #expect(s.head == 3 && s.text?.body == "Four.", "two quick edits are one")
        at.now += 600
        try at.restore(s, try #require(s.versions.first { $0.number == 1 }))
        #expect(s.head == 4 && s.text?.body == "Steps." && s.newest?.why == "Restored v1")
        for i in 0..<30 { try save("N\(i)") }
        #expect(s.versions.count == 20 && s.ordered.last?.number == 1 && s.ordered.first?.number == 34 && id.count == 26)
        #expect(throws: SkillFault.self) { try library.add(SkillText(name: "a", about: "b", body: "c")) }
        #expect(library.free("a") == "a-2" && library.free("b") == "b")
    }
    @Test func eachPlaceOfAChangeIsKeptOrLeft() {
        let d = SkillDiff("a\nb\nc\nd", "a\nB\nc\nd\ne")
        #expect(d.changes == 2 && d.text(keeping: [0, 1]) == "a\nB\nc\nd\ne" && d.text(keeping: [0]) == "a\nB\nc\nd" && d.text(keeping: [1]) == "a\nb\nc\nd\ne" && d.text(keeping: []) == "a\nb\nc\nd")
    }

    // MARK: In a chat

    @Test func aChatNamesLoadsAndFollowsASkill() async throws {
        let s = try StandIn(.call("skill", #"{"op":"load","name":"weekly-report"}"#), .words("Here is the report."), .words("Sure.")), (a, c) = try saved(s)
        try a.skills.add(SkillText(name: "weekly-report", about: "Build the weekly report.", body: "1. Read the calendar."))
        c.submit("The weekly report, please"); await c.wait()
        let system = JSON.parse(s.chats[0].body)?["messages"]?.items?.first?["content"]?.text ?? ""
        #expect(system.hasSuffix(SkillIndex.head + "\n- weekly-report: Build the weekly report.") && s.chats[0].body.contains("[Skill match: weekly-report."))
        #expect(s.chats[1].body.contains("[skill weekly-report v1 mine, ") && c.entries.last?.steps.map(\.heading) == ["Use the skill weekly-report"] && c.entries.last?.text == "Here is the report.")
        try a.skills.add(SkillText(name: "later", about: "Something else.", body: "Go."))
        c.submit("The weekly report again"); await c.wait()
        #expect(JSON.parse(s.chats[2].body)?["messages"]?.items?.first?["content"]?.text == system && s.chats[2].body.contains("1. Read the calendar.") && s.chats[2].body.components(separatedBy: "[Skill match").count == 2, "what is loaded needs no second hint")
    }
    @Test func offAndATemporaryChatHaveNone() async throws {
        let s = try StandIn(.words("Hello."), .words("Hello.")), (a, c) = try saved(s)
        try a.skills.add(SkillText(name: "weekly-report", about: "Build the weekly report.", body: "Go."))
        a.settings.levels[SkillTool.name] = .off
        c.submit("The weekly report"); await c.wait()
        #expect(!a.skilled() && !s.chats[0].body.contains("weekly-report:") && !s.chats[0].body.contains("Skill match") && !s.chats[0].body.contains(#""name":"skill""#))
        a.settings.levels[SkillTool.name] = nil
        #expect(a.skilled() && !a.skilled(true) && !Tools.offered(a.caps, a.settings.level, temporary: true).contains { $0.name == SkillTool.name })
    }
    @Test func skillsMoveWithABackup() async throws {
        let a = try fresh(), b = try fresh(), file = URL.temporaryDirectory.appending(path: "\(UUID().uuidString)/s.cbk")
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        let t = SkillText(name: "weekly-report", about: "Build it.", body: "1. Go.", tools: ["web_search"], extra: [.init(key: "license", value: "MIT")], files: [.init(path: "references/r.md", text: "Rates")])
        let mine = try a.skills.add(t)
        try a.skills.save(mine, SkillText(name: "x", about: "Build it well.", body: "1. Go.\n2. Stop."), .better, why: "Clearer.")
        a.skills.allow(try a.skills.add(SkillText(name: "read", about: "x", body: "y"), .file)); try a.skills.add(SkillText(name: "unread", about: "x", body: "y"), .file)
        try b.skills.add(SkillText(name: "old", about: "x", body: "y"))
        _ = try await BackupMake.write(a, pass: "", pictures: true, to: file)
        _ = try await BackupRestore.run(b, file, pass: "")
        let all = b.skills.all, s = try #require(all.first { $0.name == "weekly-report" })
        #expect(all.map(\.name) == ["read", "unread", "weekly-report"] && all.map(\.ready) == [true, false, true] && s.key == mine.key && s.head == 2)
        #expect(s.versions.first { $0.number == 1 }?.text(s.name) == t && s.newest?.why == "Clearer." && s.newest?.origin == .better && s.newest?.mark == mine.newest?.mark)
    }
}
