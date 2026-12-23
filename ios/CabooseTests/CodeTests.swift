import Foundation
import Observation
import Testing
import UIKit
@testable import Caboose

/// The scripts that the assistant runs. What they cannot reach is in `EscapeTests`.
@MainActor struct CodeTests {
    private func told(_ code: String, _ text: String? = nil, seconds: Double = CodeRun.seconds) async throws -> String { CodeRun.told(try await CodeRoom.run(code, text: text, seconds: seconds), text: text != nil) }

    /// The cases of `code-run.json`, which the Android app runs too.
    @Test func itAnswersAsOnAndroid() async throws {
        let all = try vectors("code-run")
        func cases(_ k: String) throws -> [JSON] { let c = try #require(all[k]?.items); #expect(!c.isEmpty); return c }
        func words(_ c: JSON, _ k: String) -> String { c[k]?.text ?? "" }
        for c in try cases("language") { #expect(((try? CodeRun.language(words(c, "asked"))) != nil) == (c["js"] == .bool(true)), "\(c.encoded)") }
        for c in try cases("code") { #expect(((try? CodeRun.code(String(repeating: "x", count: c["length"]?.count ?? -1))) != nil) == (c["runs"] == .bool(true)), "\(c.encoded)") }
        for c in try cases("shape") { #expect(CodeRun.shape(words(c, "out"), words(c, "err"), words(c, "value")) == words(c, "told")) }
        for c in try cases("cut") { #expect(CodeRun.shape(String(repeating: "x", count: c["length"]?.count ?? -1), "", "").hasSuffix("[output cut at 4000 characters]") == (c["cut"] == .bool(true))) }
        // Apart, so that a failure shows the answer: an expectation does not show what an `await` in it gave.
        for c in try cases("run") { let got = try await told(words(c, "code"), c["text"]?.text); #expect(got == words(c, "told")) }
    }
    @Test func itTakesTheLanguageOfToday() async throws {
        #expect(try await told("const a = [1, 2].map(x => x * 2); console.warn('w'); ({ sum: a[0] + a[1] })") == "[stderr]\nw\n=> {\"sum\":6}")
        #expect(try await told("(async () => { await null; return `${1 + 1}` })()") == "=> 2")
        #expect(try await told("'\u{1F682}'.repeat(3000)").hasSuffix("[output cut at 4000 characters]"))
    }
    @Test func aScriptThatFailsSaysWhy() async throws {
        let r = try await told("print('so far');\nnull.x")
        #expect(r.hasPrefix("Error: the code stopped before its end.\nso far\n[stderr]\nTypeError") && r.hasSuffix("(line 2)"), "\(r)")
        #expect(try await told("text.length").hasSuffix("\nName the file in file, then text is there."))
        #expect(try await !told("texts.length").contains("Name the file"))
        #expect(try await told("setTimeout(() => { throw new Error('late') }); new Promise(() => {})").contains("late"))
    }
    @Test func whatHangsOrFloodsIsEnded() async throws {
        let began = ContinuousClock.now
        for code in ["for (;;) {}", "(async () => { for (;;) await null })()"] { #expect(try await CodeRoom.run(code, seconds: 1) == .late, "\(code)") }
        #expect(ContinuousClock.now - began < .seconds(30))
        #expect(try await told("for (;;) console.log('x'.repeat(1000))", seconds: 1).hasPrefix("Error: stopped"))
        #expect(try await told("for (let i = 0; i < 1e5; i++) console.log('row ' + i)").hasSuffix("[output cut at 4000 characters]"))
        #expect(try await told("1 + 1") == "=> 2", "the next one runs")
    }
    @Test func tooMuchMemoryEndsTheScriptAndNotTheApp() async throws {
        let end = try await CodeRoom.run("const a = []; for (;;) a.push(new Uint8Array(1 << 28).fill(1))", seconds: 2)
        #expect(end == .full || end == .late, "\(end)")
        let long = try await told("'x'.repeat(2 ** 31 - 1) + 'x'")
        #expect(long == "Error: stopped, the script used too much memory.")
        #expect(try await told("1 + 1") == "=> 2")
    }
    /// A page whose web process ends as it starts, as one may just after a script that took too much memory, and that comes up again only
    /// when the test lets it, however long that takes.
    @Observable fileprivate final class SlowPage: CodePage {
        @ObservationIgnored var heard: ((CodePageEvent) -> Void)?
        var loads = 0
        var running = false
        var closed = false
        var hang: Stuck?
        func load() { loads += 1 }
        func run(_ code: String, _ text: String?) async -> String? {
            running = true
            heard?(.started)
            if let hang { await hang.here() }
            return #"{"value":"2"}"#
        }
        func close() { closed = true }
    }
    @Test func aWebProcessThatEndsAsItStartsIsNotTheScripts() async throws {
        let page = SlowPage()
        let t = Task { try await CodeRoom.run("1 + 1", in: page) }
        try await until { page.loads == 1 }
        page.heard?(.ended)
        try await until { page.loads == 2 }
        page.heard?(.ready)
        #expect(CodeRun.told(try await t.value, text: false) == "=> 2")
        #expect(page.closed)
    }
    @Test func aWebProcessThatEndsAfterThePageLoadsBeforeTheScriptStartsIsLoadedAgain() async throws {
        let page = SlowPage()
        let t = Task { try await CodeRoom.run("1 + 1", in: page) }
        try await until { page.loads == 1 }
        page.heard?(.ready)
        page.heard?(.ended)
        #expect(page.loads == 2)
        page.heard?(.ready)
        #expect(CodeRun.told(try await t.value, text: false) == "=> 2")
        #expect(page.closed)
    }
    @Test func aPageWhoseWebProcessKeepsEndingIsBroken() async throws {
        let page = SlowPage()
        let t = Task { try await CodeRoom.run("1 + 1", in: page) }
        for n in 1...CodeRoom.loads { try await until { page.loads == n }; page.heard?(.ended) }
        #expect(try await t.value == .broken && page.loads == CodeRoom.loads)
    }
    /// It can talk to the page, which takes one message of a fixed size and reads it as text.
    @Test func theAppTakesOneMessage() async throws {
        #expect(try await told("postMessage('mine'); for (let i = 0; i < 1e4; i++) postMessage('more')") == "mine")
        #expect(try await told("postMessage('x'.repeat(1e8))") == "(no output)")
        #expect(try await told("postMessage({ out: 'x' })") == "(no output)")
        #expect(try await told("postMessage('{\"out\":[1],\"why\":5}')") == "(no output)")
        #expect(try await told("typeof webkit + typeof window + typeof document + typeof localStorage") == "=> undefinedundefinedundefinedundefined")
    }
    @Test func nothingOfTheLastScriptIsThere() async throws {
        let open = "const db = new Promise((ok, no) => { const r = indexedDB.open('x', 1); r.onupgradeneeded = () => r.result.createObjectStore('s'); r.onsuccess = () => ok(r.result); r.onerror = no });"
        let keep = "globalThis.left = 1; \(open) (async () => { const t = (await db).transaction('s', 'readwrite'); t.objectStore('s').put('kept', 'k'); await new Promise(ok => t.oncomplete = ok); return 'ok' })()"
        let look = "\(open) (async () => { const q = (await db).transaction('s').objectStore('s').get('k'); await new Promise(ok => q.onsuccess = ok); return typeof left + ' ' + q.result })()"
        let first = try await told(keep), second = try await told(look)
        #expect(first == "=> ok" ? second == "=> undefined undefined" : first.hasPrefix("Error"), "\(first), \(second)")
        async let a = told("new Promise(ok => { const c = new BroadcastChannel('x'); c.onmessage = () => ok('heard'); setTimeout(() => ok('alone'), 1500) })")
        async let b = told("new Promise(ok => { const c = new BroadcastChannel('x'); const i = setInterval(() => c.postMessage(1), 50); setTimeout(() => ok('done'), 1500) })")
        #expect(try await [a, b] == ["=> alone", "=> done"])
    }
    /// Starts a script that never ends and returns once its worker is there.
    @Observable fileprivate final class Seen { var workers = 0 }
    private func endless(seconds: Double = 30) async throws -> Task<CodeEnd, Error> {
        let seen = Seen()
        nonisolated(unsafe) let heard = NotificationCenter.default.addObserver(forName: CodeRoom.working, object: nil, queue: nil) { _ in MainActor.assumeIsolated { seen.workers += 1 } }
        defer { NotificationCenter.default.removeObserver(heard) }
        let t = Task { try await CodeRoom.run("for (;;) {}", seconds: seconds) }
        // The room itself allows `CodeRoom.starts` for WebKit to load the page, which can take over ten seconds after heavy use.
        try await until(within: .seconds(CodeRoom.starts + 10)) { seen.workers > 0 }
        return t
    }
    @Test func stopEndsItAtOnce() async throws {
        let t = try await endless(seconds: 3_600)
        t.cancel()
        await #expect(throws: CancellationError.self) {
            _ = try await done("stop") { try await t.value }
        }
    }
    @Test func stopEndsAPageThatHangs() async throws {
        let page = SlowPage(), stuck = Stuck()
        defer { stuck.free() }
        page.hang = stuck
        let t = Task { try await CodeRoom.run("1 + 1", seconds: 3_600, in: page) }
        try await until { page.loads == 1 }
        page.heard?(.ready)
        try await until { page.running }
        t.cancel()
        await #expect(throws: CancellationError.self) {
            _ = try await done("stop ends the page") { try await t.value }
        }
        #expect(page.running && page.closed, "the stop comes while the script still hangs")
    }
    @Test func leavingCabooseEndsIt() async throws {
        let t = try await endless()
        NotificationCenter.default.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
        #expect(CodeRun.told(try await t.value, text: false) == "Error: stopped, a script runs only while Caboose is open.")
    }
    @Test func aScriptGetsAllWordsOfTheFileItNames() throws {
        func file(_ name: String, _ text: FileText) throws -> DocRead.Source { try #require(DocRead.Source(Attached(order: 0, name: name, text: text))) }
        let all = [try file("sales.csv", FileText(unit: FileText.part, parts: ["a,1", "b,2"], total: 2)), try file("lease.pdf", FileText(unit: FileText.page, parts: ["One", "", "Three"], total: 3)), try file("long.txt", FileText(unit: FileText.part, parts: ["One"], total: 9)), try file("scan.pdf", FileText(unit: FileText.page, parts: [""], total: 1))]
        #expect(try DocRead.whole(all, "Sales") == .init(text: "a,1\nb,2"))
        #expect(try DocRead.whole(all, "lease.pdf").missing == "text is without page 2 of this file, where no words were found")
        #expect(try DocRead.whole(all, "long.txt").missing.hasPrefix("text has only the start"))
        func fault(_ f: [DocRead.Source], _ n: String) -> String? { do { _ = try DocRead.whole(f, n); return nil } catch { return (error as? ToolFault)?.errorDescription } }
        #expect(fault(all, "scan.pdf") == "scan.pdf has no words that can be read." && fault(all, "other.txt") == "no file with that name. Attached: sales.csv, lease.pdf, long.txt, scan.pdf." && fault([], "x") == "No file is attached to this chat.")
    }
    @Test func aCardThatAScriptPrintedIsShown() {
        let chart = #"{"type":"chart","x":["A","B"],"y":[1,2]}"#
        var n = CardNet(on: true, question: "Plot it")
        let r = n.printed(CodeRun.name, "{}", chart, Cards.Trust())
        #expect(r.cards.count == 1 && r.line == CardNet.drawn)
        #expect(n.printed("web_search", "{}", chart, Cards.Trust()).cards.isEmpty)
        #expect(n.printed(CodeRun.name, #"{"code":"import matplotlib"}"#, "Error: no", Cards.Trust()).line == CardNet.toDraw)
        var json = CardNet(on: true, question: "Give me JSON")
        #expect(json.printed(CodeRun.name, "{}", chart, Cards.Trust()).cards.isEmpty)
    }
    /// The text is in every request, so it never changes by itself, and the first sentence is whole for a small model.
    @Test func itsWordsFitASmallModel() throws {
        let t = try #require(Tools.named(CodeRun.name)), short = t.spec(.minimal).encoded
        #expect(short.contains("\"description\":\"\(ToolShort.of(CodeRun.name)!)\"") && !short.contains("python"))
        // A small window starts with the first of the app's tools that leave room to add any other, and the rest are asked for by name.
        let small = ToolKit(Tools.all.filter { !MailTools.names.contains($0.name) }, Budget.of(window: 8_192)).tools.map(\.name)
        #expect(small.first == "web_search" && !small.contains(Research.name), "\(small)")
        let k = ToolKit(Tools.all, Budget.of(window: 8_192)), spec = k.next()
        #expect(k.find(CodeRun.name) == nil && spec.last?.encoded.contains(MoreTools.name) == true && k.takes(CodeRun.name))
    }
}
