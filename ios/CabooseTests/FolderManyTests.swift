import Foundation
import Testing
@testable import Caboose

/// Previews of a mail in a list, from the shared cases in `mail-view.json`.
struct FolderManyTests {
    @Test func cutsAtAWord() throws {
        let cases = try #require(try vectors("mail-view")["previews"]?["cases"]?.items)
        #expect(cases.count >= 5)
        for c in cases {
            #expect(ManyWords.preview(c["text"]?.text ?? "") == (c["preview"]?.text ?? ""), Comment(rawValue: c["name"]?.text ?? ""))
        }
    }

    @Test func skipsLongWords() {
        #expect(ManyWords.preview("See https://rentacar.example/booking/manage?id=4400112233 for it") == "See for it")
    }
}
