import Foundation
import Testing
@testable import Caboose

/// The cases of folder-numbers.json, which the Android app runs too: how a two-column paper is read, how a sentence is found in it, and
/// which numbers a folder keeps.
struct FolderNumbersTests {
    private func s(_ o: JSON?, _ k: String) -> String { o?[k]?.text ?? "" }

    @Test func aPageIsReadInTheOrderOfItsColumns() throws {
        for c in try #require(vectors("folder-numbers")["columns"]?.items) {
            let runs = (c["runs"]?.items ?? []).map { r in
                let b = (r["box"]?.items ?? []).map { CGFloat($0.double ?? 0) }
                return PdfTextRun(text: s(r, "text"), boxes: [PdfRowBox(left: b[0], top: b[1], right: b[2], bottom: b[3])])
            }
            #expect(PdfRows.text(runs) == s(c, "text"), Comment(rawValue: s(c, "about")))
        }
    }

    @Test func aSentenceIsFoundWhateverTheReadingDidToItsLines() throws {
        for c in try #require(vectors("folder-numbers")["quotes"]?.items) {
            #expect((FolderCheck.find(s(c, "text"), s(c, "quote")) != nil) == c["found"]?.flag, Comment(rawValue: s(c, "about")))
            #expect(FolderCheck.scattered(s(c, "text"), s(c, "quote")) == c["scattered"]?.flag, Comment(rawValue: s(c, "about")))
        }
    }

    @Test func aFolderKeepsOnlyTheNumbersOfThePersonsOwnMatter() async throws {
        let r = try #require(vectors("folder-numbers")["reading"])
        let pieces = (r["mails"]?.items ?? []).enumerated().map { i, o in
            var m = FolderMail(); m.id = i + 1; m.sender = "bookings@larkspur.example"; m.subject = s(o, "subject"); m.text = s(o, "text")
            m.at = Date(timeIntervalSince1970: 1_800_000_000); m.place = .inside
            if o["paper"]?.flag == true { m.paper = .mail; m.part = 1 }
            return FolderRead.Piece(mail: m, text: m.text)
        }
        let answer = try #require(r["answer"]).encoded
        let parsed = try #require(FolderRead.parsed(answer, pieces, zone: TimeZone(identifier: "UTC")!)).filter { $0.kind == .number }
        #expect(parsed.map(\.value) == (r["parsed"]?.items ?? []).map { $0.text ?? "" })
        let generic = r["generic"], personal = r["personal"]
        let kept = await FolderRead.own(parsed, pieces, generic: { m in generic?[m.subject]?.flag }, personal: { e in personal?[e.value]?.flag ?? true })
        #expect(kept.map { "\($0.value) \($0.label)" } == (r["kept"]?.items ?? []).map { "\(s($0, "value")) \(s($0, "label"))" })
        // The question names the matter and the number, and the sentence that the number stands in.
        #expect(FolderRead.personal(s(r, "matter"), parsed[0]).fields?.map(\.key) == ["matter", "label", "number", "words", "sentence"])
    }
}
