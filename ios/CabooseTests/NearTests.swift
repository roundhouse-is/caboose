import Foundation
import Testing
import UserNotifications
@testable import Caboose

/// iOS that says nothing, or takes nothing.
private final class Mute: NoticeCenter {
    var says: NoticeSettings?
    func settings() async -> NoticeSettings? { says }
    func ask() async {}
    var takes = false, taken: [String] = []
    func add(_ r: UNNotificationRequest) async -> Bool { if takes { taken.append(r.identifier) }; return takes }
    func pending() async -> [UNNotificationRequest]? { nil }
    func shown() async -> [String]? { nil }
    func drop(pending: [String]) {}
    func drop(shown: [String]) {}
    func dropAllPending() {}
    func dropAllShown() {}
    func set(_ kinds: Set<UNNotificationCategory>) {}
    func setBadge(_ count: Int) {}
}

/// "Tell me when I am near": what is asked, what iOS is given and how it ends. iOS itself is a stand-in here.
@MainActor struct NearTests {
    private final class Given {
        var list: [NearAlert] = [], location = NearPhone.Location.exact, notify: Bool? = true, says = true, asked = 0, takes = true, lists = true
        var phone: NearPhone {
            var p = NearPhone()
            p.location = { self.location }; p.mayNotify = { self.notify }
            p.askToNotify = { self.asked += 1; self.notify = self.says }
            p.waiting = { self.lists ? self.list : nil }; p.add = { guard self.takes else { throw NearAlerts.refused }; self.list.append($0) }; p.remove = { ids in self.list.removeAll { ids.contains($0.id) } }
            return p
        }
    }
    private let zurich = Spot(lat: 47.3769, lon: 8.5417), bern = Spot(lat: 46.9480, lon: 7.4474)
    private func context(_ g: Given, at got: Position.Got? = nil, none: Bool = false) -> (ToolContext, NearAlerts) {
        let near = NearAlerts(g.phone)
        var p = Position()
        p.allowed = { true }
        p.now = { [zurich] in if none { throw WhereTool.none }; return got ?? .init(at: Fix(spot: zurich, within: 8, age: 1)) }
        p.find = { [bern] in $0.hasPrefix("Bern") ? [Target(spot: bern, name: "Bahnhofplatz 10, 3011 Bern")] : [] }
        return (ToolContext(draw: { _, _ in "" }, alarm: { _ in }, search: { _ in "" }, position: p, near: near), near)
    }
    private func args(_ to: String, _ metres: String? = nil) -> Arguments { Arguments(JSON.object([.init("to", .string(to))] + (metres.map { [.init("metres_n", .number($0))] } ?? [])).encoded)! }

    @Test func iOSGetsThePlaceAndTheAnswerSaysWhatItCannotPromise() async throws {
        let g = Given(), (c, near) = context(g), said = try await NearTool.run("Bern station", nil, c), a = try #require(g.list.first)
        #expect(a.name == "Bern station" && a.address == "Bahnhofplatz 10, 3011 Bern" && a.spot == bern && a.metres == 300 && a.chat == c.chat && near.all == [a])
        #expect(said.hasPrefix("Active: ") && said.contains("within 300 m of Bern station (Bahnhofplatz 10, 3011 Bern)") && said.contains("some minutes late"))
        #expect(!said.contains("47.37") && !said.contains(" km"), "the position is not in it")
    }
    @Test func thePersonReadsTheSameBeforeSayingYes() {
        let q = NearTool.question(args("Bern", "500"), allowed: false)
        #expect(q.hasPrefix("Tell you once when you are close to Bern\nWithin 500 m") && q.contains("some minutes late") && q.contains("Allow While Using App"))
        #expect(!NearTool.question(args("Bern"), allowed: true).contains("Allow While Using App"))
        #expect(NearTool.question(args("stop Bern"), allowed: true) == "Stop telling you about Bern" && NearTool.tool.usual == .ask)
    }
    @Test func aCircleIsOneThatIOSIsGoodFor() {
        #expect([nil, 50, 500, 90_000, .nan].map(NearTool.reach) == [300, 200, 500, 20_000, 300])
    }
    @Test func nothingStartsWhereIOSWouldStaySilent() async throws {
        let g = Given(), (c, _) = context(g)
        func settings() async -> Bool { do { _ = try await NearTool.run("Bern", nil, c); return false } catch { return (error as? ToolFault)?.settings == true } }
        g.location = .approximate; #expect(await settings() && g.asked == 0, "the second question comes only when the first one was a yes")
        g.location = .exact; g.notify = false; g.says = false; #expect(await settings() && g.asked == 1)
        #expect(g.list.isEmpty)
        g.says = true; _ = try await NearTool.run("Bern", nil, c); #expect(g.list.count == 1)
    }
    /// Red while no answer counted as a no, and as an empty list.
    @Test func noAnswerOfIOSIsNoRefusal() async throws {
        let g = Given(), (c, near) = context(g)
        g.notify = nil
        #expect(try await NearTool.run("Bern", nil, c).hasPrefix("Active: ") && g.list.count == 1 && near.held == nil && g.asked == 0)
        g.lists = false; #expect(try await NearTool.run("46.1, 7.1", nil, c).hasPrefix("Active: ") && near.all.count == 2)
        g.takes = false
        do { _ = try await NearTool.run("46.2, 7.1", nil, c); Issue.record("It started.") } catch { #expect(error.localizedDescription == "Not started. iOS did not answer. Try again." && (error as? ToolFault)?.settings != true) }
        #expect(near.all.count == 2)
    }
    /// The same for a reminder of a bill or a letter. Red while the card said that notifications are off.
    @Test func aReminderIsNotRefusedWithoutAnAnswer() async {
        let before = Notices.center, mute = Mute()
        Notices.center = mute; defer { Notices.center = before }
        #expect(await Bell.may()); #expect(await !Bell.refused())
        mute.says = NoticeSettings(status: .denied, previews: .always); #expect(await !Bell.may())
    }
    /// A pass over the folders says nothing while iOS is silent, or takes nothing. The next one says it. Red while a notice that iOS did not take counted as said.
    @Test func theNextPassBringsWhatIOSDidNotTake() async throws {
        let a = AppModel(store: try .temporary(), defaults: UserDefaults(suiteName: "mute-\(UUID().uuidString)")!, secrets: Secrets(saved: false)), noon = Calendar.current.date(bySettingHour: 12, minute: 0, second: 0, of: .now)!
        a.folders.now = { noon }
        let f = a.folders.work.startBills(), i = FolderBill.Info(payee: "Quill Books", amount: "84.00", currency: "EUR", due: Day(noon, .current).iso, section: "one_off", how: "model", number: "QB 77")
        var m = FolderMail(); m.id = f.numbered(); m.subject = "Quill Books"; m.at = noon - 86_400; m.text = "Bill of Quill Books"; m.place = .inside; m.read = true; m.readAt = m.at; m.paper = .camera
        var e = FolderEntry(kind: .step, label: FolderBill.pay, words: FolderBill.words(i), quote: "Bill", mail: m.id, at: m.at); e.id = f.numbered(); e.yours = true; e.due = i.due; e.plan = FolderBill.write(i)
        f.mails = [m]; f.entries = [e]; try a.store.context.save()
        let before = Notices.center, mute = Mute(); Notices.center = mute; defer { Notices.center = before }
        await a.folders.pass(); #expect(f.told.day.isEmpty, "silent")
        mute.says = NoticeSettings(status: .authorized, previews: .always)
        await a.folders.pass(); #expect(f.told.day.isEmpty, "not taken")
        mute.takes = true; await a.folders.pass(); #expect(mute.taken.filter { $0.hasPrefix(FolderBell.front) }.count == 1); #expect(f.told.day == Day(noon, .current).iso)
        await a.folders.pass(); #expect(mute.taken.filter { $0.hasPrefix(FolderBell.front) }.count == 1, "once")
    }
    /// The only look at the real service of iOS, which the UI tests keep out. It may be silent, but what it says fits what it takes.
    @Test func theServiceOfIOSTakesWhatItAllows() async {
        let phone = PhoneNotices(), c = UNMutableNotificationContent(); c.title = "Caboose"
        guard let says = await phone.settings(), says.status == .denied || says.status == .notDetermined else { return }
        #expect(await !phone.add(UNNotificationRequest(identifier: "test-\(UUID().uuidString)", content: c, trigger: UNTimeIntervalNotificationTrigger(timeInterval: 86_400, repeats: false))))
    }
    @Test func whoIsThereAlreadyIsTold() async throws {
        let g = Given(), (c, _) = context(g, at: .init(at: Fix(spot: bern, within: 10, age: 1)))
        #expect(try await NearTool.run("Bern", nil, c).hasPrefix("Not started: the user is already within 300 m of Bern") && g.list.isEmpty)
        let (rough, _) = context(g, at: .init(at: Fix(spot: bern, within: 800, age: 1)))
        _ = try await NearTool.run("Bern", nil, rough); #expect(g.list.count == 1, "a rough position does not say so")
    }
    @Test func itStartsIndoorsWithoutAPosition() async throws {
        let g = Given(), (c, _) = context(g, none: true)
        #expect(try await NearTool.run("Bern", nil, c).contains("There is no position right now") && g.list.count == 1)
    }
    @Test func theyDoNotPileUp() async throws {
        let g = Given(), (c, _) = context(g)
        _ = try await NearTool.run("Bern", nil, c); #expect(try await NearTool.run("Bern station", 1_000, c).contains("in the place of the earlier one") && g.list.map(\.metres) == [1_000])
        for i in 1..<NearAlerts.most { _ = try await NearTool.run("46.\(i), 7.1", nil, c) }
        await #expect(throws: ToolFault.self) { try await NearTool.run("45.1, 7.1", nil, c) }
        #expect(g.list.count == NearAlerts.most)
        _ = try await NearTool.run("Bern", nil, c); #expect(g.list.count == NearAlerts.most, "the same place still goes")
    }
    @Test func stopEndsOneOrAll() async throws {
        let g = Given(), (c, _) = context(g)
        #expect(try await NearTool.run("stop", nil, c) == "No trip was being followed.")
        _ = try await NearTool.run("Bern", nil, c); _ = try await NearTool.run("46.1, 7.1", nil, c)
        #expect(try await NearTool.run("stop Basel", nil, c).hasPrefix("Nothing ended.") && g.list.count == 2)
        _ = try await NearTool.run("Stop Bern", nil, c); #expect(g.list.map(\.name) == [PlaceText.point])
        _ = try await NearTool.run("cancel", nil, c); #expect(g.list.isEmpty)
        #expect(NearTool.ending("Stop & Shop") == nil && NearTool.ending("Stopfelreuth") == nil)
    }
    /// After an arrival and after a restart the list is what iOS still has.
    @Test func whatIOSHasIsWhatIsShown() async throws {
        let g = Given(), (c, _) = context(g)
        _ = try await NearTool.run("Bern", nil, c)
        let again = NearAlerts(g.phone); await again.look()
        #expect(again.all == g.list && again.held == nil)
        g.location = .none; await again.look(); #expect(again.held?.contains("While Using the App") == true)
        g.list = []; await again.look(); #expect(again.all.isEmpty)
    }
    @Test func theRequestIsTheSameBeforeAndAfter() async throws {
        let s = try StandIn(.call(NearTool.name, #"{"to":"Bern","user_on_way":"yes"}"#), .words("I will tell you."), .words("Yes.")), (a, c) = try saved(s), g = Given()
        let (stand, _) = context(g)
        a.position = stand.position; a.near.phone = g.phone; a.settings.autoMode = true
        c.submit("Tell me when I am near Bern"); await c.wait()
        let step = try #require(c.entries.last?.steps.first)
        #expect(g.list.first?.chat == c.chat?.id && step.alarm == g.list.first?.id && step.receipted && step.result == "The details of the trip are not kept.")
        c.submit("Sure?"); await c.wait()
        let all = s.chats.map { JSON.parse($0.body) }
        #expect(all.count == 3 && all.allSatisfy { $0?["tools"] == all[0]?["tools"] && $0?["messages"]?.items?.first == all[0]?["messages"]?.items?.first })
        #expect(!Tools.offered(Caps(), { $0.usual }, temporary: true).contains { $0.name == NearTool.name })
    }

    /// Red while only the words of the description kept a model from using it for the flight of a friend.
    @Test func whatIsNotTheUserIsAnsweredWithoutAQuestion() async throws {
        for who in ["no", "", "VX 482"] {
            let s = try StandIn(.call(NearTool.name, "{\"to\":\"Bern\",\"user_on_way\":\"\(who)\"}"), .words("I cannot keep checking it.")), (a, c) = try saved(s), g = Given()
            a.position = context(g).0.position; a.near.phone = g.phone
            c.submit("Tell me when Tom's flight is in Bern"); await c.wait()
            let step = try #require(c.entries.last?.steps.first)
            #expect(g.list.isEmpty && g.asked == 0 && step.decision == nil && step.state == .done && !step.receipted, "\(who)")
            #expect(s.chats.last.map { $0.body.contains("cannot follow a flight, a train or a person") && $0.body.contains("Timetable") } == true)
        }
        #expect(NearTool.tool.description.contains("Timetable"))
        #expect(NearTool.theirs("Yes") && !NearTool.theirs("no"))
    }
}
