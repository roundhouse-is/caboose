#if DEBUG
import Foundation

/// Computers inside of the app, for its pages while there is no line to a real one. All of it is invented. The words say what goes on, with a +
/// between them, see docs/reference/debug-flags.md. Nothing here goes by time: what happens at the computer happens when `yes` or `set` is
/// called. A word after `then:` goes on once the computer is connected.
@MainActor final class PretendComputers: ComputerMeeting, ComputerStandIn {
    nonisolated static let first = "pretend-1", second = "pretend-2"
    private nonisolated static let now: Int64 = 1_798_100_000
    private var going: Set<String>, then: Set<String>?
    private var folders = [ComputerFolder(folder: "f-1", name: "Photos 2026", files: 1204), ComputerFolder(folder: "f-2", name: "Holiday \u{202E}slides\n", files: 5000),
                           ComputerFolder(folder: "f-3", name: "Tax and insurance papers of the whole family", files: 38)]
    private var states = 0
    private var asked: AsyncStream<Void>.Continuation?
    private var changes: [AsyncStream<Void>.Continuation] = []

    /// Nil when the door is something else.
    nonisolated convenience init?(door: String?) {
        guard let door, door == "pretend" || door.hasPrefix("pretend:") else { return nil }
        self.init(String(door.dropFirst("pretend:".count)))
    }
    nonisolated init(_ words: String) {
        let parts = words.components(separatedBy: "then:")
        going = Self.words(parts[0]); then = parts.count > 1 ? Self.words(parts[1]) : nil
    }
    private nonisolated static func words(_ s: String) -> Set<String> { Set(s.split(separator: "+").map(String.init)) }

    var withCamera: Bool { going.contains("camera") }
    var camera: ComputerCamera.May? { going.contains("nocamera") ? .no : nil }
    /// The same id with the same key again is the same computer.
    var code: String { going.contains("othercode") ? "https://caboose.example/menu" : "https://caboose.example/connect#v=1&host=\(going.contains("second") ? Self.second : Self.first)" }

    func set(_ words: String) { going = Self.words(words); turned() }
    private var turn = 0
    private func turned() {
        states = 0; turn += 1
        let all = changes
        changes = []
        all.forEach { $0.yield(); $0.finish() }
    }

    /// Ends when it is told to, or when the one that waits is cancelled.
    private func wait(_ keep: (AsyncStream<Void>.Continuation) -> Void) async throws {
        let (stream, go) = AsyncStream.makeStream(of: Void.self)
        keep(go)
        for await _ in stream { return }
        try Task.checkCancellation()
    }

    @MainActor func meet(_ code: String) async throws -> ComputerMet {
        let not: KeyValuePairs<String, NotConnected> = ["used": .usedByAnother, "over": .codeOver, "nobody": .noSuchComputer, "tries": .tooManyTries, "failed": .other]
        if let why = not.first(where: { going.contains($0.key) })?.value { return .not(why) }
        if going.contains("clock") { throw ComputerNotVerified() }
        if going.contains("early") { throw URLError(.networkConnectionLost) }
        if going.contains("asking") { try await wait { changes.append($0) } }
        let id = code.hasSuffix(Self.second) ? Self.second : Self.first
        let (stream, go) = AsyncStream.makeStream(of: Void.self)
        asked = go
        return .met(.init(id: id, key: RequestId.new(), name: name(id), words: ["maple", "river", "lantern"], computerKey: going.contains("otherkey") ? "key-of-a-stranger" : "key-of-\(id)") {
            for await _ in stream { return try await self.said(id) }
            throw CancellationError()
        })
    }
    private func said(_ id: ComputerId) throws -> ComputerHello {
        if going.contains("lost") { throw URLError(.networkConnectionLost) }
        if going.contains("notin") { throw ComputerRevoked() }
        let hello = hello(id, going.contains("no") ? .unknown : .in)
        if hello.standing == .in, let next = then { going = next; then = nil; states = 0 }
        return hello
    }

    /// Somebody at the computer says yes to the words.
    func yes() { asked?.yield() }

    private func name(_ id: ComputerId) -> String? { id == Self.second && going.contains("named") ? "Studio" : nil }
    private func hello(_ id: ComputerId, _ standing: ComputerStanding) -> ComputerHello {
        let speaks: ComputerVersions = going.contains("old") ? .init(oldest: 0, newest: 0) : going.contains("new") ? .init(oldest: 9, newest: 9) : .init(oldest: 1, newest: 3)
        return ComputerHello(contract: speaks, app: "0.4.0", computer: going.contains("stranger") ? "somebody-else" : id, name: name(id), language: "en", standing: standing, can: ["folders", "jobs"])
    }

    nonisolated func line(_ id: ComputerId) -> any ComputerLine { Line(all: self, id: id, seen: Seen()) }

    private struct Line: ComputerLine, ComputerFolderNews {
        let all: PretendComputers, id: ComputerId
        func hello() async throws -> ComputerHello? { try await all.greet(id, seen) }
        func state(_ contract: Int) async throws -> ComputerState? { try await all.state(id) }
        func call(_ contract: Int, _ call: ComputerCall, id: String) async throws -> ComputerCallResult? { try await all.answer(call) }
        func away() async throws -> [ComputerId: SharedFolder.Gone] { await all.gone }
        func live(_ contract: Int, after: Int, heard: @escaping @MainActor (ComputerLive) async throws -> Void) async throws { try await all.live(id, seen, heard) }
        func changed() async throws { try await all.change(seen) }
        let seen: Seen
    }
    /// What was set when a line was asked last, so that nothing set since then is missed.
    private final class Seen { var turn: Int?; nonisolated init() {} }
    private func live(_ id: ComputerId, _ seen: Seen, _ heard: @MainActor (ComputerLive) async throws -> Void) async throws {
        while true {
            guard let hello = try await greet(id, seen) else { return }
            guard hello.standing == .in else { return try await heard(.standing(hello.standing)) }
            try await heard(.state(state(id)))
            try await change(seen)
        }
    }
    private func change(_ seen: Seen) async throws {
        let was = seen.turn ?? turn
        while turn == was { try await wait { changes.append($0) } }
        seen.turn = turn
    }

    private func here() throws { if going.contains("clock") { throw ComputerNotVerified() }; if going.contains("revoked") { throw ComputerRevoked() }; if going.contains("full") { throw ComputerTooMuch() }; if going.contains("off") || going.contains("away") && states > 0 { throw URLError(.cannotConnectToHost) } }
    private var hour: Int { Int(Date().timeIntervalSince1970) / 3600 * 3600 }
    private var gone: [ComputerId: SharedFolder.Gone] { going.contains("folderaway") ? ["f-2": .init(since: hour - 3600)] : [:] }

    private func greet(_ id: ComputerId, _ seen: Seen) async throws -> ComputerHello? {
        seen.turn = turn
        if going.contains("quiet") { try await wait { changes.append($0) } }
        try here()
        return going.contains("garbled") ? nil : hello(id, going.contains("removed") ? .removed(.init(until: Int64(hour + 6 * 24 * 3600))) : going.contains("unknown") ? .unknown : .in)
    }

    private func state(_ id: ComputerId) throws -> ComputerState {
        try here()
        states += 1
        let none = going.contains("empty")
        return ComputerState(
            news: 1, computer: .init(name: name(id), system: id == Self.second ? .linux : .mac, paused: going.contains("paused") ? .init(until: Int64(hour + 7200)) : nil),
            you: .init(name: "Phone", may: .ownThings(.init(fetch: false)), leaves: nil, paused: false),
            others: going.contains("others") ? [.init(name: "Anna", fetch: false), .init(name: "Ben", fetch: false)] : [],
            ai: .init(state: .notTurnedOn, room: 0, answers: .nobody, photos: .nobody, voice: .nobody, aloud: .nobody, pictures: .nobody),
            can: ["folders", "jobs"], services: [], folders: none ? [] : folders, ownFolder: .init(things: none ? 0 : 12, bytes: none ? 0 : 48_000_000, largest: nil, short: false), works: [], asks: [])
    }

    private func answer(_ call: ComputerCall) throws -> ComputerCallResult {
        try here()
        func fault(_ why: ComputerWhy, _ seconds: Int? = nil) -> ComputerCallResult { .fault(.init(why: why, seconds: seconds, until: nil)) }
        if going.contains("later"), call != .disconnect { return fault(.busy, 240) }
        switch call {
        case .disconnect:
            if going.contains("deaf") { throw URLError(.timedOut) }
            return .done
        case .addFolder: return .atTheComputer
        case .removeFolder(let r): folders.removeAll { $0.folder == r.folder }; return .done
        case .list(let l):
            if going.contains("notallowed") || going.contains("moved") && !l.path.isEmpty { return fault(.notFound) }
            // The word for it is not in the types yet, and one that they do not know is read as this.
            if gone[l.folder] != nil { return fault(.failed) }
            return page(l)
        default: return fault(.callNotKnown)
        }
    }

    private func page(_ list: ComputerList) -> ComputerCallResult {
        let at = list.path.isEmpty ? "" : list.path + "/"
        func item(_ name: String, _ files: Int?, _ bytes: Int64) -> ComputerItem { .init(name: name, path: at + name, files: files, bytes: bytes, changed: Self.now) }
        let all: [ComputerItem]
        if list.folder == "own", going.contains("empty") { all = [] }
        else if list.path.isEmpty {
            all = [item("Lake in summer", 212, 900_000_000), item("Old scans", 0, 0), item("Beach at sunset.jpg", nil, 3_400_000),
                   item("A letter to the insurance about the broken window in the kitchen.pdf", nil, 182_000), item("Notes.txt", nil, 900)]
        } else if list.path.hasSuffix("Old scans") { all = [] } else { all = (1...60).map { item("Picture \($0).jpg", nil, 2_000_000 + Int64($0)) } }
        let fits = all.filter { list.find.map($0.name.localizedCaseInsensitiveContains) ?? true }, from = list.after.flatMap(Int.init) ?? 0
        return .page(.init(items: Array(fits.dropFirst(from).prefix(50)), more: from + 50 < fits.count ? "\(from + 50)" : nil))
    }
}
#endif
