import Foundation
import Testing
@testable import Caboose

/// Which days a folder tells as to come, and which as over. A repair with a promise of November and a pickup in December, as `FolderDaysTest`
/// on Android.
struct FolderDaysTests {
    let zone = TimeZone(identifier: "Europe/Berlin")!
    let today = Day("2026-12-16")!
    func date(_ t: String) -> Date { When.date(t) ?? .distantPast }
    func mail(_ id: Int, _ at: String, _ text: String) -> FolderMail {
        var m = FolderMail()
        m.id = id; m.sender = "help@tern-repairs.example"; m.name = "Tern Repairs"; m.subject = "Your repair TR-5521"; m.at = date(at); m.text = text
        m.place = .inside; m.read = true; m.readAt = m.at
        return m
    }
    func step(_ id: Int, _ m: FolderMail, _ words: String, yours: Bool) -> FolderEntry { FolderEntry(id: id, kind: .step, words: words, yours: yours, quote: words, mail: m.id, at: m.at) }

    var first: FolderMail { mail(1, "2026-11-20T09:00:00+01:00", "We will call you by 26 November. The courier contacts you.") }
    var second: FolderMail { mail(2, "2026-12-15T09:00:00+01:00", "The courier collects the laptop on 17 December. Back up your files. Take out the passwords. Pack the charger.") }
    func promise(_ day: String) -> FolderEntry { FolderEntry(id: 1, kind: .deadline, words: "They call you", value: day, quote: "We will call you by 26 November.", mail: 1, at: first.at) }
    var courier: FolderEntry { step(2, first, "The courier contacts you", yours: false) }
    var pickup: FolderEntry { FolderEntry(id: 3, kind: .appointment, words: "The courier collects the laptop", value: "2026-12-17", quote: "The courier collects the laptop on 17 December.", mail: 2, at: second.at) }
    var asked: [FolderEntry] { [step(4, second, "Back up your files", yours: true), step(5, second, "Take out the passwords", yours: true), step(6, second, "Pack the charger", yours: true)] }
    var did: FolderEntry {
        let at = date("2026-12-16T10:00:00+01:00")
        return FolderEntry(id: 7, kind: .event, label: FolderEntry.done, words: FolderState.did("Back up your files"), quote: "Done", mail: 0, message: UUID(), at: at, fix: .mine, fixed: at)
    }

    var dids: [FolderEntry] {
        let at = date("2026-12-16T10:00:00+01:00")
        return asked.enumerated().map { i, a in FolderEntry(id: 7 + i, kind: .event, label: FolderEntry.done, words: FolderState.did(a.words), quote: "Done", mail: 0, message: UUID(), at: at, fix: .mine, fixed: at) }
    }
    func state(promised: String = "2026-11-26", done: Bool = true) -> FolderState {
        let mails = [first, second]
        return FolderState(mails, FolderState.settle([promise(promised), courier, pickup] + asked + (done ? dids : []), mails, zone: zone), zone: zone)
    }

    @Test func aPromiseThatWasOverWhenThePersonDidTheirPartIsNoDayToWaitFor() throws {
        let n = try #require(state().next)
        #expect(n.words == "You did your part. Wait for Tern Repairs" && !n.yours)
        #expect(n.by == nil, "26 November was over when they did their part on 16 December")
        #expect(!state().own().contains("26 November"), "the app's own words leave the old promise out")
    }

    @Test func eachStepThePersonDidLeavesTheOpenSteps() {
        #expect(state(done: false).openSteps.map(\.words) == asked.map(\.words))
        #expect(state().openSteps.isEmpty, "all three are done")
    }

    @Test func aPromiseStillAheadWhenThePersonActedStays() {
        #expect(state(promised: "2026-12-20").next?.by == Day("2026-12-20"))
        #expect(state(promised: "2026-12-20").own().hasSuffix("They call you: Sunday 20 December 2026."))
    }

    @Test func theFactsSayTodayAndMarkWhatIsOver() {
        let f = state().facts("Laptop repair", today: today)
        #expect(f.hasPrefix("Today: Wednesday 16 December 2026\n"), Comment(rawValue: f))
        #expect(f.contains("They call you: Thursday 26 November 2026 (over)"), Comment(rawValue: f))
        #expect(f.contains("The courier collects the laptop: Thursday 17 December 2026\n"), Comment(rawValue: f))
        #expect(!f.contains("did your part"), "no turn words of the page that the model could take as what was done")
        #expect(!f.contains("by Thursday 26 November"), Comment(rawValue: f))
    }

    @Test func aDayThatWentBySinceTheLastLookIsSeen() {
        let s = state()
        #expect(s.passed(from: today, to: Day("2026-12-18")!))
        #expect(!s.passed(from: Day("2026-12-18")!, to: Day("2026-12-19")!))
        #expect(!s.passed(from: today, to: today), "the same day")
    }

    @Test func aNewStepOfTheOtherSideIsNoNewVersionOfAnOldOne() throws {
        let s = state(done: false)
        #expect(try #require(s.timeline.first { $0.id == 2 }).current, "a step of the other side never takes the place of the person's")
        for a in asked { #expect(s.before(try #require(s.timeline.first { $0.id == a.id })) == nil, Comment(rawValue: "\(a.words) took the place of nothing, it is not the same task")) }
    }

    @Test func aStepToldAnewShowsWhatItWasBefore() throws {
        let again = step(8, second, "The courier calls you first", yours: false), mails = [first, second]
        let s = FolderState(mails, FolderState.settle([courier, again], mails, zone: zone), zone: zone)
        #expect(s.before(try #require(s.timeline.first { $0.id == 8 }))?.words == courier.words)
    }

    @Test func aRowSaysWhereItsDayComesFrom() {
        let now = date("2026-12-16T12:00:00+01:00")
        #expect(FolderWords.came(pickup, paper: false, now: now, zone: zone) == "Mail of 15 Dec")
        #expect(FolderWords.came(pickup, paper: true, now: now, zone: zone) == "Paper added 15 Dec")
        #expect(FolderWords.came(did, paper: false, now: now, zone: zone) == "Said on 16 Dec")
        var letter = pickup
        letter.mail = -3
        #expect(FolderWords.came(letter, paper: false, now: now, zone: zone) == "Letter of 15 Dec")
    }
}
