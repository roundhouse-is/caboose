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

    @Test func openingDoesNotRepeatTheSender() {
        func mail(_ name: String, _ text: String) -> FolderMail {
            var m = FolderMail(); m.sender = "stays@example"; m.name = name; m.subject = "Stay"; m.text = text; return m
        }
        #expect(ManyWords.opening(mail("Hotel Brygga", "Hotel Brygga, Selvhaven. Check-in 2 May."), []) == "Selvhaven. Check-in 2 May.")
        #expect(ManyWords.opening(mail("Tindvik Fjordhotell", "Tindvik Fjordhotell, Tindvik. Check-in 2 May."), []) == "Check-in 2 May.")
        #expect(ManyWords.opening(mail("Hotel Brygga", "Your stay at Hotel Brygga is confirmed."), []) == "Your stay at Hotel Brygga is confirmed.")
    }

    @Test func personFacingPaperTitles() throws {
        let at = try #require(When.date("2026-12-12T10:00:00Z"))
        let scanFile = PaperFile(name: "scan.pdf", kind: PaperFile.pdf, size: 312_000)
        let scan = PaperGroup(rows: [FolderPapers.added(.camera, "Scan of 14 Dec 2026", scanFile, now: at)])
        #expect(ManyWords.title(scan) == "Scan of 14 Dec 2026")
        #expect(ManyWords.detail(scan, pages: 2) == "Scan, 2 pages")

        let doc = PaperGroup(rows: [FolderPapers.added(.document, "Repair notes", nil, now: at)])
        #expect(ManyWords.title(doc) == "Repair notes")
        #expect(ManyWords.detail(doc) == "")

        let sharedFile = PaperFile(name: "shared.pdf", kind: PaperFile.pdf, size: 180_000)
        let rawShared = PaperGroup(rows: [FolderPapers.added(.shared, "Pass_5190_2026__K.pdf", sharedFile, now: at)])
        #expect(ManyWords.title(rawShared) == "Paper you added on 12 Dec")

        var titledRow = rawShared.first
        titledRow.title = "Train ticket, Hamburg to Munich"
        #expect(ManyWords.title(PaperGroup(rows: [titledRow])) == "Train ticket, Hamburg to Munich")

        var mailRow = FolderMail()
        mailRow.subject = "Repair quote KL-4471902.pdf"
        mailRow.at = at
        mailRow.place = .inside
        mailRow.paper = .mail
        mailRow.file = sharedFile
        #expect(ManyWords.title(PaperGroup(rows: [mailRow])) == "Repair quote KL-4471902")
    }
}
