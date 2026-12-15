import Foundation
import Testing
@testable import Caboose

/// `read_out`, `clip_make` and the file that grows while it plays. See docs/design/read-to-me.md.
@MainActor @Suite struct ReadOutTests {
    private func pcm(_ samples: [Int16]) -> Data { samples.withUnsafeBytes { Data($0) } }
    private func samples(_ d: Data) -> [Int16] { d.withUnsafeBytes { raw in (0..<(d.count / 2)).map { Int16(littleEndian: raw.loadUnaligned(fromByteOffset: $0 * 2, as: Int16.self)) } } }
    private func place() -> URL { URL.temporaryDirectory.appending(path: "read-out-\(UUID().uuidString)").appending(path: "a.wav") }

    @Test func aSourceIsAnAddressAFileOrTheAnswer() {
        #expect(ReadSource.of("https://example.org/a?b=1") == .web("https://example.org/a?b=1"))
        #expect(ReadSource.of("  HTTP://192.168.1.4/page ") == .web("HTTP://192.168.1.4/page"))
        #expect(ReadSource.of("www.example.org/news") == .web("https://www.example.org/news"))
        #expect(ReadSource.of("answer") == .answer && ReadSource.of("Your last answer") == .answer && ReadSource.of("the newest answer") == .answer)
        #expect(ReadSource.of("Lease 2026.pdf") == .file("Lease 2026.pdf") && ReadSource.of("answer sheet.docx") == .file("answer sheet.docx"))
        #expect(ReadSource.of(" \n") == nil)
    }

    @Test func theModelIsToldThatItPlaysAndNotWhatItSays() {
        #expect(ReadOut.playing("Night trains", seconds: 9) == #"Playing to the user now: "Night trains", less than a minute so far. A player is in the chat. Do not write out or summarise its text; one short line is enough."#)
        #expect(ReadOut.minutes(29) == "less than a minute" && ReadOut.minutes(31) == "1 minute" && ReadOut.minutes(150) == "3 minutes")
        #expect(ReadOut.length(0) == "0:00" && ReadOut.length(130.9) == "2:10" && ReadOut.length(3723) == "1:02:03")
        #expect(ReadOut.line(130, making: true) == "Making audio · 2:10 so far" && ReadOut.line(130, making: false) == "2:10")
        #expect(ReadOut.title(ofAnswer: "## Before you **leave**\nTake the bag.") == "Before you leave." && ReadOut.title(" ", or: "example.org") == "example.org")
        #expect(ReadOut.title(String(repeating: "a", count: 100), or: "").count == 80)
    }

    @Test func aClipTakesTheWordsOfAndroid() {
        #expect(throws: (any Error).self) { try Clip.check("") }
        #expect((try? Clip.check(String(repeating: "a", count: Clip.most))) != nil)
        do { try Clip.check(String(repeating: "a", count: 2_001)); Issue.record("too long") } catch {
            #expect(error.told("") == "that is 2001 characters. One clip takes at most 2000. Shorten it or make several clips.")
        }
        #expect(Clip.made(whole: true) == "The clip is made and shown to the user." && Clip.made(whole: false).hasSuffix("but a part of the text could not be read and is missing."))
        #expect(Clip.description.hasSuffix("To read out a page, a file or an earlier answer, use read_out."))
    }

    @Test func eachIsOfferedOnlyWhenSomebodyCanSpeak() {
        func names(speak: Bool, phone: Bool) -> [String] {
            var c = Caps(speak: speak); c.phone = phone
            return Tools.offered(c, { $0.usual }, temporary: false).map(\.name)
        }
        #expect(!names(speak: false, phone: false).contains(ReadOut.name) && !names(speak: false, phone: false).contains(Clip.name))
        #expect(names(speak: false, phone: true).contains(ReadOut.name) && !names(speak: false, phone: true).contains(Clip.name), "the phone makes no clips")
        #expect(names(speak: true, phone: false).suffix(2) == [Clip.name, ReadOut.name])
        #expect(Tools.all.suffix(2).map(\.name) == [Clip.name, ReadOut.name], "the tools before them keep their place")
        let without = names(speak: false, phone: false), with = names(speak: true, phone: true)
        #expect(with.filter { $0 != Clip.name && $0 != ReadOut.name } == without)
        #expect(Tools.named(ReadOut.name)?.label == "Read out a page or file" && Tools.named(ReadOut.name)?.description == ReadOut.description)
    }

    @Test func soundTakesTheRateOfTheFirstPart() {
        let same = pcm([1, 2, 3])
        #expect(Pcm.resample(same, from: 24_000, to: 24_000) == same)
        #expect(samples(Pcm.resample(pcm([0, 100]), from: 8_000, to: 16_000)) == [0, 50, 100, 100])
        #expect(samples(Pcm.resample(pcm([0, 10, 20, 30]), from: 16_000, to: 8_000)) == [0, 20])
        #expect(Pcm.resample(pcm(Array(repeating: 7, count: 22_050)), from: 22_050, to: 24_000).count == 48_000)
    }

    @Test func theFileIsWholeAfterEachPart() throws {
        let url = place(), w = try GrowingWave(url)
        defer { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
        try w.add((pcm([1, 2, 3, 4]), 24_000))
        #expect(try Data(contentsOf: url) == Wave.wav(pcm([1, 2, 3, 4]), rate: 24_000), "a file cut off here is whole")
        try w.add((pcm([0, 100]), 12_000))
        #expect(try Data(contentsOf: url) == Wave.wav(pcm([1, 2, 3, 4, 0, 50, 100, 100]), rate: 24_000))
        #expect(w.rate == 24_000 && w.bytes == 16 && GrowingWave.seconds(url) == 8 / 24_000)
        #expect(GrowingWave.seconds(url.deletingLastPathComponent().appending(path: "none.wav")) == nil)
    }

    @Test func theOldestFilesGoFirst() {
        let now = Date(timeIntervalSince1970: 100 * 86_400)
        func f(_ n: String, _ mb: Int, _ days: Double) -> AudioFiles.Kept { .init(name: n, size: mb * 1_048_576, changed: now - days * 86_400) }
        #expect(AudioFiles.evict([f("a", 10, 15), f("b", 10, 1)], now: now) == ["a"])
        #expect(AudioFiles.evict([f("new", 150, 1), f("old", 100, 3), f("mid", 40, 2)], now: now) == ["old"])
        #expect(AudioFiles.evict([f("a", 1, 1)], now: now).isEmpty)
    }

    @Test func aCardKeepsItsSource() throws {
        var n = AudioNote(title: "Night trains", source: "https://example.org", answer: nil)
        n.file = "read_1.wav"; n.seconds = 12.5
        #expect(AudioNote(n.text) == n && !n.clip && n.shown == "Night trains")
        let c = AudioNote(title: "Good morning", words: "Good morning, Anna.")
        #expect(c.clip && c.shown == "Good morning, Anna." && AudioNote("no") == nil)
        let e = Entry(order: 0, role: .system, kind: .audio, text: n.text)
        #expect(e.audio == n && e.beside && e.turn == nil && e.words == "Night trains")
    }
}
