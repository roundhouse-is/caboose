import Foundation
import Testing
@testable import Caboose

/// The note under a booking whose details changed its time, from the shared cases in `mail-view.json`.
struct BookingDiffTests {
    @Test func saysWhatTheTextSaysAndWhatTheTripUses() throws {
        let cases = try #require(try vectors("mail-view")["bookingDiff"]?["cases"]?.items)
        #expect(cases.count >= 4)
        for c in cases {
            let got = BookingDiff.line(value: c["value"]?.text ?? "", quote: c["quote"]?.text ?? "")
            #expect(got == c["line"]?.text, Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func saysNothingWhenTheyAgree() {
        #expect(BookingDiff.line(value: "2026-12-27T10:00", quote: "at 10:00") == nil)
    }
}
