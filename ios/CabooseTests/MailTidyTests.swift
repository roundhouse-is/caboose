import Foundation
import Testing
@testable import Caboose

/// The same shared cases and fold rules as MailTidyTest on Android.
@MainActor struct MailTidyTests {
    private func part(_ p: JSON) -> MailTidy.Part {
        if let para = p["para"]?.text { return .para(para) }
        let row = p["row"]!.items!
        return .row(row[0].text!, row[1].text!)
    }

    @Test func theSharedCasesHold() throws {
        final class BundleTag {}
        let url = try #require(Bundle(for: BundleTag.self).url(forResource: "mail-view", withExtension: "json"))
        let text = try String(contentsOf: url, encoding: .utf8)
        let root = try #require(JSON.parse(text))
        for c in try #require(root["tidy"]?.items) {
            let want = MailTidy.Tidy(
                body: try #require(c["body"]?.items).map(part),
                smallPrint: try #require(c["smallPrint"]?.items).map { try #require($0.text) }
            )
            #expect(MailTidy.of(try #require(c["text"]?.text)) == want, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func rowsComeFromLabelLines() {
        let t = MailTidy.of("Booking number: 4400112233\nPick-up: Sunday, 27 December 2026, 10:00")
        #expect(t.body == [.row("Booking number", "4400112233"), .row("Pick-up", "Sunday, 27 December 2026, 10:00")])
        #expect(t.smallPrint.isEmpty)
    }

    @Test func aLineWithNoColonIsNotARow() {
        #expect(MailTidy.of("Hello Alex Example,").body == [.para("Hello Alex Example,")])
    }

    @Test func aLabelLongerThanThirtySignsIsNotARow() {
        #expect(MailTidy.of("This label is definitely longer than thirty signs: value").body == [.para("This label is definitely longer than thirty signs: value")])
    }

    @Test func aCopyrightSignFoldsTheTail() {
        let t = MailTidy.of("Your car is booked.\n\n\u{00A9} 2026 Rentacar Example GmbH")
        #expect(t.body == [.para("Your car is booked.")])
        #expect(t.smallPrint == ["\u{00A9} 2026 Rentacar Example GmbH"])
    }

    @Test func neverFoldsADeadline() {
        let t = MailTidy.of("Unsubscribe\n\nFree cancellation until 6 January 2027, 18:00.\n\n(c) 2026 Rentacar Example GmbH")
        #expect(t.body == [.para("Free cancellation until 6 January 2027, 18:00.")])
        #expect(t.smallPrint == ["Unsubscribe", "(c) 2026 Rentacar Example GmbH"])
    }

    @Test func aBlockWithACopyrightAndADeadlineStaysInView() {
        let t = MailTidy.of("Hello.\n\n(c) 2026 Rentacar Example GmbH. Free cancellation until 6 January 2027, 18:00.")
        #expect(t.body == [.para("Hello."), .para("(c) 2026 Rentacar Example GmbH. Free cancellation until 6 January 2027, 18:00.")])
        #expect(t.smallPrint.isEmpty)
    }
}
