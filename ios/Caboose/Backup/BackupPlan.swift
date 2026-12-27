import Foundation

/// What this iPhone remembers about its backups. The file is in the folder of the app, which no backup of the iPhone has and no backup of Caboose.
nonisolated struct BackupState: Codable, Equatable {
    enum Place: String, Codable { case folder, drive }
    struct Last: Codable, Equatable { var at: Date, size: Int, counts: String, to: String }

    var place: Place?
    /// The leave of iOS to write into the chosen folder, and the name of it.
    var bookmark: Data?, folder = ""
    var weekly = true, locked = true, pictures = true
    var last: Last?
    /// When there was a place and all that it needs. A backup from before that does not count.
    var since: Date?
    /// When the first automatic backup since the last good one failed, and why the last one did.
    var failed: Date?, fault = ""
    /// The notice about it was shown.
    var told = false
    /// Not before this time, after a fault.
    var again: Date?
    /// A random name, written on the files in the Drive, so that one phone never deletes those of another.
    var phone = String(UUID().uuidString.lowercased().prefix(12))
    /// The files in the folder that this iPhone wrote.
    var mine: Set<String> = []
    var upload: DriveUpload?

    init() {}
    /// A field that an older version did not write has its usual value. Without this one new field would lose the place.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self), usual = BackupState()
        func read<T: Decodable>(_ key: CodingKeys, _ other: T) -> T { (try? c.decodeIfPresent(T.self, forKey: key)) ?? other }
        place = read(.place, usual.place); bookmark = read(.bookmark, usual.bookmark); folder = read(.folder, usual.folder)
        weekly = read(.weekly, usual.weekly); locked = read(.locked, usual.locked); pictures = read(.pictures, usual.pictures)
        last = read(.last, usual.last); since = read(.since, usual.since); failed = read(.failed, usual.failed); fault = read(.fault, usual.fault)
        told = read(.told, usual.told); again = read(.again, usual.again); phone = read(.phone, usual.phone); mine = read(.mine, usual.mine); upload = read(.upload, usual.upload)
    }

    /// The next backup is the first one for a new place or a new passphrase, and an old fault says nothing about it.
    mutating func anew(_ now: Date) { since = now; failed = nil; fault = ""; told = false; again = nil }
    mutating func saved(_ l: Last) {
        last = l; failed = nil; fault = ""; told = false; again = nil
        // A clock that went back would otherwise leave this one out.
        since = since.map { min($0, l.at) }
    }
}

/// When a backup is made by itself, and what is said about it.
nonisolated struct BackupPlan {
    static let hour: TimeInterval = 3_600, day = 24 * hour, week = 7 * day, keep = 3
    /// What only a locked backup holds.
    static let open = "Folders with their mails, bills, shopping, parcels, private notes about people and places that are not for you."
    static let when = "On Wi-Fi, while the iPhone is charging and not in use."

    let state: BackupState
    /// There is a passphrase in the Keychain.
    let keyed: Bool, now: Date

    /// A locked backup is never written without its passphrase, so there is nothing to make until there is one.
    var needsKey: Bool { state.locked && !keyed }
    /// One that worked before is still tried without its passphrase, so that the person is told that it fails.
    var runs: Bool { state.place != nil && state.weekly && !(needsKey && state.last == nil) }
    private var good: Date? { state.last.flatMap { l in state.since.flatMap { l.at >= $0 && l.at <= now ? l.at : nil } } }
    /// When the next one should be made.
    var due: Date? { runs ? good.map { $0 + Self.week } ?? min(state.since ?? now, now) : nil }
    var next: Date? { due.map { max($0, state.again ?? $0) } }
    /// In the open app only the first one and one that iOS has left out for two days.
    func isTime(open: Bool) -> Bool {
        guard let due, let next, next <= now else { return false }
        return !open || good == nil || due + 2 * Self.day <= now
    }
    /// Why it fails is the better thing to say.
    var late: Bool { state.failed == nil && due.map { $0 + Self.week <= now } == true }
    var fails: Bool { state.failed != nil && state.place != nil && state.weekly }

    /// Which files of a folder go once `new` is there: those that this iPhone wrote, past the newest three. Another phone may keep its own there.
    static func old(_ there: [String], _ mine: Set<String>, new: String) -> [String] {
        Array(there.filter { mine.contains($0) && $0 != new }.sorted(by: >).dropFirst(keep - 1))
    }

    // MARK: Words

    enum Stage: Equatable { case asking, packing(Double), sending(Double) }
    struct Card: Equatable { enum Light { case grey, green, amber, red }; var light: Light, title: String, line: String, opensSettings = false }

    private static func date(_ d: Date, _ format: String) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_GB"); f.dateFormat = format
        return f.string(from: d)
    }
    static func day(_ d: Date) -> String { date(d, "d MMM yyyy") }
    static func time(_ d: Date) -> String { date(d, "d MMM yyyy, HH:mm") }
    static func size(_ n: Int) -> String { n.formatted(.byteCount(style: .file)) }

    static func line(_ s: Stage) -> String {
        switch s {
        case .asking: "Backing up"
        case .packing(let p): "Backing up \(Int(p * 100))%"
        case .sending(let p): "Uploading \(Int(p * 100))%"
        }
    }
    /// `wrong` is why a backup that the person asked for was not made, and `refresh` whether iOS may start Caboose at all.
    func card(_ stage: Stage? = nil, wrong: String? = nil, refresh: Bool = true) -> Card {
        if let stage { return Card(light: .amber, title: Self.line(stage), line: "") }
        if let wrong { return Card(light: .red, title: "The backup was not made", line: wrong) }
        if fails, let f = state.failed { return Card(light: .red, title: "Not working", line: "Backups have failed since \(Self.day(f)). \(state.fault)") }
        if state.place != nil, state.weekly, needsKey { return Card(light: .amber, title: "Needs a passphrase", line: "Set a passphrase, and Caboose makes the first one by itself.") }
        if late {
            return refresh ? Card(light: .amber, title: "Backup is late", line: "iOS has not given Caboose the time for it. Tap Back up now.")
                : Card(light: .amber, title: "Backup is late", line: "Background App Refresh is off for Caboose, so backups are made only while it is open.", opensSettings: true)
        }
        guard let l = state.last else { return Card(light: .grey, title: "Not backed up", line: "Your chats are on this iPhone only.") }
        return Card(light: .green, title: "Backed up", line: "Last backup \(Self.time(l.at)). \(Self.size(l.size)). \(l.to).")
    }
    /// Beside the row in Settings, or empty.
    func short(ended: Bool) -> String { state.place == .drive && ended ? "Sign in again" : fails ? "Not working" : state.place != nil && state.weekly && needsKey ? "Needs a passphrase" : late ? "Late" : "" }
}

/// Why a backup was not made, when it was not Drive. `passes`: worth another try without the person.
nonisolated struct BackupFault: Told, Equatable {
    let message: String, passes: Bool
    init(_ message: String, passes: Bool = false) { self.message = message; self.passes = passes }
    var errorDescription: String? { message }
    static let noKey = BackupFault("Set a passphrase first, or turn the lock off.")
    static func passes(_ e: Error) -> Bool { (e as? DriveFault)?.kind.passes ?? (e as? BackupFault)?.passes ?? false }
}
