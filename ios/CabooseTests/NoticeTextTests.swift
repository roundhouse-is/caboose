import Testing
@testable import Caboose

/// The cases of `NoticeTextTest` on Android, without the styles that a notice of iOS cannot show.
@Suite struct NoticeTextTests {
    private let brief = """
        **Rain at noon** - take the green umbrella.

        - Bus 42 leaves at *8:10*
        - See [the timetable](https://example.org/bus) and `stop 7`
        """

    @Test func marksGo() {
        #expect(NoticeText.plain(brief) == "Rain at noon - take the green umbrella.\n• Bus 42 leaves at 8:10\n• See the timetable and stop 7")
    }
    @Test func aHeadingIsALine() { #expect(NoticeText.plain("## Tuesday\nTwo things are due.") == "Tuesday\nTwo things are due.") }
    @Test func numberedItemsKeepTheirNumbers() { #expect(NoticeText.plain("1. Water the basil\n2. Call the plumber") == "1. Water the basil\n2. Call the plumber") }
    @Test func codeIsPlainText() { #expect(NoticeText.plain("```sh\nmake tea\n```\nThen rest.") == "make tea\nThen rest.") }
    @Test func aRuleLeavesNoEmptyLine() { #expect(NoticeText.plain("One\n\n---\n\nTwo") == "One\nTwo") }
    @Test func aCutNeverSplitsAWord() {
        #expect(NoticeText.cut("alpha beta gamma delta epsilon", 14) == "alpha beta…")
        #expect(NoticeText.cut("one, two, three four", 12) == "one, two…")
        #expect(NoticeText.cut("short", 100) == "short")
        let long = NoticeText.plain(String(repeating: "More notes follow here. ", count: 80))
        #expect(long.count <= NoticeText.most && long.hasSuffix("…") && ["More", "notes", "follow", "here."].contains(long.dropLast().split(separator: " ").last.map(String.init) ?? ""))
    }
    @Test func oneLongWordIsCutWhereTheRoomEnds() {
        let s = NoticeText.cut("see " + String(repeating: "x", count: 50), 20)
        #expect(s.count == 20 && s.hasSuffix("…"))
    }
}
