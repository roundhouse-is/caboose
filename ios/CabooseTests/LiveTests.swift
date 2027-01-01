import AVFoundation
import CoreGraphics
import CryptoKit
import EventKit
import Foundation
import ImageIO
import Testing
import UniformTypeIdentifiers
@testable import Caboose

private nonisolated final class LiveEar: EarEngine { func hear(_ pcm: [Int16]) -> String { "How long is the platform?" } }

@MainActor @Suite(.serialized) struct LiveTests {
    private nonisolated static let frame: Data = {
        let ctx = CGContext(data: nil, width: 4, height: 4, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
        ctx.setFillColor(red: 0.2, green: 0.6, blue: 0.3, alpha: 1)
        ctx.fill(CGRect(x: 0, y: 0, width: 4, height: 4))
        let out = NSMutableData()
        let dest = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil)!
        let props: [CFString: Any] = [
            kCGImagePropertyGPSDictionary: [kCGImagePropertyGPSLatitude: 46.948, kCGImagePropertyGPSLatitudeRef: "N"],
        ]
        CGImageDestinationAddImage(dest, ctx.makeImage()!, props as CFDictionary)
        CGImageDestinationFinalize(dest)
        return out as Data
    }()
    private final class Eye: LookEye {
        var on = false, failed: () -> Void = {}
        func start(front: Bool) { on = true }
        func stop() { on = false }
        func take() async -> Data? { LiveTests.frame }
    }
    /// A speaker with no sound: the real engine of a loaded runner can take minutes to say that it has played a sound, which these tests do not check.
    private final class NoSound: SpeechSink {
        var head: Int64? { nil }
        func start(rate: Double, speed: Double) throws {}
        func schedule(_ pcm: Data, onPlayed: @escaping @Sendable () -> Void) throws { onPlayed() }
        func pause() {}
        func resume() {}
        func stop() {}
    }
    private final class Clock { var now = Date(timeIntervalSince1970: 1_000) }
    private func live(_ c: ChatModel) -> (LiveModel, Eye, Clock) {
        let e = Eye(), t = Clock()
        return (LiveModel(c, look: LookSession(e, now: { t.now }, may: { .yes }, ask: { true }), speaker: Speaker(makeSink: { NoSound() }), now: { t.now }), e, t)
    }

    /// The words after a pause are in the person's one message, and what was answered to the first ones alone is gone.
    @Test func wordsAfterAPauseAreInTheSameMessage() async throws {
        let s = try StandIn(.words("Lunch is on Thursday."), .words("Lunch is on Friday.")), (_, c) = try saved(s)
        c.submit("Add lunch on Thursday.", waits: false, spoken: true); await c.wait()
        c.again("Add lunch on Thursday. No, Friday.", look: nil); await c.wait()
        #expect(c.entries.map(\.text) == ["Add lunch on Thursday. No, Friday.", "Lunch is on Friday."])
        #expect(s.chats.count == 2 && s.chats[1].body.contains("No, Friday."))
        #expect(!s.chats[1].body.contains("Lunch is on Thursday."))
    }

    @Test func leavingStopsTheCameraAndNotTheMicrophone() throws {
        let (_, c) = try saved(try StandIn()), (l, e, _) = live(c)
        l.look.toggle(); l.look.look(); l.left()
        #expect(!l.muted && !l.over && !e.on && l.look.state.taken == nil)
        l.mute(true); l.back(); l.left(); #expect(l.muted, "it stays as it was")
    }
    @Test func fiveMinutesWithoutAWordEndItOnlyOffTheScreen() throws {
        let (_, c) = try saved(try StandIn()), (l, _, t) = live(c)
        t.now += 3_600; l.tick(); #expect(!l.over, "on the screen nothing ends")
        l.left(); t.now += 299; l.tick(); #expect(!l.over, "it counts from leaving when the last word was before that")
        l.back(); t.now += 60; l.left(); l.mute(true); t.now += 299; l.tick(); #expect(!l.over)
        t.now += 1; l.tick()
        #expect(l.over && c.hint == "Live ended after 5 minutes without a word." && c.talking == nil)
    }
    @Test func aWordBeginsTheFiveMinutesAgain() {
        let at = Date(timeIntervalSince1970: 0)
        #expect(!Quiet(word: at + 100, left: at).over(at + 399) && Quiet(word: at + 100, left: at).over(at + 400) && !Quiet(word: at, left: nil).over(at + 9_999))
    }
    @Test func aCallMutes() throws {
        let (_, c) = try saved(try StandIn()), (l, _, _) = live(c)
        l.interrupted(); #expect(l.muted && l.note == LiveModel.called && !l.over)
        l.mute(false); #expect(!l.muted && l.note == nil)
    }
    @Test func aLateWordOfTheServerLeavesTheLineOfTheCall() throws {
        let (_, c) = try saved(try StandIn()), (l, _, _) = live(c)
        l.interrupted(); l.heard("and then we")
        #expect(l.said == "and then we" && l.note == LiveModel.called, "the microphone stays closed until the person goes on")
        l.mute(false); l.heard("go on"); #expect(l.note == nil)
    }
    /// After Undo by a tap nothing in Live says any more that the event was added. Needs the calendar of the simulator.
    @Test(.enabled(if: CalendarRead.allowed), arguments: [1, 2, 3]) func undoLeavesNoOldWords(_ n: Int) async throws {
        let (_, c) = try saved(try StandIn()), (l, _, _) = live(c), store = EKEventStore(), names = (1...3).map { "Tea \($0) \(UUID().uuidString.prefix(6))" }
        // The third time one of two was renamed since.
        let titles = Array(names.prefix(min(n, 2))), call = #"{"events":["# + titles.map { #"{"title":"\#($0)","start":"2027-01-06T12:30","end":"2027-01-06T13:30"}"# }.joined(separator: ",") + "]}"
        var ids: [String] = []
        _ = try await Phone.addEvents(try #require(Arguments(call))) { ids = $0 }
        defer { store.reset(); for id in ids { if let e = store.event(withIdentifier: id) { try? store.remove(e, span: .thisEvent) } } }
        if n == 3 { let e = try #require(store.event(withIdentifier: ids[1])); e.title = names[2]; try store.save(e, span: .thisEvent) }
        let step = Step(id: "call", tool: EventPlan.name, arguments: call, state: .done, result: "Added to the calendar.", decision: .once, events: ids)
        c.kept(asked: "Tea", said: "Tea is in your calendar.", steps: [step]); l.cards.stepped([step])
        #expect(l.cards.list.first?.head == "In your calendar")
        await l.undo("call")
        let card = try #require(l.cards.list.first), said = ["It is out again.", "They are out again.", EventPlan.out(but: [names[1]])][n - 1]
        #expect(l.tookBack == said && card.head == (n == 3 ? "Not all taken back" : "Taken out again") && !card.lines.contains { $0.hasPrefix("Add ") } && !l.cards.undoes(card))
        #expect(c.entries.last?.steps.first?.result == (n == 3 ? said : EventPlan.out), "the step under the answer says it too")
        l.heard("And now?"); #expect(l.tookBack == nil)
    }
    /// Red while Live said "It is out again" of a reminder that still stood, with its earlier words.
    @Test func aReminderThatGotItsNameLater() async throws {
        let (a, c) = try saved(try StandIn()), (l, _, _) = live(c), due = Date.now + 86_400
        a.reminders = .inMemory()
        let id = try await a.reminders.add("Pack the train tickets", due).id
        func step(_ call: String, _ title: String, _ state: String) -> Step {
            var card = FactCard(FactCard.reminder); card.title = title; card.ref = id; card.due = due.ms; card.state = state
            if state == FactCard.changed { card.was = due.ms; card.had = "Reminder" }
            return Step(id: call, tool: "reminder_add", arguments: "{}", state: .done, result: "Added.", decision: .once, card: card)
        }
        for s in [step("one", "Reminder", FactCard.set), step("two", "Pack the train tickets", FactCard.changed)] { c.kept(asked: "Remind me", said: "It is set.", steps: [s]); l.cards.stepped([s]) }
        await l.undo("one"); #expect(l.tookBack == "That cannot be taken back now.")
        await l.undo("two"); #expect(l.tookBack == "This change is taken back." && l.cards.list[1].head == "This change is taken back")
        #expect(try await a.reminders.find(id)?.title == "Reminder")
        await l.undo("one"); #expect(l.tookBack == "It is out again." && l.cards.list[0].head == "Taken out again")
        #expect(try await a.reminders.find(id) == nil)
    }
    /// An event that one turn of Live added and the next one changed. Needs the calendar of the simulator.
    @Test(.enabled(if: CalendarRead.allowed), arguments: ["one", "two"]) func anEventAndItsChange(_ first: String) async throws {
        let (_, c) = try saved(try StandIn()), (l, _, _) = live(c), store = EKEventStore(), tea = "Tea \(UUID().uuidString.prefix(6))"
        let call = #"{"events":[{"title":"\#(tea)","start":"2027-01-06T12:30","end":"2027-01-06T13:30"}]}"#, reach = CalendarChange.Reach(desk: nil)
        var ids: [String] = []
        let said = try await Phone.addEvents(try #require(Arguments(call))) { ids = $0 }
        defer { store.reset(); for id in ids { if let e = store.event(withIdentifier: id) { try? store.remove(e, span: .thisEvent) } } }
        let one = Step(id: "one", tool: EventPlan.name, arguments: call, state: .done, result: said, decision: .once, events: ids)
        let ref = try #require(said.firstMatch(of: /\{id: ([^}]+)\}/)?.1), raw = "{\"changes\":[{\"id\":\"\(ref)\",\"start\":\"2027-01-06T15:00\"}]}"
        let made = try await CalendarChange.steps(try #require(Arguments(raw)), reach), back = try await CalendarChange.write(made, reach).back
        let two = Step(id: "two", tool: CalendarChange.name, arguments: raw, state: .done, result: "\(CalendarChange.done(made)).", decision: .once, undo: CalendarChange.encoded(back))
        for s in [one, two] { c.kept(asked: "Tea", said: "Done.", steps: [s]); l.cards.stepped([s]) }
        // Both are on one card, so its Undo takes back the last step first, whichever of the two calls it goes by.
        await l.undo(first)
        #expect(l.tookBack == "This change is taken back." && l.cards.list.map(\.head) == ["In your calendar", "This change is taken back"])
        store.reset(); #expect(store.event(withIdentifier: ids[0])?.startDate == When.date("2027-01-06T12:30"))
        await l.undo("one"); #expect(l.tookBack == "It is out again." && l.cards.list.map(\.head) == ["Taken out again", "This change is taken back"])
        store.reset(); #expect(store.event(withIdentifier: ids[0]) == nil && l.cards.list.allSatisfy { !l.cards.undoes($0) })
    }
    /// Red while the card said that an event was in the calendar which somebody had deleted there, and while an undo spoke for a call after it with the same id.
    @Test(.enabled(if: CalendarRead.allowed)) func whatWasDeletedInCalendarIsNotToldAsThere() async throws {
        let (_, c) = try saved(try StandIn()), (l, _, _) = live(c), store = EKEventStore(), call = #"{"events":[{"title":"Tea \#(UUID().uuidString.prefix(6))","start":"2027-01-06T12:30","end":"2027-01-06T13:30"}]}"#
        var ids: [String] = []
        _ = try await Phone.addEvents(try #require(Arguments(call))) { ids = $0 }
        try store.remove(try #require(store.event(withIdentifier: ids[0])), span: .thisEvent)
        var step = Step(id: "call", tool: EventPlan.name, arguments: call, state: .done, result: "Added to the calendar.", decision: .once, events: ids)
        c.kept(asked: "Tea", said: "Tea is in your calendar.", steps: [step]); l.cards.stepped([step])
        await l.undo("call")
        #expect(l.tookBack == "It is no longer in your calendar." && l.cards.list.first?.head == "Not taken back" && !l.cards.undoes(l.cards.list[0]))
        step.state = .running; l.cards.stepped([step]); step.state = .done; l.cards.stepped([step])
        #expect(l.cards.list.first?.head == "In your calendar")
    }
    /// The calendar does not know the event, so nothing is told as gone and the card stays as it was.
    @Test func undoThatFailsSaysSo() async throws {
        let (_, c) = try saved(try StandIn()), (l, _, _) = live(c)
        let step = Step(id: "call", tool: EventPlan.name, arguments: "{}", state: .done, result: "Added.", decision: .once, adds: [EventBack(how: .added, title: "Tea", account: 99, calendar: "x", href: "/x.ics", uid: "x")])
        c.kept(asked: "Tea", said: "Tea is in your calendar.", steps: [step]); l.cards.stepped([step])
        await l.undo("call")
        #expect(l.tookBack == "Nothing was taken back. The calendar of your mail account cannot be reached. Try Undo again when you are online." && l.cards.list.first?.head == "In your calendar" && l.cards.undoes(l.cards.list[0]) && c.entries.last?.steps.first?.result == "Added.")
    }
    @Test func whatIsHeardDuringAnAnswerIsDropped() async {
        let g = Gate(); g.give(Data([1]))
        let first = g.open(); g.give(Data([2])); g.close(); g.give(Data([3]))
        let second = g.open(); g.give(Data([4])); g.close()
        var all: [Data] = []
        for await d in first { all.append(d) }
        for await d in second { all.append(d) }
        #expect(all == [Data([2]), Data([4])] && !g.listens)
    }
    @Test func theFirstLineSaysWhereTheWordsGo() async throws {
        let s = try StandIn(.words("Yes.")), (a, c) = try saved(s), closed = ChatModel(a, store: try .temporary())
        #expect(LiveModel.into(c) == "New chat" && LiveModel.into(closed) == "In your temporary chat")
        c.submit("Trip to Oslo"); await c.wait()
        #expect(LiveModel.into(c) == "In the chat: \(c.title)" && c.title.contains("Oslo"))
        c.chat?.title = " "; #expect(LiveModel.into(c) == "In this chat")
    }
    @Test func aPictureGoesOnceAndTheNextTurnBeginsTheSame() async throws {
        let s = try StandIn(.words("A fern."), .words("Twice a week.")), (_, c) = try saved(s), (l, _, _) = live(c)
        l.look.toggle(); l.look.look()
        let seen = await l.look.take(); await l.turn("What is this?", look: seen)
        #expect(l.look.state.sent == 1 && l.look.state.lamp == .on && c.entries.map(\.text) == ["What is this?\n[Looked at 1 frame]", "A fern."] && c.entries[0].file == nil)
        await l.turn("How often do I water it?")
        let clean = try #require(Pictures.stripMetadata(Self.frame))
        let b = s.chats.map(\.body), picture = "data:image/jpeg;base64,\(clean.base64EncodedString())"
        #expect(b.count == 2 && b[0].components(separatedBy: picture).count == 2 && !b[1].contains("image_url"))
        // Up to the question both are the same bytes, so the server does not read them again.
        func front(_ body: String) throws -> Substring { body[try #require(body.range(of: #""messages""#)).lowerBound..<(try #require(body.range(of: #"{"role":"user""#))).lowerBound] }
        let one = try front(b[0]), two = try front(b[1])
        #expect(two.count > 200 && one == two)
    }
    @Test func aLiveTurnSaysItIsSpokenAndATypedOneDoesNotAndThePromptStaysTheSame() async throws {
        let s = try StandIn(.words("I hear you."), .words("Typed.")), (_, c) = try saved(s), (l, _, _) = live(c)
        await l.turn("Can you hear me right now?")
        c.submit("And now typed?"); await c.wait()
        let turns = s.chats.map(\.body)
        #expect(turns.count == 2 && s.requests.filter { $0.body.contains(DoneCheck.wish) }.count == 1, "a typed answer is not asked about")
        let spoken = try #require(JSON.parse(turns[0])), typed = try #require(JSON.parse(turns[1]))
        let spokenMessages = try #require(spoken["messages"]?.items), typedMessages = try #require(typed["messages"]?.items)
        #expect(spokenMessages.first?["role"]?.text == "system" && spokenMessages.first?["content"]?.text == typedMessages.first?["content"]?.text)
        #expect(spokenMessages.last?["content"]?.text?.contains(LiveText.tail) == true)
        #expect(typedMessages.last?["content"]?.text?.contains(LiveText.tail) == false)
    }
    @Test func aServerThatRefusesThePictureIsToldOnce() async throws {
        let s = try StandIn(.json(400, #"{"error":{"message":"image input is not supported - hint: if this is unexpected, you may need to provide the mmproj"}}"#)), (a, c) = try saved(s), (l, _, _) = live(c)
        #expect(a.caps.vision)
        await l.turn("What is this?", look: Self.frame)
        #expect(c.entries.last?.kind == .fault && l.problem == c.entries.last?.text && l.problem?.contains("could not read the photo") == true && s.chats.count == 1)
    }
    /// The notices of an answer are for somebody who does not hear it, and half a minute does not end it.
    @Test func anAnswerInLiveNeedsNoLeaveAndRingsNoBell() async throws {
        let s = try StandIn(.words("It is long.")), (a, c) = try saved(s), (l, _, _) = live(c)
        var told = 0, asked = 0
        a.away = Away(after: .zero, beat: .milliseconds(10), open: { false }, longer: { _, _, _ in asked += 1; return nil }, tell: { _, _ in told += 1; return true })
        c.talking = l; await l.turn("How long?")
        #expect(told == 0 && asked == 0 && c.entries.last?.text == "It is long.")
        c.talking = nil; c.submit("And now?"); await c.wait(); #expect(told == 1)
    }
    @Test func aLiveTurnReadsTheFolderForADay() async throws {
        let s = try StandIn(.call("calendar_read", #"{"from":"tomorrow","words":"train"}"#), .words("Your train leaves at 10:30."))
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!, secrets: Secrets(saved: false))
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(StandIn.models.utf8), url: s.url), chatModel: "auto")
        let cal = try a.mail.keep(Mailbox("live-cal@example.test", Provider(name: "Other", imap: "i", smtp: "s")), "pw")
        a.mail.change(cal) {
            $0.kind = .oauth
            $0.caldavCalendars = [RemoteCalendar(id: "work", name: "Work", href: "https://caldav.example.test/work/", account: "live-cal@example.test")]
        }
        let now = Date.now, day = Day(now, .current).plus(days: 1)
        let f = Folder(name: "Trip to Kornmark", at: now)
        f.state = .kept; f.kindName = Folder.tripKind; f.checked = now
        a.store.context.insert(f); a.store.number(f)
        f.entries = [FolderEntry(id: f.numbered(), kind: .plan, words: "Train to Kornmark", value: "\(day.iso)T10:30", quote: "Train R 41 on \(day.long) at 10:30.", mail: 0, at: now,
                                plan: Leg(type: Leg.train, number: "R 41", from: TripSpot(name: "Selvhaven"), to: TripSpot(name: "Kornmark"), end: "\(day.iso)T12:10").text)]
        try a.store.context.save()
        let c = ChatModel(a), (l, _, _) = live(c)
        await l.turn("when is my train tomorrow")
        let second = try #require(s.chats.dropFirst().first)
        #expect(second.body.contains("Train R 41 to Kornmark") && second.body.contains("10:30"))
        #expect(c.entries.last?.text == "Your train leaves at 10:30.")
    }

    @Test func closingATemporaryChatEndsIt() throws {
        let (a, _) = try saved(try StandIn()), c = ChatModel(a, store: try .temporary()), (l, _, _) = live(c)
        c.talking = l; c.close(); #expect(l.over)
    }
    @Test func aCardAloneIsSaid() async throws {
        let s = try StandIn(.call("ui_show", Cards.example), .words("")), (_, c) = try saved(s), (l, _, _) = live(c)
        await l.turn("Make a list")
        if c.entries.contains(where: { $0.kind == .card }) { #expect(l.caption == LiveModel.inChat && s.requests.filter { $0.path == "/v1/audio/speech" }.map(StandIn.input) == [LiveModel.inChat]) } else { Issue.record("no card: \(c.entries.map(\.text))") }
    }

    /// The connection is lost while the voice waits: nobody could check those words, and no tool ran.
    @Test func whatWasHeldBackIsNotSpokenAfterAFault() async throws {
        let s = try StandIn(), (_, c) = try saved(s), (l, _, _) = live(c)
        s.on("/v1/chat/completions") { r in r.body.contains(DoneCheck.wish) ? .words("yes") : .raw("data: {\"choices\":[{\"delta\":{\"content\":\"I have set the reminder. \"}}]}\n\n", drops: true) }
        await l.turn("Remind me at nine")
        #expect(c.entries.last?.kind == .fault && l.problem != nil)
        #expect(s.requests.filter { $0.path == "/v1/audio/speech" }.isEmpty)
    }

    /// A server that lists only chat models, one on chat completions and one only on Responses. The chat model answers, the phone reads
    /// it, and the turn is kept in the chat.
    @Test(arguments: [("chat-a", "/v1/chat/completions"), ("codex-r", "/v1/responses")])
    func aChatOnlyServerAnswersLiveAndThePhoneSpeaks(_ c: (model: String, route: String)) async throws {
        let s = try StandIn(), heard = Said(), answer = "The platform is long and it has a roof over the middle."
        let models = #"{"object":"list","data":[{"id":"chat-a","type":"chat","modalities":{"input":["text"],"output":["text"]}},{"id":"codex-r","type":"chat","modalities":{"input":["text"],"output":["text"]},"api":{"responses":{}}}]}"#
        s.models(models)
        s.on("/v1/chat/completions") { _ in .words(answer) }
        s.on("/v1/responses") { _ in StandIn.Reply(pieces: [
            StandIn.Reply.event(#"{"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"The platform is long "}"#),
            StandIn.Reply.event(#"{"type":"response.output_text.delta","output_index":0,"content_index":0,"delta":"and it has a roof over the middle."}"#),
            StandIn.Reply.event(#"{"type":"response.completed","response":{"model":"codex-r","usage":{"input_tokens":12,"output_tokens":9}}}"#),
        ]) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        let list = try #require(ModelList.parse(Data(models.utf8), url: s.url))
        try a.connect(url: s.url, key: "", list: list, chatModel: c.model)
        let voice = LocalVoice(id: "p", tag: "en-US", name: "Pat", usual: true)
        a.phone.installed = { [voice] }; a.phone.make = { t, _, _ in heard.all.append(t); return (Data(count: 400), 24_000) }
        await a.phone.look()
        let dir = URL.temporaryDirectory.appending(path: "ear-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let words = "How long is the platform?", data = Data(words.utf8)
        try data.write(to: dir.appending(path: "words.txt"))
        let earModel = EarModel(base: "http://x/", files: [EarFile(name: "words.txt", size: Int64(data.count), sha256: EarFiles.hex(SHA256.hash(data: data)))]) { _ in LiveEar() }
        let defaults = UserDefaults(suiteName: UUID().uuidString)!
        defaults.set(true, forKey: "earProved")
        a.ear.attach(dir, model: earModel, defaults: defaults, memory: 8_000_000_000) { .ephemeral }
        #expect(a.caps.live && !a.caps.hear && !a.caps.speak && a.speakers == [.phone])
        let chat = ChatModel(a), (l, _, _) = live(chat)
        await l.turn("How long is the platform?")
        #expect(chat.entries.map(\.text) == ["How long is the platform?", answer])
        #expect(heard.all == [answer])
        #expect(s.paths.contains(c.route) && !s.paths.contains(c.route == "/v1/responses" ? "/v1/chat/completions" : "/v1/responses"))
        #expect(!s.paths.contains("/v1/audio/speech") && !s.paths.contains("/v1/audio/transcriptions"))
        #expect(s.requests.first { $0.path == c.route }?.body.contains("How long is the platform?") == true)
    }

    @Test func readMeInTheOneAtATimeLoopCallsReadOutWithTheAddress() async throws {
        let listed = StandIn.models.replacingOccurrences(of: #""data":["#, with: #""data":[{"id":"decision","owned_by":"roundhouse-alias","modality":"decision","roundhouse":{"caps":{"decision":true}}},"#)
        let s = try StandIn(.call("web_fetch", #"{"url":"https://EXAMPLE.org/harbour/"}"#), .words("Playing."), models: listed)
        s.on("/v1/systemone") { _ in .json(200, #"{"answers":{"read":{"noul":0.95},"search":{"noul":0},"picture":{"noul":0},"report":{"noul":0},"weather":{"noul":0},"change":{"noul":0},"gift_idea":{"noul":0}}}"#) }
        let a = AppModel(store: try tempStore(), defaults: UserDefaults(suiteName: UUID().uuidString)!)
        try a.connect(url: s.url, key: "", list: ModelList.parse(Data(listed.utf8), url: s.url), chatModel: "auto")
        await a.refresh()
        let c = ChatModel(a)
        let voice = LocalVoice(id: "p", tag: "en-US", name: "Pat", usual: true)
        var heard: [String] = []
        a.phone.installed = { [voice] }; a.phone.make = { t, _, _ in heard.append(t); return (Data(count: 200), 24_000) }
        await a.phone.look()
        a.settings.phoneSpeaks = true
        var reads = 0
        a.page = { url in
            reads += 1
            return Web.Page(url: url, title: "Harbour news", text: "# The new ferry\n\nThe ferry to the island runs again from Monday. It carries forty people and their bikes.", links: [], cut: false)
        }
        let (l, _, _) = live(c)
        await l.turn("Read me https://example.org/harbour")
        let steps = c.entries.flatMap(\.steps)
        let call = try #require(steps.first { $0.tool == ReadOut.name })
        #expect(JSON.parse(call.arguments)?["source"]?.text == "https://example.org/harbour")
        #expect(!steps.contains { $0.tool == WebPages.name })
        #expect(reads == 1 && !heard.isEmpty && heard.joined().contains("ferry to the island"))
    }

    private final class Said { var all: [String] = [] }
}
