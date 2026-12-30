import CoreGraphics
import Foundation
import Testing
@testable import Caboose

/// Who gets the height in Live, by the vectors that Android reads too.
@Suite struct LiveRoomTests {
    @Test func theRoomIsGivenAsOnTheOtherPhone() throws {
        let all = try vectors("live-room"), cases = try #require(all["cases"]?.items)
        #expect(cases.count > 9)
        func f(_ c: JSON, _ k: String) throws -> CGFloat { CGFloat(try #require(c[k]?.double)) }
        for c in cases {
            let got = try LiveRoom.place(room: f(c, "room"), picture: f(c, "picture"), tag: f(c, "tag"), line: f(c, "line"), lines: Int(f(c, "lines")), asks: f(c, "asks"), rest: f(c, "rest"))
            #expect(try got == LiveRoom.Place(picture: #require(c["shown"]?.flag), top: f(c, "top"), words: f(c, "words"), rest: f(c, "more")), "\(c["name"]?.text ?? "")")
        }
        for s in try #require(all["sizes"]?.items) {
            #expect(try LiveRoom.dial(f(s, "window"), big: #require(s["big"]?.flag)) == f(s, "dial"))
            #expect(try LiveRoom.lines(f(s, "window")) == Int(f(s, "lines")))
        }
        for m in try #require(all["most"]?.items) { #expect(try abs(LiveRoom.most(room: f(m, "room"), tag: f(m, "tag"), line: f(m, "line"), big: #require(m["big"]?.flag)) - f(m, "most")) < 0.01) }
    }

    /// The words that a person reads do not get another size or place because more of them come.
    @Test func anAnswerThatGrowsIsTheSameAnswer() {
        var a = LiveAnswer("The first train")
        a.next("The first train leaves at eight.")
        #expect(a.turn == 0 && a.grew && a.first == "The first train")
        a.next("You change once.")
        #expect(a.turn == 1 && !a.grew)
        var b = LiveAnswer(""); b.next("Hello")
        #expect(!b.grew, "nothing was there yet")
    }

    @Test func cardTapGuardBlocksEarlyAllowOnly() {
        let start = ContinuousClock.now
        #expect(!LiveCardTapGuard.allows(.once, shownAt: nil, now: start))
        #expect(!LiveCardTapGuard.allows(.always, shownAt: nil, now: start))
        #expect(LiveCardTapGuard.allows(.no, shownAt: nil, now: start))
        #expect(LiveCardTapGuard.allows(.stopped, shownAt: nil, now: start))
        #expect(!LiveCardTapGuard.allows(.once, shownAt: start, now: start + .milliseconds(299)))
        #expect(!LiveCardTapGuard.allows(.always, shownAt: start, now: start + .milliseconds(299)))
        #expect(LiveCardTapGuard.allows(.no, shownAt: start, now: start))
        #expect(LiveCardTapGuard.allows(.once, shownAt: start, now: start + .milliseconds(300)))
        #expect(LiveCardTapGuard.allows(.always, shownAt: start, now: start + .milliseconds(300)))
    }
}
