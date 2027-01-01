import CoreGraphics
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

            let medicine = photos.contains { MedicineExpiry.isMedicine($0, user) }
            let got = photos.flatMap { MedicineExpiry.expired($0, userText: user, today: today, medicine: medicine) }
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

    @Test func expiredDefaultsToSinglePhotoMedicineCheck() {
        let today = Day("2026-12-27")!
        #expect(MedicineExpiry.expired("08/2026", userText: "Can I take this?", today: today).isEmpty)
    }

    @Test func joinLinesGroupsCloseRowsWithoutCycle() {
        let items: [(y: CGFloat, x: CGFloat, text: String)] = [
            (y: 10, x: 100, text: "2026"),
            (y: 13, x: 50, text: "08/"),
            (y: 16, x: 10, text: "EXP"),
            (y: 40, x: 20, text: "Ibuprofen"),
        ]
        #expect(MedicineExpiry.joinLines(items) == "EXP 08/ 2026\nIbuprofen")
    }
}
