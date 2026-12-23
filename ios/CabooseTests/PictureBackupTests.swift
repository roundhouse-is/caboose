import Foundation
import Testing
@testable import Caboose

/// The picture look's kind, sentence and time travel in a backup and an older backup without them still loads.
@MainActor struct PictureBackupTests {
    private func resource(_ name: String) throws -> Data {
        let here = URL(filePath: #filePath).deletingLastPathComponent()
        let url = here.appending(path: "../../android/app/src/test/resources/\(name)").standardizedFileURL
        return try Data(contentsOf: url)
    }

    private func copy(_ doc: JSON, _ key: String) throws -> FolderCopy {
        let encoded = try #require(doc[key] as JSON?)
        return try JSONDecoder().decode(FolderCopy.self, from: Data(encoded.encoded.utf8))
    }

    @Test func pictureLookComesBackAndAnOlderBackupLoads() throws {
        let doc = try #require(JSON.parse(String(decoding: try resource("picture-backup.json"), as: UTF8.self)))
        let current = try copy(doc, "current")
        let m = try #require(current.mails.first { $0.photoKind == "thing" })
        #expect(m.photoKind == "thing" && m.shows == "A chair with a broken leg." && m.lookedAt == 99 && m.photoBy == "old")
        let folder = try #require(current.all([:]).first)
        let restored = try #require(folder.mails.first { $0.photoKind == PhotoLook.thing })
        #expect(restored.photoKind == PhotoLook.thing && restored.shows == "A chair with a broken leg." && restored.lookedAt != nil && restored.photoBy == "old")
        let round = try JSONDecoder().decode(FolderCopy.self, from: try JSONEncoder().encode(current))
        let around = try #require(round.mails.first { $0.photoKind == "thing" })
        #expect(around.photoKind == "thing" && around.shows == "A chair with a broken leg." && around.lookedAt == 99 && around.photoBy == "old")
        let older = try copy(doc, "older")
        let o = try #require(older.mails.first)
        #expect(o.photoKind == nil && o.shows == nil && o.lookedAt == nil && o.photoBy == nil)
    }

    @Test func theWriterKeepsPictureLookFields() throws {
        let f = Folder(name: "Repair", at: .now)
        f.state = .kept; f.said = Folder.none
        var m = FolderMail()
        m.id = 1; m.paper = .mail; m.place = .inside; m.subject = "IMG.jpg"; m.text = ""; m.photoKind = PhotoLook.label; m.shows = "A sticker."; m.lookedAt = .now; m.photoBy = PhotoLook.byOld
        f.mails = [m]
        let c = FolderCopy.of([f], [:]).copy
        let row = try #require(c.mails.first)
        #expect(row.photoKind == PhotoLook.label && row.shows == "A sticker." && row.lookedAt != nil && row.photoBy == "old")
        let encoded = String(decoding: try JSONEncoder().encode(c), as: UTF8.self)
        #expect(encoded.contains("\"photoKind\":\"label\"") && encoded.contains("\"shows\":\"A sticker.\"") && encoded.contains("\"lookedAt\"") && encoded.contains("\"photoBy\":\"old\""))
    }
}
