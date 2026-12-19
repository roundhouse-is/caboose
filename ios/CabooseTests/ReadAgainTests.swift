import Foundation
import Testing
@testable import Caboose

/// A kept file or picture is read again. The same cases as `LibraryReadTest` on Android, with invented data.
@MainActor struct ReadAgainTests {
    private func pages(_ parts: [String], eyed: Set<Int> = []) -> FileText { var t = FileText(unit: FileText.page, parts: parts, total: parts.count); t.eyed = eyed; return t }

    @Test func aGoodNewReadReplacesOnlyThePagesThatWereReadFromAPicture() {
        let old = pages(["", "Eigene Worte"]), new = pages(["Summe 5,90", "Andere Worte"], eyed: [0])
        let got = old.refilled(by: new, reader: .server)
        #expect(got?.parts == ["Summe 5,90", "Eigene Worte"]); #expect(got?.by == .server)
    }
    @Test func aPoorOrEmptyNewReadChangesNothing() {
        #expect(pages(["Alte Worte"]).refilled(by: pages([""], eyed: [0]), reader: .phone) == nil)
        #expect(pages(["Alte Worte"]).refilled(by: pages(["Neu"]), reader: .phone) == nil)
    }
    @Test func whoReadItIsKeptWithTheWords() throws {
        var t = pages(["a", "b"]); t.by = .server
        #expect(FileText(t.data)?.by == .server)
        #expect(FileText(pages(["a"]).data)?.by == nil)
    }
    @Test func onlyAFileWithPicturePagesKeepsItsPdf() {
        let pdf = Data([1, 2, 3])
        var scan = FileDrafts.Draft(name: "Scan.pdf", text: pages(["", ""])); scan.pdf = pdf
        var words = FileDrafts.Draft(name: "Brief.pdf", text: pages(["Hallo Welt"])); words.pdf = pdf
        #expect(ChatModel.original(scan) == pdf); #expect(ChatModel.original(words) == nil)
    }
    @Test func theWordsOfAPictureGoWithIt() throws {
        let store = try Store.temporary(), file = try store.keep(Data([1]), as: "jpg")
        try Data([2]).write(to: store.media.appending(path: Store.words(of: file)))
        store.removeMedia([file])
        #expect(!FileManager.default.fileExists(atPath: store.media.appending(path: file).path))
        #expect(!FileManager.default.fileExists(atPath: store.media.appending(path: Store.words(of: file)).path))
    }
}
