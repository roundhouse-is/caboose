import CoreLocation
import UserNotifications

/// One place that the person is told about once, on arrival.
nonisolated struct NearAlert: Identifiable, Equatable {
    /// `name` is how the person calls it, `address` what the lookup found for it.
    let id: UUID, name: String, address: String, spot: Spot, metres: Double, chat: UUID
    var full: String { address.isEmpty || address == name ? name : "\(name) (\(address))" }
}

/// What iOS does for it. The place alert is a notification with a place in the place of a time: iOS compares the position by itself, also when
/// Caboose is closed, and needs only the location permission for while the app is in use. A test puts its own here.
struct NearPhone {
    enum Location { case exact, approximate, none }
    nonisolated static let chat = "nearChat"
    private nonisolated static let name = "nearName", address = "nearAddress"

    var location: @MainActor () -> Location = {
        let m = CLLocationManager()
        guard [.authorizedWhenInUse, .authorizedAlways].contains(m.authorizationStatus) else { return .none }
        return m.accuracyAuthorization == .fullAccuracy ? .exact : .approximate
    }
    /// Nil when iOS did not say in time, which is no refusal.
    var mayNotify: @MainActor () async -> Bool? = { await Notices.center.settings()?.may }
    /// iOS shows its question once.
    var askToNotify: @MainActor () async -> Void = { await Bell.ask() }
    /// Nil when iOS did not say in time.
    var waiting: @MainActor () async -> [NearAlert]? = {
        await Notices.center.pending()?.compactMap { r in
            guard let at = (r.trigger as? UNLocationNotificationTrigger)?.region as? CLCircularRegion, let id = UUID(uuidString: r.identifier) else { return nil }
            let i = r.content.userInfo
            return NearAlert(id: id, name: i[name] as? String ?? PlaceText.point, address: i[address] as? String ?? "", spot: Spot(lat: at.center.latitude, lon: at.center.longitude), metres: at.radius, chat: (i[chat] as? String).flatMap(UUID.init) ?? UUID())
        }
    }
    var add: @MainActor (NearAlert) async throws -> Void = { a in
        let c = UNMutableNotificationContent()
        c.title = "You are close to \(a.name)"; c.body = "Within about \(PlaceText.length(a.metres)) in a straight line."; c.sound = .default
        c.userInfo = [chat: a.chat.uuidString, name: a.name, address: a.address]
        let around = CLCircularRegion(center: CLLocationCoordinate2D(latitude: a.spot.lat, longitude: a.spot.lon), radius: a.metres, identifier: a.id.uuidString)
        around.notifyOnEntry = true; around.notifyOnExit = false
        guard await Notices.center.add(UNNotificationRequest(identifier: a.id.uuidString, content: c, trigger: UNLocationNotificationTrigger(region: around, repeats: false))) else { throw NearAlerts.refused }
    }
    var remove: @MainActor ([UUID]) -> Void = { Notices.center.drop(pending: $0.map(\.uuidString)) }
}

/// The places that iOS watches for. iOS keeps them, so there is no second list that could say something else.
@Observable final class NearAlerts {
    /// iOS watches 20 places for one app, and nobody follows that many.
    static let most = 5
    static let refused = ToolFault("Not started. iOS did not take it. Try again.")
    static let unanswered = ToolFault("Not started. iOS did not answer. Try again.")
    private(set) var all: [NearAlert] = []
    /// Why iOS would not tell the person now, or nil.
    private(set) var held: String?
    /// Nil until iOS was asked, so that nothing is called over too early.
    private(set) var looked = false
    @ObservationIgnored var phone: NearPhone

    init(_ phone: NearPhone = NearPhone()) { self.phone = phone }

    func look() async {
        let now = await phone.waiting(), may = await phone.mayNotify()
        if let now { all = Self.sorted(now); looked = true }
        held = switch phone.location() {
        case .none: "iOS does not let Caboose use your location. Set Location to While Using the App."
        case .approximate: "iOS gives Caboose only the approximate location. Turn on Precise Location."
        case .exact: may != false ? nil : "iOS does not let Caboose show notifications. Allow them."
        }
    }
    private static func sorted(_ l: [NearAlert]) -> [NearAlert] { l.sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending } }
    func end(_ ids: [UUID]) { phone.remove(ids); all.removeAll { ids.contains($0.id) } }

    /// The one for the same place makes room for the new one. True when there was one.
    func add(_ a: NearAlert) async throws -> Bool {
        await look()
        let same = all.filter { PlaceText.distance($0.spot, a.spot) < 50 }
        guard all.count - same.count < Self.most else {
            throw ToolFault("Not started. \(Self.most) places are the most at one time: \(all.map(\.name).joined(separator: ", ")). End one first.")
        }
        try Task.checkCancellation()
        try await phone.add(a)
        end(same.map(\.id))
        // iOS took it. Only a list that it gives now can say otherwise.
        all = Self.sorted(all + [a])
        await look()
        guard all.contains(where: { $0.id == a.id }) else { throw Self.refused }
        return !same.isEmpty
    }
}

/// The tool. Its name, its words and the 300 m are those of Android.
enum NearTool {
    nonisolated static let name = "trip_follow"
    /// Whether it is the user who is on the way. The model says it, and the app answers for a flight or a friend: words in the description alone
    /// kept some models from using this for the user's own train as well.
    nonisolated static let ownWay = "user_on_way"
    /// Whether `said`, the value of `ownWay`, is a clear yes.
    nonisolated static func theirs(_ said: String) -> Bool { ["yes", "true"].contains(said.lowercased()) }
    /// The answer for what is not the user. The Android app has the same words.
    static let others = "Not started: this sees only where this phone is." + StepText.forModel("When the user is in it or on the way there themselves, also with others or to meet somebody, call this again now with user_on_way yes. Otherwise nothing can be started: this sees only where this phone is, so it cannot follow a flight, a train or a person that the user waits for. Use a tool of a connected service that follows it, when there is one. Without one search the web for its status and times now, tell the user what you found, say plainly that you cannot follow it live or tell them when it arrives, and offer a run in the Timetable that looks again later.")
    static let usual = 300.0
    /// Apple counts somebody as inside about 200 m behind the edge, so a smaller circle may never ring.
    static let least = 200.0
    static let farthest = 20_000.0
    /// Ends what the model reads once it is on: a model took this for the tracking of a friend's flight. The Android app has the same words.
    static let own = "It watches only where the user is, not a flight, a train or another person: never say that one of those is tracked."
    static let late = "It can come some minutes late, or miss a short stop."
    static let approximate = ToolFault("Not started. It needs the precise location. Turn on Precise Location in the Settings app under Caboose, Location.", settings: true)
    static let silent = ToolFault("Not started. iOS does not let Caboose show notifications. Allow them in the Settings app under Caboose, Notifications.", settings: true)

    static let tool = Tool(
        name: name, label: "Tell you when you are near", icon: "mappin.circle",
        description: "Follow the user's trip and tell them with a notification when they are close to a place. Only when the user asks to be told. It works with the screen off and ends by itself. It knows the straight distance, not streets or turns. It sees only where this phone is. When they want to be told or kept posted about a flight, a train or a person that they wait for, call it with user_on_way no before you answer: it says what is possible. Without a connected service nothing follows them live: give web times, offer a Timetable run.", usual: .ask,
        parameters: [("to", "Place, address or coordinates they are going to, or stop to end it. With more than one place, stop and its name, like stop Bern", true), (ownWay, "yes only when it is the user who comes close: also in the train, bus or car that they name, with others, or to meet somebody. no when it is somebody or something else, such as a friend, a child, a flight or a train, also when they come to the user", true), ("metres_n", "How close is close, in metres. 300 when left out", false)],
        ask: { question($0, allowed: true) }, settle: { a, c in
            // Nobody is asked about what cannot start.
            if ending(a.text("to")) == nil, !a.text("to").isEmpty, !theirs(a.text(ownWay)) { throw NothingToDo(message: others) }
            return Settled(arguments: a, question: question(a, allowed: c.position.allowed()))
        }
    ) { a, c in try await run(a.text("to"), Double(a.text("metres_n")), c) }

    /// Nil when `to` is a place, "" when all of them end.
    static func ending(_ to: String) -> String? {
        if ["stop", "end", "cancel"].contains(to.lowercased()) { return "" }
        return to.firstMatch(of: /(?i)^stop\s+(\w.*)$/).map { String($0.1) }
    }
    static func reach(_ metres: Double?) -> Double { min(max(metres.flatMap { $0.isFinite ? $0 : nil } ?? usual, least), farthest) }

    static func question(_ a: Arguments, allowed: Bool) -> String {
        let to = PlaceText.flat(a.text("to"), 80)
        if let e = ending(to) { return "Stop telling you about \(e.isEmpty ? "places" : e)" }
        return "Tell you once when you are close to \(to)\nWithin \(PlaceText.length(reach(Double(a.text("metres_n"))))) in a straight line, also when Caboose is closed. \(late)"
            + (allowed ? "" : "\niOS then asks for your location. Keep Precise on and pick \"Allow While Using App\", or this ends when you leave Caboose.")
    }

    static func run(_ to: String, _ metres: Double?, _ c: ToolContext) async throws -> String {
        if let e = ending(to) { return await stop(e, c) }
        guard !to.isEmpty else { throw ToolFault("Give to: the place the user is going to.") }
        // A trip can start indoors, where there is no position. Every other reason is one that iOS would not tell the person either.
        var here: Position.Got?
        try c.position.ready(voice: c.voice)
        do { here = try await c.position.now() } catch let f as ToolFault where f.errorDescription == WhereTool.none.errorDescription {}
        guard c.near.phone.location() == .exact else { throw approximate }
        var may = await c.near.phone.mayNotify()
        if may == false { await c.near.phone.askToNotify(); may = await c.near.phone.mayNotify() }
        if may == false { throw silent }
        let t = try await WhereTool.target(to, near: here?.at.spot, c.position), m = reach(metres)
        let a = NearAlert(id: UUID(), name: PlaceText.spot(to) == nil ? PlaceText.flat(to, 60) : PlaceText.point, address: t.name == PlaceText.point ? PlaceText.coords(t.spot) : t.name, spot: t.spot, metres: m, chat: c.chat)
        if let f = here?.at, here?.late == false, f.within <= 200, PlaceText.distance(f.spot, t.spot) <= m { return "Not started: the user is already within \(PlaceText.length(m)) of \(a.full)." }
        let again: Bool
        do { again = try await c.near.add(a) } catch let f as ToolFault where may == nil && f.errorDescription == NearAlerts.refused.errorDescription { throw NearAlerts.unanswered }
        c.alarm(a.id); c.acted()
        return "Active\(again ? ", in the place of the earlier one for it" : ""): iOS tells the user once when they come within \(PlaceText.length(m)) of \(a.full). It works with Caboose closed and ends by itself then. "
            + (metres.map { $0 < least } == true ? "\(PlaceText.length(least)) is the least that iOS is good for. " : "") + (here == nil ? "There is no position right now. If they are already there, nothing comes. " : "")
            + "\(late) Tell the user where it is, and that they can end it with End below or by asking. \(own)"
    }
    private static func stop(_ name: String, _ c: ToolContext) async -> String {
        let near = c.near
        await near.look()
        guard !near.all.isEmpty else { return "No trip was being followed." }
        let hit = name.isEmpty ? near.all : near.all.filter { $0.full.localizedStandardContains(name) }
        guard !hit.isEmpty else { return "Nothing ended. There is none for \"\(PlaceText.flat(name, 80))\". Active: \(near.all.map(\.name).joined(separator: ", "))." }
        near.end(hit.map(\.id))
        c.acted()
        return "Stopped. The user is not told about \(hit.map(\.name).joined(separator: ", ")) any more."
    }
}

extension Step {
    /// Whether it leaves a receipt below the answer. One that goes on after the answer does so also when nobody was asked.
    var receipted: Bool { decision != nil || events != nil || settings == true || tool == NearTool.name && state == .done && alarm != nil }
}
