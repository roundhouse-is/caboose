import BackgroundTasks
import SwiftData
import UIKit

/// How far one chat was sent: the time of its last message in milliseconds, how many Mem holds, and when. `at` is 0 when nothing was sent.
/// `space` is where the chat is in Mem. It is nil while nothing has gone out.
nonisolated struct MemCursor: Codable, Equatable { var upTo: Int, count = 0, at = 0, space: String? }

/// Ids, counts and times, and never a title or a word of a chat.
nonisolated struct MemSyncState: Codable, Equatable {
    /// When sync was turned on. A chat without a message since then is left alone.
    var since = 0
    /// The address that the cursors belong to.
    var server = ""
    var cursors: [String: MemCursor] = [:]
    /// Chats that the user keeps out of Mem.
    var skip: Set<String> = []
    /// Chats that began while Mem did not answer. They use the memory of this iPhone for good.
    var offline: Set<String> = []
    /// Chats that Mem refused, and when to try them again.
    var retry: [String: Int] = [:]
    var lastAt = 0, lastChats = 0, error = ""

    /// Another address may be another Mem, so every chat is sent in full again. Mem skips what it has.
    mutating func move(_ to: String) { if to != server { server = to; cursors = [:]; retry = [:] } }
    mutating func only(_ ids: Set<String>) { cursors = cursors.filter { ids.contains($0.key) }; retry = retry.filter { ids.contains($0.key) }; offline.formIntersection(ids) }
}

/// The rules of sending chats, without network, clock or storage.
nonisolated enum MemPlan {
    static let quiet = 10 * 60_000, again = 60 * 60_000
    private static let mostLines = 128, mostLetters = 400_000
    struct Head: Equatable { var id: String, last: Int }

    static func thread(_ chat: String) -> String { "caboose-\(chat)" }
    /// When this chat may be sent, or nil when it has nothing to send.
    private static func due(_ h: Head, _ s: MemSyncState) -> Int? {
        s.since == 0 || s.skip.contains(h.id) || h.last < s.since || h.last <= s.cursors[h.id]?.upTo ?? 0 ? nil : max(h.last + quiet, s.retry[h.id] ?? 0)
    }
    static func due(_ all: [Head], _ s: MemSyncState, now: Int) -> [Head] { all.filter { due($0, s).map { $0 <= now } == true } }
    /// When the next chat is due. Nil when none waits.
    static func next(_ all: [Head], _ s: MemSyncState) -> Int? { all.compactMap { due($0, s) }.min() }

    static func line(_ role: Turn.Role, _ words: String, at: Int) -> MemLine? {
        let t = words.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? nil : MemLine(role: role.rawValue, content: t, at: at, external: "caboose-\(at)-\(Meanings.mark(role.rawValue + t).prefix(12))")
    }
    static func parts(_ all: [MemLine]) -> [[MemLine]] {
        var out: [[MemLine]] = [], size = 0
        for l in all {
            if out.isEmpty || out[out.count - 1].count == mostLines || size + l.content.count > mostLetters { out.append([]); size = 0 }
            out[out.count - 1].append(l); size += l.content.count
        }
        return out
    }
}

extension Entry {
    /// What was said, for Mem. Steps, cards, documents, faults, the text of files and pictures stay on the phone.
    var memLine: MemLine? {
        guard role != .system, kind == .text || kind == .picture else { return nil }
        let names = files.map { "\n[attached: \($0.name)]" }.joined(), words = LiveLook.shown(text).trimmingCharacters(in: .whitespacesAndNewlines) + names
        return MemPlan.line(role, kind == .picture ? "[image] \(words)" : words.isEmpty && (file != nil || gone) ? Prompt.photoPlaceholder : words, at: created.milliseconds)
    }
}

/// One run over the chats that are due. `allowed` is asked before every request, so that switching off stops a run.
struct MemPass {
    var heads: () -> [MemPlan.Head]
    /// All chats that are kept. What is noted of any other is dropped.
    var all: () -> Set<String>
    /// The title and the lines of a chat that is still there.
    var chat: (String) -> (title: String, lines: [MemLine])?
    var state: () -> MemSyncState, change: ((inout MemSyncState) -> Void) -> Void
    var server: String
    var send: (MemPush) async throws -> Int
    var allowed: () -> Bool
    var now: () -> Int = { Date.now.milliseconds }
    /// The space for a chat that is not in Mem yet, and whether Mem says that a space is gone.
    var space: () -> String = { "" }, gone: (String) async -> Bool = { _ in false }

    func run() async {
        let kept = all()
        change { $0.move(server); $0.only(kept) }
        var sent = 0, error = ""
        for h in MemPlan.due(heads(), state(), now: now()) where allowed() && !Task.isCancelled {
            do { if try await one(h) { sent += 1 } } catch let e as MemFault {
                error = e.words
                if e.kind != .failed { break }
                change { $0.retry[h.id] = now() + MemPlan.again }
            } catch { break }
        }
        change { $0.error = error; if sent > 0 { $0.lastAt = now(); $0.lastChats = sent } }
    }
    private func may(_ id: String) -> Bool { allowed() && !Task.isCancelled && !state().skip.contains(id) }
    private func mark(_ id: String, _ c: MemCursor) { change { $0.cursors[id] = c; $0.retry[id] = nil } }

    private func one(_ h: MemPlan.Head) async throws -> Bool {
        guard let all = chat(h.id) else { return false }
        // A chat stays in the space it first went to, whatever is chosen later, so that none is spread over two. It starts again only when
        // that space is gone.
        var had = state().cursors[h.id]
        if let s = had?.space, !s.isEmpty, await gone(s) { had = nil }
        let fresh = all.lines.filter { $0.at > had?.upTo ?? 0 }
        guard !fresh.isEmpty else { mark(h.id, MemCursor(upTo: h.last, count: had?.count ?? 0, at: had?.at ?? 0, space: had?.space)); return false }
        let home = had?.space ?? space(), thread = MemPlan.thread(h.id)
        if let had, had.at > 0 {
            do {
                var count = had.count
                for p in MemPlan.parts(fresh) {
                    guard may(h.id) else { return false }
                    count = try await send(MemPush(thread: thread, title: all.title, lines: p, expected: count, space: home))
                }
                mark(h.id, MemCursor(upTo: h.last, count: count, at: now(), space: home))
                return true
            } catch let e as MemFault where e.kind == .failed {
                // The chat was deleted or changed in Mem. Sending all of it repairs that and adds nothing twice.
            }
        }
        var count = 0, taken = false
        for p in MemPlan.parts(all.lines) {
            guard may(h.id) else { return false }
            // Noted before the first part goes out: a run that stops half way, or whose answer is lost, goes on in the same space.
            if had?.space == nil, !taken { change { $0.cursors[h.id] = MemCursor(upTo: had?.upTo ?? 0, space: home) } }
            do { count = try await send(MemPush(thread: thread, title: all.title, lines: p, expected: nil, space: home)) } catch {
                // Nothing of this chat is there, so it may still go to another space.
                if !taken, had?.space == nil, (error as? MemFault)?.lost == false { change { $0.cursors[h.id] = had } }
                throw error
            }
            taken = true
        }
        mark(h.id, MemCursor(upTo: h.last, count: count, at: now(), space: home))
        return true
    }
}

/// Sends chats that have gone quiet. No answer waits for it, and with the switch off nothing is planned.
@Observable final class MemSync: Woken {
    private let app: AppModel
    private unowned let mem: Mem
    private(set) var state: MemSyncState
    @ObservationIgnored private var timer: Task<Void, Never>?
    @ObservationIgnored private var work: Task<Void, Never>?
    nonisolated static let wake = "\(Bundle.main.bundleIdentifier ?? "").mem"
    /// A Mem that is away is asked again after this many seconds, not at every change.
    private static let away: TimeInterval = 900

    init(_ app: AppModel, _ mem: Mem) { self.app = app; self.mem = mem; state = app.kept("memSync") ?? MemSyncState() }
    private func change(_ f: (inout MemSyncState) -> Void) {
        var s = state
        f(&s)
        if s != state { state = s; app.keep(s, "memSync") }
    }

    /// Mem or sync was turned on. Chats from before are not sent unless they go on.
    func fromNow() { change { $0.since = Date.now.milliseconds; $0.error = "" } }
    func forget() { change { let skip = $0.skip; $0 = MemSyncState(); $0.skip = skip } }
    func turn(_ on: Bool) { app.settings.mem.sync = on; if on { fromNow() }; plan() }
    private func id(_ c: Chat) -> String { c.id.uuidString.lowercased() }
    func skips(_ c: Chat) -> Bool { state.skip.contains(id(c)) }
    func skip(_ c: Chat, _ on: Bool) { let id = id(c); change { if on { $0.skip.insert(id) } else { $0.skip.remove(id) } }; plan() }
    /// This chat began while Mem did not answer.
    func offline(_ c: Chat) -> Bool { state.offline.contains(id(c)) }
    func offline(now c: Chat) { let id = id(c); change { $0.offline.insert(id) } }
    var skipped: Set<String> { get { state.skip } set { change { $0.skip = newValue } } }

    private func heads() -> [MemPlan.Head] {
        let since = Date(milliseconds: state.since), context = app.store.context
        let runs = Set((try? context.fetch(FetchDescriptor<AutomationRun>()))?.compactMap(\.chat) ?? [])
        // A scheduled run is stored as a chat too, and is no conversation of the user.
        return ((try? context.fetch(FetchDescriptor<Chat>(predicate: #Predicate { $0.changed >= since }))) ?? []).filter { !$0.scheduled && !runs.contains($0.id) }.compactMap { c in
            c.entries.map(\.created.milliseconds).max().map { MemPlan.Head(id: id(c), last: $0) }
        }
    }
    /// Waits for the next chat that goes quiet, also when Caboose is left by then.
    func plan() {
        timer?.cancel(); timer = nil
        guard app.settings.mem.syncs, state.since > 0, let at = MemPlan.next(heads(), state) else { return BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.wake) }
        let when = Date(milliseconds: at), r = BGProcessingTaskRequest(identifier: Self.wake)
        r.requiresNetworkConnectivity = true; r.earliestBeginDate = when
        try? BGTaskScheduler.shared.submit(r)
        timer = Task { [weak self] in
            let wait = max(when.timeIntervalSinceNow, self?.state.error.isEmpty == false ? Self.away : 0)
            if wait > 0 { guard (try? await Task.sleep(for: .seconds(wait))) != nil else { return } }
            await self?.run()
        }
    }
    /// Sends what is due now.
    func run() async {
        if let work { return await work.value }
        let t = Task { await pass() }
        work = t
        await t.value
        work = nil
        plan()
    }
    private func pass() async {
        guard app.settings.mem.syncs, !MemPlan.due(heads(), state, now: Date.now.milliseconds).isEmpty else { return }
        let grace = UIApplication.shared.beginBackgroundTask { self.work?.cancel() }
        defer { UIApplication.shared.endBackgroundTask(grace) }
        let client = mem.client, app = app, url = client.url
        // Asked once for each run, and only when a chat is in a space or goes to one.
        var asked = false
        func gone(_ space: String) async -> Bool {
            if !asked { asked = true; await mem.settle() }
            if case .known(let all) = mem.spaces { return !all.contains { $0.called(space) } }
            return false
        }
        if !client.space.isEmpty { _ = await gone(client.space) }
        await MemPass(
            heads: heads, all: { Set((try? app.store.context.fetch(FetchDescriptor<Chat>()))?.map { $0.id.uuidString.lowercased() } ?? []) },
            chat: { ref in app.store.chat(ref).map { ($0.title, $0.ordered.compactMap(\.memLine)) } },
            state: { self.state }, change: { self.change($0) }, server: url,
            send: { try await client.importChat($0) },
            allowed: { app.settings.mem.syncs && app.settings.mem.url == url },
            space: { app.settings.mem.space }, gone: gone).run()
    }

    func serve() async { await run() }
    func timeUp() { work?.cancel() }

    /// How it stands, for the page. `now` decides whether the day is named.
    static func words(_ s: MemSyncState, now: Date = .now, _ zone: TimeZone = .current) -> String {
        if !s.error.isEmpty { return "Last sync failed. \(s.error) It tries again later." }
        guard s.lastAt > 0 else { return "Nothing synced yet." }
        return "Last sync \(time(s.lastAt, now, zone)) \u{b7} \(s.lastChats) \(s.lastChats == 1 ? "chat" : "chats")"
    }
    static func time(_ at: Int, _ now: Date, _ zone: TimeZone) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let d = Date(milliseconds: at), f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX"); f.timeZone = zone; f.dateFormat = calendar.isDate(d, inSameDayAs: now) ? "HH:mm" : "d MMM HH:mm"
        return f.string(from: d)
    }
    func at(_ c: Chat) -> Int { state.cursors[id(c)]?.at ?? 0 }
}
