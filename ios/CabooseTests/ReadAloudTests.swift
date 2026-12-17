import Foundation
import Observation
import Testing
@testable import Caboose

/// The cases and texts of ReadAloudTest on Android.
@MainActor @Suite struct ReadAloudTests {
    private func words(_ s: String) -> [String] { s.split(whereSeparator: \.isWhitespace).map(String.init) }
    /// Letters, digits, pictures and marks on letters: all that may not change.
    private func core(_ s: String) -> String {
        var out = String.UnicodeScalarView()
        out.append(contentsOf: s.unicodeScalars.filter { $0.properties.isAlphabetic || $0.value >= 0x10000 || [.decimalNumber, .nonspacingMark, .spacingMark].contains($0.properties.generalCategory) })
        return String(out)
    }
    private func no(_ code: Int = 400, _ message: String = "no") -> ServerError { .refused(code, message) }

    /// A stand-in for a speech model: it refuses a long run with no mark in it, and a long text.
    private final class Engine {
        let run: Int, size: Int
        var took: [String] = [], refused = 0
        init(run: Int = 220, size: Int = 5_000) { self.run = run; self.size = size }
        func say(_ t: String) async throws -> String {
            await Task.yield()
            if t.count > size || t.split(whereSeparator: { ",.;:!?".contains($0) }).contains(where: { $0.trimmingCharacters(in: .whitespaces).count > run }) {
                refused += 1; throw ServerError.refused(400, "Pocket sentence exceeds chunk capacity")
            }
            took.append(t)
            return t
        }
    }
    private func read(_ text: String, _ e: Engine) async throws -> [String] { try await read(text, e.say) }
    private func read(_ text: String, _ ask: @escaping @MainActor (String) async throws -> String) async throws -> [String] {
        var heard: [String] = []
        try await Speech.read(text, by: SpeechMaker(voice: "alba", ask: ask)) { heard.append($0) }
        return heard
    }

    private let answer = """
        ## 1. Before you leave the house
        - **Passport and tickets** go in the small pocket at the front of the bag where you can reach them without taking everything else out
        - **Charger and cable** belong next to them because the train has a socket under every seat and the station has none at all
        - **Water**
        ## 2. At the station
        1. **Find the platform** on the big board above the stairs and remember that it can change until ten minutes before the train leaves
        2. **Walk to the sector** that is printed on the ticket so that you do not have to push through six full carriages with your luggage
        """
    private let plain = String(repeating: "the quiet train rolls along the river while people read their papers and drink tea. ", count: 60)

    @Test func anAnswerWithHeadingsAndBulletsIsReadWithoutARefusal() async throws {
        let e = Engine(), heard = try await read(answer, e)
        #expect(e.refused == 0 && heard.first?.hasPrefix("1. Before you leave the house.") == true)
        #expect(core(Speakable.of(answer)) == core(heard.joined(separator: " ")))
    }
    @Test func theMarksForTheEyeAreLeftOut() {
        for (text, said) in [
            ("# Plan\n* **Pack** light\n1. Go *now*!\n2. Rest:", "Plan.\nPack light.\n1. Go now!\n2. Rest:"),
            ("Read [the guide](https://a.example/x?y=1) at https://www.example.org/a/b?c=d today", "Read the guide at example.org today."),
            ("| Day | Train |\n|---|---|\n| Monday | 7:40 |\n| Tuesday | |", "Day, Train.\nMonday, 7:40.\nTuesday."),
            ("Run it\n```sh\nrm -r build\n```\n---\nDone \u{1F389}", "Run it.\nA code example is shown on the page.\nDone."),
            ("Set `snake_case` in a _file_ of yours", "Set in a file of yours.\nA code example is shown on the page."),
            ("A wrapped line\ngoes on", "A wrapped line goes on."),
            ("> He said \"go.\"", "He said \"go.\""),
            ("It is true [1].\n\n## Sources\n1. [A page](https://a.example/b), a.example", "It is true."),
            ("Try these\n\n## Sites\n1. [A page](https://a.example/b)", "Try these.\nSites.\n1. A page."),
            ("```\ncode\n```", "A code example is shown on the page."), ("***", ""),
        ] { #expect(Speakable.of(text) == said) }
    }
    @Test func nothingIsLostAndNoStretchIsTooLong() {
        var seed: UInt64 = 7
        func random(_ n: Int) -> Int { seed = seed &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407; return Int((seed >> 33) % UInt64(n)) }
        let pool = ["train", "Geschwindigkeitsbegrenzung", "48213", "cafe\u{301}", "\u{D15}\u{D47}\u{D30}\u{D33}\u{D24}\u{D4D}\u{D24}\u{D3F}\u{D32}\u{D46}", "\u{4ECA}\u{5929}\u{5929}\u{6C14}\u{5F88}\u{597D}", "\u{3002}", "\u{627}\u{644}\u{642}\u{637}\u{627}\u{631}",
                    "\u{1F686}", "(so", "far)", "-", "\u{2014}", "end.", "well,", "7:40", "https://a.example/b", String(repeating: "x", count: 300), String(repeating: "9", count: 90), String(repeating: "e\u{301}", count: 80), "\n"]
        for _ in 0..<300 {
            let text = (0..<(1 + random(159))).map { _ in pool[random(pool.count)] }.joined(separator: " "), parts = Speech.parts(text)
            #expect(core(text) == core(parts.joined()))
            for p in parts {
                let b = Speech.breaths(p)
                #expect(Speech.cost(p) <= Speech.part && !p.allSatisfy(\.isWhitespace) && core(p) == core(b))
                let stretches = b.replacingOccurrences(of: #"([,.;:!?])["')\]]*\s"#, with: "$1\u{1}", options: .regularExpression).split(separator: "\u{1}")
                #expect(stretches.allSatisfy { Speech.cost($0.trimmingCharacters(in: .whitespacesAndNewlines)) <= Speech.stretch + 1 }, "\(stretches)")
            }
        }
    }
    @Test func aLongStretchBreaksAtAClauseBeforeAWordAndNeverInsideALetter() {
        let left = "the quiet train rolls along the river while people read their papers and drink tea"
        let right = "nobody looks up when the conductor walks through the long carriage and checks them"
        #expect(Speech.breaths("\(left) \u{2014} \(right).") == "\(left), \(right)." && Speech.breaths("\(left) - \(right).") == "\(left), \(right).")
        #expect(Speech.breaths(left) == left)
        let marks = Speech.breaths(String(repeating: "e\u{301}", count: 200))
        #expect(marks.contains(", ") && marks.range(of: "e,", options: .literal) == nil)
    }
    @Test func aLongAnswerIsReadToItsEnd() {
        let text = (1...900).map { $0 % 12 == 0 ? "word\($0)." : "word\($0)" }.joined(separator: " "), p = Speech.parts(text)
        #expect(p.count > 3 && p.allSatisfy { $0.count <= Speech.part } && words(text) == p.flatMap(words) && p.dropLast().allSatisfy { $0.hasSuffix(".") })
    }
    @Test func theFirstPartIsShortAndTheNextOnesGrow() {
        let p = Speech.parts(String(repeating: "The train is late today. ", count: 300)).map(\.count)
        #expect(p[0] <= Speech.first && p[1] > p[0] && p[1] <= p[0] * 3 && p[4] > 900)
    }
    @Test func oddTextsAreCutToo() {
        let t = String(repeating: "\u{1F682}", count: 1_000)
        #expect(Speech.parts(t).joined() == t)
        #expect(Speech.parts(" Hi. ") == ["Hi."] && Speech.parts("  ").isEmpty)
    }

    @Test func aStricterServerIsLearnedOnce() async throws {
        let e = Engine(run: 45)
        #expect(core(try await read(plain, e).joined(separator: " ")) == core(plain) && (1...2).contains(e.refused))
        let small = Engine(size: 300)
        #expect(core(try await read(plain, small).joined(separator: " ")) == core(plain) && (1...8).contains(small.refused))
    }
    @Test func aPartNobodyCanSayIsSkippedAndTheRestIsRead() async throws {
        var asked = 0
        let count = Speech.parts(Speakable.of(plain)).count
        let heard = try await read(plain) { asked += 1; if (2...9).contains(asked) { throw no() }; return $0 }
        #expect(asked <= count + 9 && heard.count == count - 1 && words(heard.last!).last == words(plain).last)
    }
    @Test func aFirstLineInAScriptTheModelDoesNotKnowDoesNotEndTheReading() async throws {
        let title = String(repeating: "\u{D15}\u{D47}\u{D30}\u{D33}\u{D02} ", count: 20)
        let heard = try await read("# \(title)\n\n\(plain)") { if $0.unicodeScalars.contains(where: { (0xD00...0xD7F).contains($0.value) }) { throw no() }; return $0 }
        #expect(words(heard.last!).last == words(plain).last)
    }
    @Test func aLetterWithVeryManyMarksDoesNotHang() async {
        let small = Engine(size: 100)
        _ = try? await read("\(plain) a\(String(repeating: "\u{301}", count: 200)) end.", small)
        #expect(small.took.count > 10)
    }
    @Test func whatSplittingCannotHelpIsNotTriedAgain() async {
        for e in [no(401), no(400, "voice alba is not registered"), no(500, "x"), .unreachable] {
            var asked = 0
            await #expect(throws: e) { _ = try await read(plain) { _ in asked += 1; throw e } }
            #expect(asked == 1)
        }
    }
    @Test func aServerThatTakesNothingIsGivenUpAndSaidPlainly() async {
        let e = Engine(run: 0)
        do { _ = try await read(plain, e); Issue.record("It was read") } catch { #expect(Speech.why(error, voice: "alba") == "The server could not read this aloud.") }
        #expect(e.refused <= 24)
        #expect(Speech.why(no(400, "voice alba is not registered"), voice: "alba") == "The server does not have the voice alba. Pick another one in Settings.")
        #expect(Speech.why(no(402, "ledger row 7"), voice: "alba") == "You are out of credit on this server.")
        #expect(Speech.why(ServerError.unreachable, voice: "alba") == "Cannot reach the server.")
        do { _ = try await read("***", e); Issue.record("It was read") } catch { #expect(Speech.why(error, voice: "alba") == "There is nothing to read aloud here.") }
    }
    @Test func anAnswerInPiecesLeavesItsCodeOut() {
        var s = Speakable.Stream()
        let said = ["## Steps\n", "Run **this**:\n", "```sh\n", "rm x\n", "```\n", "| Mon | 7:40 |\n", "|---|---|\n", "Done."].map { s.of($0).said }
        #expect(said == ["Steps.", "Run this:", "", "A code example is shown on the page.", "", "Mon, 7:40.", "", "Done."])
    }
    @Test func aNumberIsNotSplitWhileItComesIn() {
        func speak(_ pieces: String...) -> [String] {
            var out: [String] = [], b = ""
            func take(_ done: Bool) { while case let n = breath(b, done: done), n > 0 { out.append(b.prefix(n).trimmingCharacters(in: .whitespacesAndNewlines)); b.removeFirst(n) } }
            for p in pieces { b += p; take(false) }
            take(true)
            return out
        }
        #expect(speak("It has around 1", ".", "6 million people", ".", " That is", " a lot.") == ["It has around 1.6 million people.", "That is a lot."])
        #expect(speak("**Yes", ".", "**", " Go") == ["**Yes.**", "Go"])
        #expect(speak("1", ". ", "Pack the bag.", "\n2. ", "Go.") == ["1. Pack the bag.", "2. Go."])
        #expect(speak("\u{4ECA}\u{5929}\u{3002}\u{597D}") == ["\u{4ECA}\u{5929}\u{3002}", "\u{597D}"] && speak(" ").isEmpty)
    }

    @Observable fileprivate final class Log { var lines: [String] = []; var making = false; var played = false; var cancelled = false }
    @Test func partsPlayInOrderAndTheNextIsMadeMeanwhile() async throws {
        let log = Log(), after = ["a": "b", "b": "c"]
        try await Speech.run(["a", "b", "c"], make: { log.lines.append("make \($0)"); return $0 }) { p in
            log.lines.append("play \(p)")
            // A part plays until the next one is made, which never comes when it is made only after this one.
            if let n = after[p] { try await until { log.lines.contains("make \(n)") } }
            log.lines.append("end \(p)")
        }
        #expect(log.lines.filter { $0.hasPrefix("play") } == ["play a", "play b", "play c"])
        #expect(log.lines.firstIndex(of: "make b")! < log.lines.firstIndex(of: "end a")! && log.lines.firstIndex(of: "make c")! < log.lines.firstIndex(of: "end b")!)
    }
    @Test func aStopWhileTheSpeechIsBeingMadePlaysNothing() async throws {
        let log = Log()
        let w = Task {
            try await Speech.run(["a", "b"], make: { log.making = true; do { try await hang() } catch { log.cancelled = true; throw error }; return $0 }) { _ in log.played = true }
        }
        try await until { log.making }
        w.cancel()
        _ = await w.result
        try await until { log.cancelled }
        #expect(!log.played)
    }
}
