import Foundation

/// What stopped the look of a folder, kept with it until a look goes through. `who` is the mailbox that wants a sign-in, and `boxes` are
/// those that did not answer at any of the tries, by their ids. `first` and `last` are the times of the first and the newest try with this fault. `tries` counts those at least `apart`, the newest of them at `counted`.
nonisolated struct LookStop: Codable, Equatable, Sendable {
    /// `service`: the service that stands in for a server ended the sign-in.
    static let signIn = "sign_in", service = "service", key = "key", server = "server", mail = "mail", other = "other", offline = "offline"
    var why: String, who = "", tries = 0, first: Date, last: Date
    var counted: Date?
    var boxes: [String]?

    private static let most = 3, day = 86_400.0, apart = 3 * 3600.0
    /// Caboose cannot help itself: a sign-in or a key is wanted, or three tries over at least a day came to nothing.
    var needs: Bool { [Self.signIn, Self.service, Self.key].contains(why) || tries >= Self.most && last.timeIntervalSince(first) >= Self.day }
    /// It was kept from the mailbox, so only a look at the mailbox ends it.
    var ofMail: Bool { Self.ofMail(why) }
    /// What stopped this folder stops all that need the server.
    var ofServer: Bool { Self.ofServer(why) }
    static func ofMail(_ why: String) -> Bool { why == signIn || why == mail || why == offline }
    static func ofServer(_ why: String) -> Bool { why == service || why == key || why == server }
    /// One of `others` did not answer here too. True as well when it is not known which did not.
    func meets(_ others: [String]) -> Bool { let own = boxes ?? []; return own.isEmpty || others.isEmpty || own.contains { others.contains($0) } }
    /// For the row of the folder.
    var shown: FolderStop { FolderStop(why: why, who: who, since: Day(first, .current).iso, needs: needs, boxes: boxes.map { $0.map { FolderBox(id: $0, name: "") } }, first: Int64(first.timeIntervalSince1970)) }

    /// `was` after one more try that `why` stopped. A phone without a network tried nothing, so that neither counts nor hides what was known.
    /// Another fault, other mailboxes, or a clock that was set back, begins a new count. Two tries right after a week with the phone off are one.
    static func after(_ was: LookStop?, _ why: String, _ who: String, _ now: Date, _ boxes: [String] = []) -> LookStop {
        let old = was.flatMap { $0.tries > 0 ? $0 : nil }
        if why == offline { return old ?? LookStop(why: offline, first: now, last: now) }
        guard var s = old, s.why == why, s.who == who, now >= s.last, s.meets(boxes) else { return LookStop(why: why, who: who, tries: 1, first: now, last: now, counted: now, boxes: boxes.isEmpty ? nil : boxes) }
        s.last = now
        if !boxes.isEmpty { s.boxes = s.boxes.map { $0.filter(boxes.contains) } ?? boxes }
        if now.timeIntervalSince(s.counted ?? s.first) >= apart { s.tries += 1; s.counted = now }
        return s
    }

    /// What kept the server from reading, from the fault `e`. Its own words are on the page of the folder.
    static func ofServer(_ e: Error, network: Bool) -> String {
        guard let s = e as? ServerError else { return e is URLError ? network ? server : offline : other }
        if s.service == .signedOut { return service }
        if s.kind != .refused { return network ? server : offline }
        return s.code == 401 ? key : s.code >= 500 ? server : other
    }
}

/// What the row of a folder says of its `LookStop`. `since` is the day of `first` as 2026-12-25, and `needs` is true when only the person can
/// help. `boxes` are the mailboxes that want a sign-in, or for a fault of the mail those that do not answer, and none when the person has only one.
nonisolated struct FolderStop: Codable, Equatable, Sendable {
    var why: String, who: String, since: String, needs: Bool
    var boxes: [FolderBox]? = nil
    var first: Int64? = nil
    /// A fault of a mailbox or the server, not of one folder.
    var shared: Bool { why != LookStop.other && why != LookStop.offline }
    var ofMail: Bool { LookStop.ofMail(why) }
    var ofServer: Bool { LookStop.ofServer(why) }

    /// `kept` with how the mailboxes are now: `out` are those that want a sign-in, and `all` every one by its name.
    static func now(_ kept: FolderStop?, _ out: [FolderBox], _ all: [FolderBox] = []) -> FolderStop? {
        // What the server wants is said too, with the mailboxes beside it.
        if !out.isEmpty, var s = kept, s.ofServer { s.boxes = out; return s }
        if let b = out.first { return FolderStop(why: LookStop.signIn, who: b.name, since: kept?.since ?? "", needs: true, boxes: out, first: kept?.first) }
        if var s = kept, s.why == LookStop.mail, let own = s.boxes, !own.isEmpty {
            let left = all.filter { b in own.contains { $0.id == b.id } }
            // One that was taken away is asked for no more.
            s.needs = s.needs && !left.isEmpty; s.boxes = all.count > 1 ? left : nil
            return s
        }
        guard var s = kept, s.why == LookStop.signIn else { return kept }
        // Signed in since. The look that follows ends it.
        s.why = LookStop.mail; s.who = ""; s.needs = false
        return s
    }
}

/// Lets `run` begin at most once in `gap` seconds. All that is asked meanwhile is one more run after that, so a network that comes and goes costs little.
@MainActor final class OnceIn {
    private let gap: Double, now: () -> Date, rest: @MainActor (Double) async -> Void, run: @MainActor (_ back: Bool) async -> Void
    private var waits: Bool?, began: Date?, newest: Task<Void, Never>?
    init(_ gap: Double, now: @escaping () -> Date = { .now }, rest: @escaping @MainActor (Double) async -> Void = { try? await Task.sleep(for: .seconds($0)) }, run: @escaping @MainActor (_ back: Bool) async -> Void) {
        self.gap = gap; self.now = now; self.rest = rest; self.run = run
    }

    @discardableResult func ask(back: Bool) -> Task<Void, Never>? {
        // One that waits already takes this along.
        if let w = waits { waits = w || back; return newest }
        waits = back
        let before = newest
        newest = Task {
            await before?.value
            if let began, case let left = min(gap, gap - now().timeIntervalSince(began)), left > 0 { await rest(left) }
            began = now()
            let back = waits == true
            waits = nil
            await run(back)
        }
        return newest
    }
}
