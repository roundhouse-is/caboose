import Foundation
import Testing
@testable import Caboose

/// Words after a pause while Live one at a time works on the first ones. Before, the microphone was shut then and they were lost.
@MainActor struct LiveMoreTests {
    /// Stands in for the turn of the chat: it runs until it is ended or stopped.
    @MainActor final class Rig {
        var acted = false, means = Meant.more, ran: [String] = [], again: [Bool] = []
        var over = false { didSet { more.wake() } }
        lazy var more = LiveMore(meant: { [unowned self] _, _ in means }, acted: { [unowned self] in acted })

        /// Runs `first`. The first turn ends when `over` is set, each later one at once.
        func talk(_ first: String = "Add lunch on Thursday.", _ meanwhile: () async -> Void) async {
            let job = Task {
                await more.run({ first }, stop: { self.over = true }) { words, again in
                    ran.append(words); self.again.append(again)
                    if ran.count == 1 { await more.wait { self.over } }
                }
            }
            while ran.isEmpty { await Task.yield() }
            more.began(); await meanwhile()
            await job.value
        }
    }

    @Test func newWordsJoinThoseThatAreWorkedOnAndTheTurnStartsAgainOnce() async {
        let r = Rig()
        await r.talk { await r.more.heard("No, Friday.") }
        #expect(r.ran == ["Add lunch on Thursday.", "Add lunch on Thursday. No, Friday."])
        #expect(r.again == [false, true])
        #expect(r.more.takeNext() == nil); #expect(!r.more.talking)
    }
    @Test func anAnswerWaitsForOneMoreSentenceAndNotForATelevisionThatNeverEnds() async {
        let r = Rig(); r.means = .nothing; r.more.patience = .milliseconds(50); r.more.judging = .seconds(30)
        await r.more.run({ "Add lunch on Thursday." }, stop: {}) { words, _ in
            r.ran.append(words); r.more.began()
            // The recording ends there, and its words are judged before the answer sounds.
            let ear = Task { await r.more.wait { r.more.closed }; #expect(!r.more.sounded); await r.more.heard("The ferry leaves at ten.") }
            await r.more.sounds(); #expect(r.more.closed); await ear.value
        }
        #expect(r.ran.count == 1); #expect(r.more.takeNext() == nil)
    }
    @Test func anAnswerDoesNotWaitForEverForWordsThatAreNeverWrittenDown() async {
        let r = Rig(); r.more.patience = .milliseconds(20); r.more.judging = .milliseconds(20)
        await r.more.run({ "Add lunch on Thursday." }, stop: {}) { _, _ in
            r.more.began(); await r.more.sounds(); #expect(r.more.sounded)
            await r.more.heard("And a run on Friday.")
        }
        #expect(r.more.takeNext() == "And a run on Friday.")
    }
    @Test func wordsBeginTheTurnAnewOnlySoOften() async {
        let r = Rig()
        let job = Task { await r.more.run({ "One." }, stop: { r.over = true }) { words, _ in r.over = false; r.ran.append(words); if !r.more.closed { await r.more.wait { r.over } } } }
        for n in 0..<LiveMore.most {
            while r.ran.count <= n { await Task.yield() }
            #expect(!r.more.closed); r.more.began(); await r.more.heard("More.")
        }
        await job.value
        #expect(r.ran.count == LiveMore.most + 1); #expect(r.more.closed)
    }
    @Test func wordsThatComeBeforeTheFirstOnesAreWrittenDownJoinThemToo() async {
        let r = Rig()
        var written = false { didSet { r.more.wake() } }
        let job = Task {
            await r.more.run({ await r.more.wait { written }; return "Add lunch on Thursday." }, stop: { r.over = true }) { words, _ in
                r.ran.append(words)
                if r.ran.count == 1 { await r.more.wait { r.over } }
            }
        }
        await Task.yield(); r.more.began()
        let heard = Task { await r.more.heard("No, Friday.") }
        for _ in 0..<20 { await Task.yield() }
        written = true
        await heard.value; await job.value
        #expect(r.ran.last == "Add lunch on Thursday. No, Friday.")
    }
    @Test func wordsAfterANoiseAreAnOrderOfTheirOwnWhateverTheyMean() async {
        let r = Rig(); r.means = .nothing; r.acted = true
        var written = false { didSet { r.more.wake() } }
        let job = Task { await r.more.run({ await r.more.wait { written }; return "" }, stop: {}) { words, _ in r.ran.append(words) } }
        await Task.yield(); r.more.began()
        let heard = Task { await r.more.heard("Add a run on Friday.") }
        for _ in 0..<20 { await Task.yield() }
        written = true
        await heard.value; await job.value
        #expect(r.ran.isEmpty); #expect(r.more.takeNext() == "Add a run on Friday.")
    }
    @Test func wordsAfterTheChangeWasMadeAreTheNextOrder() async {
        let r = Rig()
        await r.talk { r.acted = true; await r.more.heard("And make it ten."); #expect(!r.more.joins); r.over = true }
        #expect(r.ran.count == 1); #expect(r.more.takeNext() == "And make it ten.")
    }
    @Test func wordsBegunBeforeTheAnswerSoundedAreTheNextOrder() async {
        let r = Rig()
        await r.talk { r.more.sounded = true; await r.more.heard("And a run on Friday."); r.over = true }
        #expect(r.ran.count == 1); #expect(r.more.takeNext() == "And a run on Friday.")
    }
    @Test func wordsThatAreStillSaidWhenTheTurnEndsAreWaitedFor() async {
        let r = Rig()
        await r.talk { r.over = true; for _ in 0..<20 { await Task.yield() }; await r.more.heard("And a run on Friday.") }
        #expect(r.more.takeNext() == "And a run on Friday.")
    }
    @Test func aRemarkAndANoiseChangeNothing() async {
        let r = Rig()
        await r.talk { await r.more.heard(""); r.more.began(); r.means = .nothing; await r.more.heard("Mm, nice."); r.over = true }
        #expect(r.ran.count == 1); #expect(r.more.takeNext() == nil)
    }
    @Test func theVoiceWaitsUntilAllThatWasSaidIsJudged() async {
        let r = Rig()
        await r.talk { r.more.began(); await r.more.heard(""); #expect(r.more.talking); await r.more.heard(""); #expect(!r.more.talking); r.over = true }
    }
    @Test func anOrderThatIsCalledOffEndsAndAfterTheChangeThatIsAnswered() async {
        let r = Rig(); r.means = .off
        await r.talk { await r.more.heard("Never mind.") }
        #expect(r.ran.count == 1); #expect(r.more.takeNext() == nil)
        let s = Rig(); s.means = .off; s.acted = true
        await s.talk { await s.more.heard("Never mind."); s.over = true }
        #expect(s.more.takeNext() == "Never mind.")
    }
    @Test func aChangeThatRunsCountsAsMadeAndReadingDoesNot() {
        func step(_ tool: String, _ state: Step.State) -> [Step] { [Step(id: "1", tool: tool, arguments: "{}", state: state, result: "Added 1 event to Test.")] }
        #expect(LiveMore.acts(step("calendar_add", .running))); #expect(LiveMore.acts(step("calendar_add", .done)))
        #expect(!LiveMore.acts(step("calendar_add", .waiting))); #expect(!LiveMore.acts(step("calendar_add", .failed)))
        #expect(!LiveMore.acts(step("web_search", .running))); #expect(!LiveMore.acts(step("web_search", .done)))
    }
}
