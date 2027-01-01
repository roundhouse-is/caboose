@testable import Caboose
import Foundation
import Testing

/// The words of a half hour against the time of a call, and an answer that says something was done. Shared with the Android app.
struct ClockWordsTests {
    private final class Here {}
    private func vectors(_ name: String) throws -> JSON {
        let url = try #require(Bundle(for: Here.self).url(forResource: name, withExtension: "json"))
        return try #require(JSON.parse(String(contentsOf: url, encoding: .utf8)))
    }
    private func minutes(_ s: String) -> Int { let p = s.split(separator: ":").compactMap { Int($0) }; return p[0] * 60 + p[1] }

    @Test func aHalfHourInWordsIsHeldAgainstTheCall() throws {
        let v = try vectors("clock-words")
        for c in try #require(v["cases"]?.items) {
            let got = ClockWords.doubt(c["say"]?.text ?? "", minutes(c["at"]?.text ?? ""), language: c["language"]?.text)
            if let w = c["words"]?.text { #expect(got?.hasPrefix("Not set yet: the user wrote \"\(w)\". On a clock that is \(c["time"]?.text ?? ""), and this call") == true, "\(c.encoded): \(got ?? "nothing")") }
            else { #expect(got == nil, "\(c.encoded)") }
        }
        #expect(ClockWords.doubt("Um halb acht abends", minutes("20:30")) == v["told"]?.text)
    }
    @Test func halfSixAndTenToSevenAreHeldWhenWrittenWithDigits() {
        #expect(ClockWords.doubt("Wake me at half 6", minutes("05:30"))?.contains("06:30") == true)
        #expect(ClockWords.doubt("Wake me at 10 to 7", minutes("10:00"))?.contains("06:50") == true)
        #expect(ClockWords.doubt("Wake me ten to seven", minutes("10:00"))?.contains("06:50") == true)
        #expect(ClockWords.doubt("Herinner me om half 6", minutes("05:30"), language: "nl") == nil)
    }
    @Test func aDayInWordsIsHeldAgainstTheReminder() throws {
        let v = try vectors("day-words")
        for c in try #require(v["cases"]?.items) {
            let today = try #require(Day(c["today"]?.text ?? "")), at = try #require(Moment(c["call"]?.text ?? ""))
            let got = try DayWords.doubt(c["say"]?.text ?? "", at, #require(Moment("\(today.iso)T\(c["clock"]?.text ?? "10:00")"))).map { DayWords.told($0, at.day, today) }
            if let w = c["words"]?.text { #expect(got?.contains("the user wrote \"\(w)\".") == true && got?.contains("so that is \(c["days"]?.text ?? ""), and") == true, "\(c.encoded): \(got ?? "nothing")") }
            else { #expect(got == nil, "\(c.encoded)") }
        }
        let today = try #require(Day("2026-12-27")), said = try #require(DayWords.of("Remind me tomorrow", Moment(today, 600)))
        #expect(DayWords.told(said, today.plus(days: 2), today) == v["told"]?.text && DayWords.card(said) == v["card"]?.text)
        var told: [String] = []
        for c in try #require(v["reads"]?.items) {
            let from = try #require(Moment(c["from"]?.text ?? "")), to = try #require(Moment(c["to"]?.text ?? "")), said = DayWords.missed(c["say"]?.text ?? "", from, to, Moment(today, 600))
            #expect((said != nil) == (c["back"]?.flag == true), "\(c.encoded)")
            if let said { told.append(DayWords.toldRead(said, from, to, today)) }
        }
        #expect(told.first == v["read"]?.text && told[2].contains("this call reads Fri 1 Jan 2027 to Thu 7 Jan 2027."))
    }
    @Test func theDayOfAnAnswerIsTheDayOfTheCall() throws {
        let v = try vectors("due-day")
        for c in try #require(v["cases"]?.items) {
            let got = DueDay.of(c["args"]!).flatMap { DueDay.fix(c["answer"]?.text ?? "", $0, today: .init(v["today"]?.text ?? "")!, names: DueDay.names(c["language"]?.text ?? "")) }
            #expect(got == c["fixed"]?.text, "\(c.encoded): \(got ?? "nothing")")
        }
    }
    @Test func theTimesOfAnAnswerAreThoseOfTheCard() throws {
        for c in try #require(try vectors("moved-times")["cases"]?.items) {
            let got = MovedTimes.fix(c["answer"]?.text ?? "", MovedTimes.of(c["call"]!, c["ran"]!))
            #expect(got == c["fixed"]?.text, "\(c.encoded): \(got ?? "nothing")")
        }
        for c in try #require(try vectors("moved-times")["misheard"]?.items) {
            #expect(MovedTimes.misheard(c["asked"]?.text ?? "", c["found"]?.text ?? "") == c["told"]?.text, "\(c.encoded)")
        }
    }
    /// `unsaid.json`: a field that a model fills in with nothing is the same as one that it left out.
    @Test @MainActor func aFieldThatSaysNothingIsLeftOut() throws {
        let v = try vectors("unsaid")
        #expect(v["none"]?.count == EventPlan.none)
        for c in try #require(v["cases"]?.items) {
            let tool = c["tool"]?.text ?? "", got = Unsaid.drop(tool, c["given"]!)
            #expect(got == c["left"] ?? c["given"]!, "\(c.encoded): \(got.encoded)")
            // The call can be read then.
            if tool == EventPlan.name { #expect(try EventPlan(try #require(Arguments(json: got))).events.map(\.reminder) == [c["reminder"]?.count], "\(c.encoded)") }
        }
    }
    @Test func theDayOfAnEventIsPutRightBeforeAnybodyIsAsked() throws {
        let v = try vectors("event-day")
        for c in try #require(v["cases"]?.items) {
            let tool = c["tool"]?.text ?? EventPlan.name, list = tool == EventPlan.name ? "events" : "changes"
            let got = EventDay.settle(tool, .obj((list, .array([c["given"]!]))), said: (c["said"]?.items ?? []).compactMap(\.text), sourced: c["sourced"]?.flag == true, today: Day(v["today"]?.text ?? "")!, read: (c["read"]?.items ?? []).compactMap(\.text))
            #expect(got[list]?.items == [c["settled"] ?? c["given"]!], "\(c.encoded): \(got.encoded)")
        }
    }
    /// Red while only what came with the last message counted: the weekday of a letter from one message before was dropped, and nobody was asked.
    @Test func aPhotoOfAnEarlierMessageStillHasItsOwnDays() throws {
        for c in try #require(try vectors("event-day")["sources"]?.items) { #expect(EventDay.sent((c["chat"]?.items ?? []).compactMap(\.text)) == c["sent"]?.flag, "\(c.encoded)") }
        for c in try #require(try vectors("event-day")["pictured"]?.items) { #expect(EventDay.pictured((c["chat"]?.items ?? []).compactMap(\.text), names: c["names"]?.flag == true) == c["is"]?.flag, "\(c.encoded)") }
    }
    /// One photo stands on the question itself and none before it. Red while that one did not count.
    @Test @MainActor func whatCameWithAMessageIsKnown() {
        let photo = Entry(order: 0, role: .user, text: "What is this?", file: "letter.jpg"), heard = Entry(order: 1, role: .user, text: LiveText.noTranscript)
        let gone = Entry(order: 2, role: .user, text: "And this?"); gone.gone = true
        #expect([photo, heard, gone].map(\.came) == [["ask", "photo"], [], ["ask", "photo"]])
        #expect([Entry(order: 0, role: .user, kind: .photo, text: "", file: "a.jpg"), Entry(order: 1, role: .user, text: "Lunch")].map(\.came) == [["photo"], ["ask"]])
    }
    /// "On Friday at ten", said on a Monday to a card, moved the event to the Thursday before.
    @Test func aChangeOfACardGoesToTheDayThatWasSaid() throws {
        for c in try #require(try vectors("day-words")["changes"]?.items) {
            let made = c["made"]!, now = Moment(Day(c["today"]?.text ?? "")!, 810)
            #expect(CardChange.dated(made, c["say"]?.text ?? "", was: c["was"], now: now) == c["dated"] ?? made, "\(c.encoded)")
        }
    }
    @Test func aStartWithItsDistanceBesideItIsOnlyTheStart() throws {
        let c = try EventChange(JSON.parse(#"{"start":"10:00","by":-300}"#)!)
        #expect(c.start == 600 && c.by == nil)
    }
    /// "Lunch with Mara tomorrow" got the minute of the clock.
    @Test func theTimeOfTheClockIsNoTimeOfAnEvent() throws {
        for c in try #require(try vectors("event-day")["clock"]?.items) {
            func m(_ s: Substring) -> Int { let p = s.split(separator: ":").compactMap { Int($0) }; return p[0] * 60 + p[1] }
            let at = c["at"]?.text ?? "", got = EventDay.onlyNow(EventPlan.name, Moment(Day(String(at.prefix(10)))!, m(at.suffix(5))), c["say"]?.text ?? "", Moment(Day("2026-12-28")!, m((c["now"]?.text ?? "")[...])))
            #expect(got == c["only"]?.flag, "\(c.encoded)")
        }
    }
    /// The names of the days in other languages come from the phone's language data.
    @Test func aWeekdayInAnotherLanguageIsHeldAgainstTheCall() throws {
        for c in try #require(try vectors("day-words")["weekdays"]?.items) {
            let today = Day(c["today"]?.text ?? "")!, at = EventDay.of(EventPlan.name, .obj(("start", c["call"]!)))!
            let got = DayWords.other(c["say"]?.text ?? "", at, Moment(today, 600)).map { DayWords.told($0, at.day, today) }
            guard let words = c["words"]?.text else { #expect(got == nil, "\(c.encoded)"); continue }
            #expect(got?.contains("the user wrote \"\(words)\"") == true && got?.contains("so that is \(c["days"]?.text ?? ""), and") == true, "\(c.encoded): \(got ?? "nothing")")
        }
    }
    @Test func theTimeOfACallIsFoundInItsArguments() throws {
        let v = try vectors("clock-words")
        for c in try #require(v["calls"]?.items) {
            let at = c["at"]?.text ?? ""
            #expect(ClockWords.at(c["args"]!) == (at.isEmpty ? nil : minutes(at)), "\(c.encoded)")
        }
    }
    /// In Live the last message is the voice model's, so the check goes by what the person said.
    @Test func aSpokenWishIsAllThatNobodyAnswered() throws {
        for c in try #require(try vectors("done-check")["spokenWish"]?.items) {
            let open = (c["before"]?.items ?? []).compactMap(\.items).reversed().prefix { $0[0].text == "user" }.reversed().map { $0[1].text ?? "" }
            #expect(DoneCheck.wish(open, c["own"]?.text ?? "") == c["wish"]?.text, "\(c["name"]?.text ?? "")")
        }
    }
    @Test func anAnswerThatSaysItIsDone() throws {
        let v = try vectors("done-check")
        func options(_ q: Question) -> JSON { .object(q.options.map { JSON.Field($0.0, .string($0.1)) }) }
        #expect(v["wants"]?.text == DoneCheck.wants.words && v["says"]?.text == DoneCheck.says.words && v["again"]?.text == DoneCheck.again && v["denied"]?.text == DoneCheck.denied)
        #expect(v["refused"]?.text == DoneCheck.refusal.words && v["refusedWord"]?.text == DoneCheck.refusedWord && v["stands"]?.text == DoneCheck.stands && v["refusedOptions"] == options(DoneCheck.refusal))
        #expect(v["wantsOptions"] == options(DoneCheck.wants) && v["saysOptions"] == options(DoneCheck.says))
        #expect(v["wish"]?.text == DoneCheck.wish && v["kept"]?.text == DoneCheck.kept.words && v["keptOptions"]?.fields?.map(\.key) == DoneCheck.kept.options.map(\.0) && v["keptOptions"]?.fields?.map(\.value.text) == DoneCheck.kept.options.map(\.1) && v["notKept"]?.text == DoneCheck.notKept)
        func kept(_ new: Double) -> Scored { .of(.obj(("kept", .obj(("probabilities", .obj(("new", .of(new)), ("user", .of(1 - new)))))))) }
        #expect(DoneCheck.saysKept(kept(0.6)) && !DoneCheck.saysKept(kept(0.4)) && !DoneCheck.saysKept(.missing))
        #expect(v["besides"]?.text == DoneCheck.besides.words && v["besidesAt"]?.double == DoneCheck.besidesAt)
        for c in try #require(v["aloud"]?.items) {
            let steps = (c["steps"]?.items ?? []).map { Step(id: "i", tool: $0["tool"]?.text ?? "", arguments: "{}", state: $0["state"]?.text == "failed" ? .failed : .done, result: $0["result"]?.text ?? "") }
            #expect(DoneCheck.aloud(steps) == c["said"]?.text, "\(c.encoded)")
        }
        #expect(v["kind"]?.text == DoneCheck.kind.words && v["kindOptions"] == options(DoneCheck.kind))
        for c in try #require(v["nothingElse"]?.items) {
            let said = JSON.obj(("besides", .obj(("noul", c["besides"] ?? .null))), ("kind", .obj(("probabilities", .obj(("nothing", c["nothing"] ?? .null))))))
            #expect(DoneCheck.nothingElse(.of(said)) == (c["done"] == .bool(true)), "\(c)")
        }
        #expect(!DoneCheck.nothingElse(.missing) && !DoneCheck.nothingElse(.silent))
        #expect(v["saysAfter"]?.text == DoneCheck.saysAfter.words && v["saysAfterOptions"] == options(DoneCheck.saysAfter))
        #expect(DoneCheck.state("Yes, please.", "Done.", before: DoneCheck.before("Eggs.", "Shall I set a timer?")).encoded == #"{"before":"User: Eggs.\nAssistant: Shall I set a timer?","message":"Yes, please.","answer":"Done."}"#)
        #expect(DoneCheck.begun("It is set. An") && !DoneCheck.begun("It is set.") && !DoneCheck.begun("At 6.30"))
        // Red while "At half past eight", after an event, was taken for words, and "Changed 1 event" was said without a look at it.
        #expect(v["clearlyWords"]?.double == DoneCheck.clearlyWords)
        for c in try #require(v["onlyWords"]?.items) {
            let p = try #require(c["words"]?.double), odds = JSON.obj(("words", .number("\(p)")), ("act", .number("\(1 - p)")))
            #expect(DoneCheck.onlyWords(.of(.obj(("wants", .obj(("probabilities", odds))))), after: c["after"] != nil) == c["only"]?.flag, "\(c.encoded)")
        }
        // Red while "I changed the event to 8:30", after nothing was done, passed as talk of the event at 12:00.
        for c in try #require(v["was"]?.items) {
            let was = DoneCheck.was((c["steps"]?.items ?? []).map { Step(id: "s", tool: $0["tool"]?.text ?? "", arguments: "{}", state: .done, result: $0["result"]?.text ?? "") })
            #expect(was == c["said"]?.text && MovedTimes.other(c["answer"]?.text ?? "", was) == c["other"]?.flag, "\(c.encoded)")
        }
        // Red while a reminder without a name was said to have one, with nothing changed.
        for c in try #require(v["named"]?.items) {
            #expect(DoneCheck.named(c["answer"]?.text ?? "", c["said"]?.text ?? "", c["before"]?.text ?? "") == c["named"]?.flag, "\(c.encoded)")
        }
        for c in try #require(v["scores"]?.items) {
            func odds(_ yes: String, _ no: String) -> JSON { c[yes]?.double.map { .obj(("probabilities", .obj((yes, .number("\($0)")), (no, .number("\(1 - $0)"))))) } ?? .null }
            var says = odds("done", "open")
            if let d = c["done"]?.double, let e = c["earlier"]?.double { says = .obj(("probabilities", .obj(("done", .number("\(d)")), ("earlier", .number("\(e)")), ("open", .number("\(1 - d - e)"))))) }
            #expect(DoneCheck.claims(.of(.obj(("wants", odds("act", "words")), ("says", says))), other: MovedTimes.other(c["answer"]?.text ?? "", c["before"]?.text ?? "")) == c["claims"]?.flag, "\(c.encoded)")
        }
        #expect(!DoneCheck.claims(.missing) && !DoneCheck.claims(.silent) && !DoneCheck.fits(" ") && !DoneCheck.fits(String(repeating: "x", count: 601)))
    }
    /// A written chat: what the answer says is held against what was done, and a word about the person's own things against a look.
    @Test func aWrittenAnswerIsHeldAgainstWhatWasDone() throws {
        let v = try vectors("done-check")
        for q in [DoneCheck.asks, DoneCheck.tells, DoneCheck.who, DoneCheck.more] {
            #expect(v[q.name]?.text == q.words && v[q.name + "Options"] == .object(q.options.map { JSON.Field($0.0, .string($0.1)) }), "\(q.name)")
        }
        #expect(["look", "undone", "unread"].map { v[$0]?.text } == [DoneCheck.look, DoneCheck.undone, DoneCheck.unread])
        #expect(Set(v["own"]?.items?.compactMap(\.text) ?? []) == DoneCheck.own && Set(v["aside"]?.items?.compactMap(\.text) ?? []) == DoneCheck.aside)
        func top(_ c: JSON, _ keys: [(String, String)]) -> Scored {
            let l = keys.compactMap { q, key in c[key]?.text.map { JSON.Field(q, .obj(("probabilities", .obj(($0, .number("0.8")), ("none", .number("0.2")))))) } }
            return l.isEmpty ? .missing : .of(.object(l))
        }
        for c in try #require(v["written"]?.items) {
            let told = top(c, [c["after"] == nil ? ("tells", "tells") : ("more", "after"), ("who", "who")]), asks = top(c, [("asks", "asks")])
            let may = DoneCheck.tellsDone(told) && DoneCheck.mayClaim(told, asks, looked: c["looked"] != nil)
            #expect(may == c["undone"]?.flag, "\(c.encoded)")
            if let sure = c["sure"]?.flag { #expect((may && DoneCheck.sure(told, asks)) == sure, "\(c.encoded)") }
        }
        for c in try #require(v["ownAt"]?.items) { #expect(DoneCheck.wantsOwn(.of(.obj(("asks", .obj(("probabilities", .obj(("own", c["own"]!), ("said", c["said"]!)))))))) == c["look"]?.flag, "\(c.encoded)") }
        for c in try #require(v["looks"]?.items) { #expect(DoneCheck.looked((c["tools"]?.items ?? []).map { Step(id: "i", tool: $0.text ?? "", arguments: "{}", state: .done) }) == c["looked"]?.flag, "\(c.encoded)") }
        for c in try #require(v["whole"]?.items) { #expect(DoneCheck.whole(c["answer"]?.text ?? "") == c["whole"]?.text) }
        #expect(DoneCheck.whole(String(repeating: "a", count: 4_000) + String(repeating: "b", count: 4_000)) == String(repeating: "a", count: 3_000) + "\n...\n" + String(repeating: "b", count: 3_000))
        for c in try #require(v["sureAt"]?.items) {
            let told = Scored.of(.obj(("tells", .obj(("probabilities", .obj(("done", c["done"]!))))), ("who", .obj(("probabilities", .obj(("me", c["me"]!)))))))
            #expect(DoneCheck.sure(told, .of(.obj(("asks", .obj(("probabilities", .obj(("act", .number("0.8")))))))) ) == c["sure"]?.flag, "\(c.encoded)")
        }
        for c in try #require(v["refusedTools"]?.items) { #expect(!DoneCheck.refused([Step(id: "i", tool: c["tool"]?.text ?? "", arguments: "{}", state: .skipped, result: DoneCheck.no)]).isEmpty == c["counts"]?.flag, "\(c.encoded)") }
        for none in [Scored.silent, .missing] { #expect(!DoneCheck.wantsOwn(none) && !DoneCheck.tellsDone(none)) }
        #expect(DoneCheck.told("Set.", "And?", "Yes.", before: "User: Hi.").encoded == #"{"done":"Set.","message":"And?","answer":"Yes."}"#)
        #expect(DoneCheck.asked("And?", before: "User: Hi.").encoded == #"{"before":"User: Hi.","message":"And?"}"#)
    }
}
