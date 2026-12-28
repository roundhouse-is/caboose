import CoreLocation
import Foundation
import UserNotifications

/// What iOS allows for the notices of Caboose.
nonisolated struct NoticeSettings: Equatable, Sendable {
    var status: UNAuthorizationStatus, previews: UNShowPreviewsSetting
    var may: Bool { status == .authorized }
}

/// The notices of Caboose as iOS keeps them. Every part of the app reaches them through `Notices.center`, and the app that holds the unit
/// tests puts one there that keeps them in memory, so that no test waits for iOS.
protocol NoticeCenter: AnyObject {
    /// Nil when iOS did not say in time.
    func settings() async -> NoticeSettings?
    /// The question of iOS, which it shows once.
    func ask() async
    /// False when iOS did not take it, or not in time.
    func add(_ r: UNNotificationRequest) async -> Bool
    /// What waits for its time. Nil when iOS did not say in time.
    func pending() async -> [UNNotificationRequest]?
    /// The names of the notices that are shown. Nil when iOS did not say in time.
    func shown() async -> [String]?
    func drop(pending: [String])
    func drop(shown: [String])
    func dropAllPending()
    func dropAllShown()
    func set(_ kinds: Set<UNNotificationCategory>)
    func setBadge(_ count: Int)
}

enum Notices {
    static var center: any NoticeCenter = PhoneNotices()
}

/// The notification center of iOS. Its service can stall: on the simulator of a GitHub Mac it answered after 76 to 105 s or not within the
/// 180 s of a test, and a removal, which answers nothing, held the main thread for as long. So every call leaves from a queue of its own, in
/// the order of the calls, and an answer that has not come within `bound` counts as none.
final class PhoneNotices: NoticeCenter {
    /// A phone answers within a fraction of a second.
    nonisolated static let bound = 10.0
    /// The question is answered by a person.
    nonisolated static let question = 600.0
    private nonisolated let queue = DispatchQueue(label: "is.roundhouse.caboose.notices")
    private nonisolated static var center: UNUserNotificationCenter { .current() }

    func settings() async -> NoticeSettings? {
        await answer(nil) { give in Self.center.getNotificationSettings { give(NoticeSettings(status: $0.authorizationStatus, previews: $0.showPreviewsSetting)) } }
    }
    func ask() async {
        _ = await answer(false, within: Self.question) { give in Self.center.requestAuthorization(options: [.alert, .sound, .badge]) { ok, _ in give(ok) } }
    }
    func add(_ r: UNNotificationRequest) async -> Bool {
        nonisolated(unsafe) let r = r
        return await answer(false) { give in Self.center.add(r) { give($0 == nil) } }
    }
    func pending() async -> [UNNotificationRequest]? {
        await answer(nil) { give in Self.center.getPendingNotificationRequests { give(Handed($0)) } }?.value
    }
    func shown() async -> [String]? {
        await answer(nil) { give in Self.center.getDeliveredNotifications { give($0.map(\.request.identifier)) } }
    }
    func drop(pending ids: [String]) { if !ids.isEmpty { queue.async { Self.center.removePendingNotificationRequests(withIdentifiers: ids) } } }
    func drop(shown ids: [String]) { if !ids.isEmpty { queue.async { Self.center.removeDeliveredNotifications(withIdentifiers: ids) } } }
    func dropAllPending() { queue.async { Self.center.removeAllPendingNotificationRequests() } }
    func dropAllShown() { queue.async { Self.center.removeAllDeliveredNotifications() } }
    func set(_ kinds: Set<UNNotificationCategory>) {
        nonisolated(unsafe) let kinds = kinds
        queue.async { Self.center.setNotificationCategories(kinds) }
    }
    func setBadge(_ count: Int) {
        queue.async { Self.center.setBadgeCount(count) { _ in } }
    }

    /// What `ask` gives, or `none` when it has not given it within `within` seconds. The clock runs apart from the queue, which a call that
    /// stalls holds up.
    private nonisolated func answer<T: Sendable>(_ none: T, within: Double = bound, _ ask: @escaping @Sendable (@escaping @Sendable (T) -> Void) -> Void) async -> T {
        await withCheckedContinuation { c in
            let once = Once(c)
            DispatchQueue.global().asyncAfter(deadline: .now() + within) { once.give(none) }
            queue.async { ask { once.give($0) } }
        }
    }
}

/// What iOS gives, which it does not mark as safe to pass on, and which nobody changes.
private nonisolated struct Handed<T>: @unchecked Sendable {
    let value: T
    init(_ value: T) { self.value = value }
}

/// The first of two answers.
private nonisolated final class Once<T: Sendable>: @unchecked Sendable {
    private let lock = NSLock()
    private var waiting: CheckedContinuation<T, Never>?
    init(_ c: CheckedContinuation<T, Never>) { waiting = c }
    func give(_ v: T) { lock.withLock { defer { waiting = nil }; return waiting }?.resume(returning: v) }
}

#if DEBUG
/// In memory, for the app that holds the unit tests. It allows notices and keeps what it is given.
final class KeptNotices: NoticeCenter {
    var allowed = NoticeSettings(status: .authorized, previews: .whenAuthenticated)
    /// Where the place alerts stay when the app ends, for a UI test. Nil keeps all in memory only.
    private let file: URL?
    /// A notice with a place, as plain values: iOS does not read back a request that it wrote.
    private struct Near: Codable { let id: String, words: [String: String], lat, lon, metres: Double }
    init(_ file: URL? = nil) {
        self.file = file
        waiting = (file.flatMap { try? Data(contentsOf: $0) }.flatMap { try? JSONDecoder().decode([Near].self, from: $0) } ?? []).map { n in
            let c = UNMutableNotificationContent(); c.userInfo = n.words
            let around = CLCircularRegion(center: .init(latitude: n.lat, longitude: n.lon), radius: n.metres, identifier: n.id)
            return UNNotificationRequest(identifier: n.id, content: c, trigger: UNLocationNotificationTrigger(region: around, repeats: false))
        }
    }
    private(set) var waiting: [UNNotificationRequest] {
        didSet {
            guard let file else { return }
            let near = waiting.compactMap { r in ((r.trigger as? UNLocationNotificationTrigger)?.region as? CLCircularRegion).map { Near(id: r.identifier, words: r.content.userInfo as? [String: String] ?? [:], lat: $0.center.latitude, lon: $0.center.longitude, metres: $0.radius) } }
            try? JSONEncoder().encode(near).write(to: file)
        }
    }
    private(set) var showing: [String] = [], kinds: Set<UNNotificationCategory> = [], badge = 0
    /// All that was shown at once, the newest last.
    private(set) var posted: [UNNotificationRequest] = []
    /// iOS shows what waits until `now`, whether Caboose runs or not. Gives what it showed.
    @discardableResult func ring(until now: Date) -> [UNNotificationRequest] {
        let due = waiting.compactMap { r in (r.trigger as? UNCalendarNotificationTrigger).flatMap { t in t.dateComponents.date ?? Calendar.current.date(from: t.dateComponents) }.map { (at: $0, r) } }.filter { $0.at <= now }.sorted { $0.at < $1.at }.map(\.1)
        waiting.removeAll { r in due.contains { $0 === r } }
        for r in due { showing.removeAll { $0 == r.identifier }; showing.append(r.identifier) }
        return due
    }

    func settings() async -> NoticeSettings? { allowed }
    func ask() async {}
    func add(_ r: UNNotificationRequest) async -> Bool {
        guard allowed.may else { return false }
        waiting.removeAll { $0.identifier == r.identifier }
        if r.trigger == nil { showing.removeAll { $0 == r.identifier }; showing.append(r.identifier); posted.append(r) } else { waiting.append(r) }
        return true
    }
    func pending() async -> [UNNotificationRequest]? { waiting }
    func shown() async -> [String]? { showing }
    func drop(pending ids: [String]) { waiting.removeAll { ids.contains($0.identifier) } }
    func drop(shown ids: [String]) { showing.removeAll { ids.contains($0) } }
    func dropAllPending() { waiting = [] }
    func dropAllShown() { showing = [] }
    func set(_ kinds: Set<UNNotificationCategory>) { self.kinds = kinds }
    func setBadge(_ count: Int) { self.badge = count }
}
#endif
