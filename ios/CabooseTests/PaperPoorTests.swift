import Foundation
import Testing
@testable import Caboose

/// A bill or a letter is read with the same reader and the same poor-read rule as a paper of a folder. The same cases as `PaperPoorTest` on Android.
@MainActor struct PaperPoorTests {
    /// A server that counts what it is asked.
    private final class Eye: @unchecked Sendable {
        let said: String?, lock = NSLock()
        private var n = 0
        var asked: Int { lock.withLock { n } }
        init(_ said: String?) { self.said = said }
        func read(_: Data) async -> String? { lock.withLock { n += 1 }; return said }
    }
    private let fine = ReadQuality(mean: 0.95, sure: 1), poor = ReadQuality(mean: 0.1, sure: 0)

    @Test func theServerReadsFirstAndOnceForAPage() async {
        let s = Eye("Summe 5,90 EUR\nDanke")
        let got = await BillEye.settled(jpeg: { Data([1]) }, eye: s.read) { Issue.record("the phone must not read"); return ([], poor) }
        #expect(got == BillEye.Rows(lines: ["Summe 5,90 EUR", "Danke"], by: .server, poor: false))
        #expect(s.asked == 1)
    }
    @Test func aPoorPhoneReadGivesNoWordsAndSaysSo() async {
        let got = await BillEye.settled(jpeg: { Data([1]) }, eye: nil) { (["junk"], poor) }
        #expect(got == BillEye.Rows(lines: [], by: .poor, poor: true))
    }
    @Test func aFailedServerReadFallsBackToThePhone() async {
        let s = Eye(nil)
        let got = await BillEye.settled(jpeg: { Data([1]) }, eye: s.read) { (["Summe 5,90 EUR"], fine) }
        #expect(got == BillEye.Rows(lines: ["Summe 5,90 EUR"], by: .phone, poor: false)); #expect(s.asked == 1)
        let bad = await BillEye.settled(jpeg: { Data([1]) }, eye: Eye("  ").read) { (["junk"], poor) }
        #expect(bad.poor)
    }
    @Test func nothingIsSentWithoutAReader() async {
        let got = await BillEye.settled(jpeg: { Issue.record("no picture without a reader"); return nil }, eye: nil) { (["Zahlbar bis 28.12.2026"], fine) }
        #expect(got.by == .phone)
    }
    @Test func aPoorPageMakesThePaperPoorButKeepsItsCodes() {
        let a = Paper(pages: [["Summe"]], codes: ["c1"]), b = Paper(pages: [[]], codes: ["c2"], poor: true)
        #expect((a + b).poor && (a + b).codes == ["c1", "c2"] && !(a + a).poor)
    }

}
