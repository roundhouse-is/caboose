import Foundation
import Testing
@testable import Caboose

/// A new picture takes the place of a poor paper. The same cases as `PaperSwapTest` on Android, with invented data.
@MainActor struct PaperSwapTests {
    private func mail(place: FolderMail.Place = .inside, reader: PaperReader? = .poor, paper: FolderPaper? = .camera) -> FolderMail {
        var m = FolderMail(); m.id = 3; m.place = place; m.reader = reader; m.paper = paper; return m
    }

    @Test func aNewPictureTakesTheOutPoorPaperAndNothingElse() {
        #expect(FolderPapers.leaving(mail())?.place == .out)
        #expect(FolderPapers.leaving(mail())?.byPerson == true)
        #expect(FolderPapers.leaving(mail(reader: .server)) == nil)
        #expect(FolderPapers.leaving(mail(place: .waits)) == nil)
        #expect(FolderPapers.leaving(mail(paper: nil)) == nil)
    }

}
