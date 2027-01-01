import Foundation
import Testing
@testable import Caboose

/// Medicine/pack expiry parsing and note formatting, shared with the Android app in `medicine-expiry.json`.
struct MedicineExpiryTests {
    private func vector() throws -> JSON {
        let here = URL(filePath: #filePath).deletingLastPathComponent()
        let url = here.appending(path: "../../android/app/src/test/resources/medicine-expiry.json").standardizedFileURL
        return try #require(JSON.parse(String(contentsOf: url, encoding: .utf8)))
    }

    @Test func theSharedExpiryCasesAgree() throws {
        let doc = try vector()
        let cases = doc["cases"]?.items ?? []
        #expect(cases.count >= 25)
        for c in cases {
            let id = c["id"]?.text ?? ""
            let today = try #require(Day(c["today"]?.text ?? ""), "\(id)")
            let user = c["user"]?.text ?? ""
            let photos = (c["photos"]?.items ?? []).compactMap(\.text)

            let got = photos.flatMap { MedicineExpiry.expired($0, userText: user, today: today) }
            let want = c["expired"]?.items ?? []
            #expect(got.count == want.count, "\(id) count")
            guard got.count == want.count else { continue }
            for (idx, w) in want.enumerated() {
                let g = got[idx]
                #expect(g.printed == w["printed"]?.text, "\(id)[\(idx)] printed")
                #expect(g.lastValid.iso == w["lastValid"]?.text, "\(id)[\(idx)] lastValid")
                #expect(g.ambiguous == (w["ambiguous"]?.flag ?? false), "\(id)[\(idx)] ambiguous")
                #expect(g.labelled == (w["labelled"]?.flag ?? false), "\(id)[\(idx)] labelled")
            }
            if let expectedNote = c["note"]?.text {
                #expect(MedicineExpiry.note(photos, userText: user, today: today) == expectedNote, "\(id) note")
            }
        }
    }

    @Test func emptyAndInvalidPhotoDataReturnNoNote() async {
        let today = Day("2026-12-27")!
        #expect(await MedicineExpiry.tail(for: [], userText: "Can I take this tablet?", today: today).isEmpty)
        #expect(await MedicineExpiry.tail(for: [Data([1, 2, 3])], userText: "Can I take this tablet?", today: today).isEmpty)
    }
}
