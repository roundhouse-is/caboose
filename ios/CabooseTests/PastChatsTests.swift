import Foundation
import Testing
@testable import Caboose

@MainActor struct PastChatsTests {
    private let all: JSON, zone: TimeZone, calendar: Calendar, now: Date
    init() throws {
        all = try vectors("past-chats")
        zone = try #require(TimeZone(identifier: all["zone"]?.text ?? ""))
        var c = Calendar(identifier: .gregorian); c.timeZone = zone; c.firstWeekday = 2
        calendar = c; now = try #require(When.date(all["now"]?.text ?? "", zone: zone))
    }
    private func days(_ c: JSON) throws -> PastChats.Span { try PastChats.span(c["from"]?.text ?? "", c["to"]?.text ?? "", now: now, calendar: calendar) }

    /// The cases of `past-chats.json`, which the Android app runs too.
    @Test func theSameChatsAreFoundAsOnAndroid() throws {
        let cases = try #require(all["cases"]?.items)
        #expect(cases.count == 13)
        for c in cases {
            let span = try days(c)
            let chats = (all["chats"]?.items ?? []).map { c in
                PastChat(id: c["id"]?.text ?? "", title: c["title"]?.text ?? "", lines: (c["lines"]?.items ?? []).map {
                    .init(user: $0["role"]?.text == "user", text: $0["text"]?.text ?? "", at: (When.date($0["day"]?.text ?? "", zone: zone) ?? now) + 36_000, again: $0["again"]?.flag == true)
                }.filter { $0.at >= span.from ?? .distantPast && $0.at < span.to ?? .distantFuture })
            }.filter { !$0.id.hasPrefix("me") }
            let found = PastChats.search(chats, c["words"]?.text ?? "", all: span == .init(), now: now, room: c["room"]?.count ?? 0, zone: zone)
            #expect(found == c["finds"]?.text)
        }
    }
    @Test func aTimeMeansTheSameDaysAsOnAndroid() throws {
        let cases = try #require(all["times"]?.items)
        #expect(cases.count == 14)
        func day(_ d: Date?) -> String { d.map { let c = calendar.dateComponents([.year, .month, .day], from: $0); return String(format: "%04d-%02d-%02d", c.year!, c.month!, c.day!) } ?? "open" }
        for c in cases {
            let s = try? days(c)
            #expect(c["first"]?.text == (s.map { day($0.from) } ?? "refused") && c["end"]?.text == (s.map { day($0.to) } ?? "refused"), "\(c.encoded)")
        }
    }

    private func step(_ result: String) -> Step { Step(id: "1", tool: PastChats.name, arguments: "{}", state: .done, result: result) }
    @Test func theStepAndTheAnswerLeadToTheChat() {
        let two = step("Found in: [Flat hunting](chat:aaaaaaaa), [Old flat](chat:cccccccc)\nName"), one = step("Found in: [Bread](chat:bbbbbbbb)\nName")
        #expect(PastChats.title(two) == "Looked in past chats" && PastChats.ways(two).count == 2 && PastChats.title(step("Nothing found")) == nil)
        #expect(PastChats.unlinked("In the chat \"flat hunting\" you chose.", [two]).map(\.id) == ["aaaaaaaa"] && PastChats.unlinked("Linden Street.", [two]).map(\.id) == ["aaaaaaaa", "cccccccc"], "in the order of the search")
        #expect(PastChats.unlinked("Two hours.", [one]).count == 1 && PastChats.unlinked("See [Bread](chat:bbbbbbbb).", [one]).isEmpty)
        #expect(PastChats.unlinked("x", [two, one, step("Nothing found")]).map(\.title) == ["Bread"], "the last search that found something")
        let time = step("Chats of that time: [Boats](chat:gggggggg), [boats!](chat:hhhhhhhh), [Bread](chat:bbbbbbbb)\nName")
        #expect(PastChats.ways(time).map(\.title) == ["Boats", "Bread"] && PastChats.unlinked("You spoke a lot.", [time]).isEmpty && PastChats.unlinked("About bread.", [time]).map(\.title) == ["Bread"])
        let a = "In [Flat hunting](chat:aaaaaaaa) and on [a page](https://a.example)."
        #expect(Markdown.spans(a).compactMap(\.url) == ["chat:aaaaaaaa", "https://a.example"] && PastChats.plain(a) == "In Flat hunting and on [a page](https://a.example).")
    }

    /// Two chats in a real store: the second finds the first, its link opens it, and a deleted chat does not open.
    @Test func aChatFindsAnEarlierOne() async throws {
        let s = try StandIn(.words("Linden Street, it is cheaper."), .call(PastChats.name, #"{"words":"flat"}"#), .words("You chose Linden Street."), .call(PastChats.name, #"{"words":"flat"}"#), .words("Linden Street."))
        let (a, first) = try saved(s), router = Router(a)
        first.submit("Which flat should we take?"); await first.wait()
        let second = ChatModel(a); second.submit("What did we decide about the flat?"); await second.wait()
        let ref = try #require(first.chat?.id.uuidString.lowercased().prefix(8)), result = s.chats[2].body
        #expect(result.contains("(chat:\(ref))") && result.contains("it is cheaper") && !result.contains("User: What did we decide"), "the chat that asks is not a past one")
        #expect(second.entries.last?.steps.first?.state == .done)
        #expect(router.open(ref: String(ref)) && router.now?.chat?.id == first.chat?.id)
        // An answer that was looked up is no find.
        let third = ChatModel(a); third.submit("And the flat?"); await third.wait()
        #expect(!s.chats[4].body.contains("User: What did we decide"))
        a.store.delete(try #require(first.chat))
        #expect(!router.open(ref: String(ref)) && !router.open(ref: ""))
        let t = ChatModel(a, store: try .temporary()); t.submit("Hi"); await t.wait()
        #expect(s.chats.last?.body.contains(PastChats.name) == false)
    }

    /// What was agreed by mail is in no chat, so a search leads on to the mail, where the chat can search it.
    @Test func aSearchLeadsToTheMail() {
        let none = PastChats.mailToo("Nothing found for these words in the saved chats. Try other words, or a time without words. Today is Sat 26 Dec 2026.")
        #expect(none.contains("email_search") && !none.contains("Try other words"))
        let hit = "Found in: [A](chat:1a2b3c4d)"; #expect(PastChats.mailToo(hit).hasPrefix(hit + "\nFor the assistant: ") && PastChats.mailToo(hit).contains("email_search"))
    }
}
