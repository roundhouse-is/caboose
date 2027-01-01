import Foundation
import SwiftData

/// What kind of standing watch this is (PriceWatch stays separate until Slice 2).
nonisolated enum StandingWatchType: String, Codable, CaseIterable, Sendable {
    case page
    case topic
    case compound
    case entity

    var label: String {
        switch self {
        case .page: "Page"
        case .topic: "Topic"
        case .compound: "Compound"
        case .entity: "Entity"
        }
    }
}

/// Lifecycle state for a standing watch. Matches approved PRODUCT.md and Android WatchState.
nonisolated enum StandingWatchState: String, Codable, CaseIterable, Sendable {
    case draft
    case reading
    case on
    case onOpen = "on_open"
    case new
    case needsYou = "needs_you"
    case paused
    case snoozed
    case blocked
    case failed
    case ended
    case archived

    /// Active non-price watches count toward the 15-watch cap (including snoozed so auto-resume cannot exceed the cap).
    var countsTowardCap: Bool {
        switch self {
        case .reading, .on, .onOpen, .new, .needsYou, .snoozed, .blocked, .failed: true
        case .draft, .paused, .ended, .archived: false
        }
    }

    /// Whether the watch still needs scheduling checks when not snoozed.
    var isSchedulable: Bool {
        switch self {
        case .reading, .on, .new, .needsYou, .failed: true
        default: false
        }
    }

    /// One unambiguous uppercase label paired with the watch lamp.
    var lampWord: String {
        switch self {
        case .draft: "DRAFT"
        case .reading: "READING"
        case .on: "ON"
        case .onOpen: "ON OPEN"
        case .new: "NEW"
        case .needsYou: "ACTION"
        case .paused: "PAUSED"
        case .snoozed: "SNOOZED"
        case .blocked: "BLOCKED"
        case .failed: "FAILED"
        case .ended: "ENDED"
        case .archived: "PAST"
        }
    }

    /// Neutral grouping bucket for All watches.
    var hubGroup: String {
        switch self {
        case .needsYou, .blocked, .failed: "needs_you"
        case .new: "new"
        case .paused, .snoozed, .ended, .archived: "paused_or_past"
        default: "quiet"
        }
    }
}

/// Source slot within one watch. Compound watches carry official (+ optional feed) and external under one row.
nonisolated enum WatchSourceSlot: String, Codable, CaseIterable, Sendable {
    case official
    case feed
    case external
}

/// Concrete source fetcher kind on iOS.
nonisolated enum WatchSourceKind: String, Codable, CaseIterable, Sendable {
    case page
    case feed
    case index
    case search
}

/// Per-source health state so compound partial failures keep other slots alive.
nonisolated enum WatchSourceState: String, Codable, CaseIterable, Sendable {
    case on
    case onOpen = "on_open"
    case blocked
    case failed
    case ended
}

/// Attribution source kind recorded on WatchEvent (matches Android WatchSourceKind).
nonisolated enum WatchEventSourceKind: String, Codable, CaseIterable, Sendable {
    case official
    case external
    case mail
}

/// Kind of recorded timeline event (matches Android WatchEventKind).
nonisolated enum WatchEventLevel: String, Codable, CaseIterable, Sendable {
    case baseline
    case action
    case fyi
    case blocked
    case failed
    case ended

    var entersYourTurn: Bool {
        self == .action || self == .blocked || self == .failed
    }
}

/// Per-watch notification policy (matches Android WatchNotifyPolicy).
nonisolated enum WatchNotifyMode: String, Codable, CaseIterable, Sendable {
    case essential
    case actionOnly = "action_only"
    case quiet
}

/// Follow-up mode (matches Android WatchFollowUpMode). Slice 1 executes report only; report_deep ships in Slice 2.
nonisolated enum WatchFollowUpMode: String, Codable, CaseIterable, Sendable {
    case report
    case lookDeeper = "report_deep"
}

/// One short verified status fact for an entity watch (flight, game, conference).
/// Always verified against source text before storage; never holds live gate or baggage-belt claims.
nonisolated struct WatchStatusFact: Codable, Equatable, Sendable {
    var label: String
    var value: String
}

/// Natural or manual termination reason (matches Android WatchTerminal).
nonisolated enum WatchTerminalReason: String, Codable, CaseIterable, Sendable {
    case landed
    case final
    case cancelled
    case gone
    case stopped

    var isEntityEnded: Bool {
        self == .landed || self == .final || self == .cancelled
    }
}

/// One standing watch ("Keep an eye on"). Non-price watches only in Slice 1.
/// Never stores raw HTML, cookies, or secrets.
@Model final class StandingWatch {
    var id = UUID()
    var title = ""
    var goal = ""
    var kindName = StandingWatchType.page.rawValue
    var stateName = StandingWatchState.draft.rawValue
    var notifyModeName = WatchNotifyMode.essential.rawValue
    var followUpModeName = WatchFollowUpMode.report.rawValue
    var externalEnabled = false
    /// Originating or linked chat thread. Nil for share-chip or hub-created watches until Ask about this creates one.
    var chatId: UUID?
    /// Optional linked folder. A watch linked to a Your health folder inherits AppLock; no standalone lock exists.
    var folderId: UUID?
    /// Scheduled start/end for entity/status watches (auto-ends 24h after eventEndAt).
    var eventAt: Date?
    var eventEndAt: Date?
    var terminalReasonName = ""
    /// ISO day `YYYY-MM-DD`. While today < snoozedUntilDay, polling pauses with 0 HTTP or model calls.
    var snoozedUntilDay = ""
    var createdAt = Date.now
    /// Not `updated`: Core Data reserves that property name on iOS 26.
    var changedAt = Date.now
    var lastCheckedAt: Date?
    var lastSucceededAt: Date?
    /// Persisted per watch so iPhone BGAppRefreshTask wakes advance round-robin across 3-5 oldest-due watches.
    var lastAttemptedAt: Date?
    var consecutiveFailures = 0
    var firstFailureAt: Date?
    /// Not `fault`: Core Data reserves `isFault`.
    var problem = ""
    var unreadCount = 0
    var endedAt: Date?
    var stillAt: Date?
    /// True when started directly via Auto mode, Always, or share chip with Undo receipt.
    var autoStarted = false
    /// Last 20 told 1-line summaries (JSON `[String]`) for dedup and post-restore baseline fallback.
    var toldSummariesData = Data()
    /// Recent 64-bit SimHash fingerprints (JSON `[String]`) for syndication/event dedup.
    var seenFingerprintsData = Data()
    /// Recent canonical URLs (JSON `[String]`).
    var seenUrlsData = Data()
    /// Latest verified entity status facts snapshot (JSON `[WatchStatusFact]`, capped <= 3).
    var statusFactsData = Data()
    /// Honest timestamp when `statusFactsData` was captured from a verified entity event.
    var statusCheckedAt: Date?

    var kind: StandingWatchType {
        get { StandingWatchType(rawValue: kindName) ?? .page }
        set { kindName = newValue.rawValue }
    }
    var state: StandingWatchState {
        get { StandingWatchState(rawValue: stateName) ?? .draft }
        set { stateName = newValue.rawValue }
    }
    var notifyMode: WatchNotifyMode {
        get { WatchNotifyMode(rawValue: notifyModeName) ?? .essential }
        set { notifyModeName = newValue.rawValue }
    }
    var followUpMode: WatchFollowUpMode {
        get { WatchFollowUpMode(rawValue: followUpModeName) ?? .report }
        set { followUpModeName = newValue.rawValue }
    }
    var terminalReason: WatchTerminalReason? {
        get { terminalReasonName.isEmpty ? nil : WatchTerminalReason(rawValue: terminalReasonName) }
        set { terminalReasonName = newValue?.rawValue ?? "" }
    }
    var fault: String {
        get { problem }
        set { problem = newValue }
    }

    var toldSummaries: [String] {
        get { (try? JSONDecoder().decode([String].self, from: toldSummariesData)) ?? [] }
        set { toldSummariesData = newValue.isEmpty ? Data() : (try? JSONEncoder().encode(Array(newValue.suffix(StandingWatchRules.maxToldSummaries)))) ?? toldSummariesData }
    }
    var seenFingerprints: [String] {
        get { (try? JSONDecoder().decode([String].self, from: seenFingerprintsData)) ?? [] }
        set { seenFingerprintsData = newValue.isEmpty ? Data() : (try? JSONEncoder().encode(Array(newValue.suffix(StandingWatchRules.maxSeenFingerprints)))) ?? seenFingerprintsData }
    }
    var seenUrls: [String] {
        get { (try? JSONDecoder().decode([String].self, from: seenUrlsData)) ?? [] }
        set { seenUrlsData = newValue.isEmpty ? Data() : (try? JSONEncoder().encode(Array(newValue.suffix(StandingWatchRules.maxSeenUrls)))) ?? seenUrlsData }
    }
    var statusFacts: [WatchStatusFact] {
        get {
            guard !statusFactsData.isEmpty,
                  let decoded = try? JSONDecoder().decode([WatchStatusFact].self, from: statusFactsData) else {
                return []
            }
            return StandingWatchRules.sanitizeStatusFacts(decoded)
        }
        set {
            let clean = StandingWatchRules.sanitizeStatusFacts(newValue)
            statusFactsData = clean.isEmpty ? Data() : (try? JSONEncoder().encode(clean)) ?? Data()
        }
    }

    init(
        id: UUID = UUID(),
        title: String,
        goal: String = "",
        kind: StandingWatchType = .page,
        state: StandingWatchState = .draft,
        notifyMode: WatchNotifyMode = .essential,
        followUpMode: WatchFollowUpMode = .report,
        externalEnabled: Bool = false,
        chatId: UUID? = nil,
        folderId: UUID? = nil,
        eventAt: Date? = nil,
        eventEndAt: Date? = nil,
        terminalReason: WatchTerminalReason? = nil,
        snoozedUntilDay: String = "",
        createdAt: Date = .now,
        changedAt: Date = .now,
        lastCheckedAt: Date? = nil,
        lastSucceededAt: Date? = nil,
        lastAttemptedAt: Date? = nil,
        consecutiveFailures: Int = 0,
        firstFailureAt: Date? = nil,
        fault: String = "",
        unreadCount: Int = 0,
        endedAt: Date? = nil,
        stillAt: Date? = nil,
        autoStarted: Bool = false,
        statusFacts: [WatchStatusFact] = [],
        statusCheckedAt: Date? = nil
    ) {
        self.id = id
        self.title = title
        self.goal = goal
        self.kindName = kind.rawValue
        self.stateName = state.rawValue
        self.notifyModeName = notifyMode.rawValue
        self.followUpModeName = followUpMode.rawValue
        self.externalEnabled = externalEnabled
        self.chatId = chatId
        self.folderId = folderId
        self.eventAt = eventAt
        self.eventEndAt = eventEndAt
        self.terminalReasonName = terminalReason?.rawValue ?? ""
        self.snoozedUntilDay = snoozedUntilDay
        self.createdAt = createdAt
        self.changedAt = changedAt
        self.lastCheckedAt = lastCheckedAt
        self.lastSucceededAt = lastSucceededAt
        self.lastAttemptedAt = lastAttemptedAt
        self.consecutiveFailures = consecutiveFailures
        self.firstFailureAt = firstFailureAt
        self.problem = fault
        self.unreadCount = unreadCount
        self.endedAt = endedAt
        self.stillAt = stillAt
        self.autoStarted = autoStarted
        let cleanFacts = StandingWatchRules.sanitizeStatusFacts(statusFacts)
        self.statusFactsData = cleanFacts.isEmpty ? Data() : (try? JSONEncoder().encode(cleanFacts)) ?? Data()
        self.statusCheckedAt = statusCheckedAt
    }
}

/// One source slot belonging to a StandingWatch.
/// Backups store config, URLs, compact SHA-256 content/section hashes, and conditional headers only, never localSnapshotData.
@Model final class WatchSource {
    var id = UUID()
    var watchId = UUID()
    var slotName = WatchSourceSlot.official.rawValue
    var kindName = WatchSourceKind.page.rawValue
    var url = ""
    var canonicalUrl = ""
    var host = ""
    var query = ""
    var discoveredFeedUrl = ""
    var discoveredIndexUrl = ""
    var stateName = WatchSourceState.on.rawValue
    var etag = ""
    var modified = ""
    var contentHash = ""
    /// Compact JSON `[String: String]` mapping section heading -> SHA-256 hex hash (capped <= 64 KB).
    var sectionHashesData = Data()
    /// Seen feed/index item IDs and canonical URLs (JSON `[String]`).
    var seenItemIdsData = Data()
    var lastCheckedAt: Date?
    var lastSucceededAt: Date?
    var lastAttemptedAt: Date?
    var lastStatus = 0
    var consecutiveFailures = 0
    var firstFailureAt: Date?
    /// ISO day `YYYY-MM-DD` when 404/410 was first seen. Two consecutive days ends the source.
    var goneSinceDay = ""
    /// Not `fault`: Core Data reserves `isFault`.
    var problem = ""
    /// Set true after backup restore so the next check re-baselines silently and compares against toldSummaries.
    var baselineEmpty = false
    /// Local-only normalized section texts for diffing (capped <= 64 KB). Excluded from backups.
    @Attribute(.externalStorage) var localSnapshotData = Data()

    var slot: WatchSourceSlot {
        get { WatchSourceSlot(rawValue: slotName) ?? .official }
        set { slotName = newValue.rawValue }
    }
    var kind: WatchSourceKind {
        get { WatchSourceKind(rawValue: kindName) ?? .page }
        set { kindName = newValue.rawValue }
    }
    var state: WatchSourceState {
        get { WatchSourceState(rawValue: stateName) ?? .on }
        set { stateName = newValue.rawValue }
    }
    var fault: String {
        get { problem }
        set { problem = newValue }
    }

    var sectionHashes: [String: String] {
        get { (try? JSONDecoder().decode([String: String].self, from: sectionHashesData)) ?? [:] }
        set {
            let capped = StandingWatchRules.capSectionHashes(newValue)
            sectionHashesData = capped.isEmpty ? Data() : (try? JSONEncoder().encode(capped)) ?? Data()
        }
    }
    var seenItemIds: [String] {
        get { (try? JSONDecoder().decode([String].self, from: seenItemIdsData)) ?? [] }
        set { seenItemIdsData = newValue.isEmpty ? Data() : (try? JSONEncoder().encode(Array(newValue.suffix(StandingWatchRules.maxSeenUrls)))) ?? seenItemIdsData }
    }
    /// Raw UTF-8 snapshot text stored directly (capped at maxSnapshotBytes) to avoid JSON escaping loss.
    var localSnapshotText: String {
        get { localSnapshotData.isEmpty ? "" : String(decoding: localSnapshotData, as: UTF8.self) }
        set {
            let capped = StandingWatchRules.capUtf8(newValue, maxBytes: StandingWatchRules.maxSnapshotBytes)
            localSnapshotData = capped.isEmpty ? Data() : Data(capped.utf8)
        }
    }

    init(
        id: UUID = UUID(),
        watchId: UUID,
        slot: WatchSourceSlot = .official,
        kind: WatchSourceKind = .page,
        url: String = "",
        canonicalUrl: String = "",
        host: String = "",
        query: String = "",
        discoveredFeedUrl: String = "",
        discoveredIndexUrl: String = "",
        state: WatchSourceState = .on,
        etag: String = "",
        modified: String = "",
        contentHash: String = "",
        lastCheckedAt: Date? = nil,
        lastSucceededAt: Date? = nil,
        lastAttemptedAt: Date? = nil,
        lastStatus: Int = 0,
        consecutiveFailures: Int = 0,
        firstFailureAt: Date? = nil,
        goneSinceDay: String = "",
        fault: String = "",
        baselineEmpty: Bool = false
    ) {
        self.id = id
        self.watchId = watchId
        self.slotName = slot.rawValue
        self.kindName = kind.rawValue
        self.url = url
        self.canonicalUrl = canonicalUrl.isEmpty ? (url.isEmpty ? "" : StandingWatchRules.canonicalUrl(url)) : canonicalUrl
        self.host = host.isEmpty ? (URL(string: url)?.host?.lowercased() ?? "") : host
        self.query = query
        self.discoveredFeedUrl = discoveredFeedUrl
        self.discoveredIndexUrl = discoveredIndexUrl
        self.stateName = state.rawValue
        self.etag = etag
        self.modified = modified
        self.contentHash = contentHash
        self.lastCheckedAt = lastCheckedAt
        self.lastSucceededAt = lastSucceededAt
        self.lastAttemptedAt = lastAttemptedAt
        self.lastStatus = lastStatus
        self.consecutiveFailures = consecutiveFailures
        self.firstFailureAt = firstFailureAt
        self.goneSinceDay = goneSinceDay
        self.problem = fault
        self.baselineEmpty = baselineEmpty
    }
}

/// One grounded event in a watch's timeline. Stores short verified quotes only, never raw HTML.
@Model final class WatchEvent {
    var id = UUID()
    var watchId = UUID()
    var sourceId: UUID?
    /// `official`, `external`, or `mail` (matches Android `sourceKind`).
    var sourceKind = WatchEventSourceKind.official.rawValue
    var levelName = WatchEventLevel.fyi.rawValue
    var title = ""
    var summary = ""
    /// Short verbatim quote verified against source text (capped <= 400 chars).
    var quote = ""
    /// Verbatim action/deadline quote when level is `.action` (capped <= 400 chars).
    var actionQuote = ""
    var url = ""
    var canonicalUrl = ""
    var host = ""
    /// Date stated by the page/feed/hit (`YYYY-MM-DD`), empty when unknown.
    var pageDate = ""
    var checkedAt = Date.now
    /// Optional ISO day `YYYY-MM-DD` parsed from the verified action quote for ActionRules.
    var dueDay = ""
    var fingerprint = ""
    var dedupeKey = ""
    /// Key shared with MorningNotice / Planned.stands so one event never rings twice.
    var morningKey = ""
    var notifiedAt: Date?
    var readAt: Date?
    var doneAt: Date?
    var dismissed = false
    /// Optional Slice 2 bounded read-only follow-up result (JSON `WatchFollowUpResult`).
    var followUpData = Data()
    /// Optional verified entity status facts snapshot (JSON `[WatchStatusFact]`, capped <= 3).
    var statusFactsData = Data()

    var level: WatchEventLevel {
        get { WatchEventLevel(rawValue: levelName) ?? .fyi }
        set { levelName = newValue.rawValue }
    }

    var followUp: WatchFollowUpResult? {
        get {
            guard !followUpData.isEmpty else { return nil }
            return try? JSONDecoder().decode(WatchFollowUpResult.self, from: followUpData)
        }
        set {
            followUpData = newValue.flatMap { try? JSONEncoder().encode($0.clamped()) } ?? Data()
        }
    }

    var statusFacts: [WatchStatusFact] {
        get {
            guard !statusFactsData.isEmpty,
                  let decoded = try? JSONDecoder().decode([WatchStatusFact].self, from: statusFactsData) else {
                return []
            }
            return StandingWatchRules.sanitizeStatusFacts(decoded)
        }
        set {
            let clean = StandingWatchRules.sanitizeStatusFacts(newValue)
            statusFactsData = clean.isEmpty ? Data() : (try? JSONEncoder().encode(clean)) ?? Data()
        }
    }

    init(
        id: UUID = UUID(),
        watchId: UUID,
        sourceId: UUID? = nil,
        sourceKind: String = WatchEventSourceKind.official.rawValue,
        level: WatchEventLevel = .fyi,
        title: String,
        summary: String = "",
        quote: String = "",
        actionQuote: String = "",
        url: String = "",
        canonicalUrl: String = "",
        host: String = "",
        pageDate: String = "",
        checkedAt: Date = .now,
        dueDay: String = "",
        fingerprint: String = "",
        dedupeKey: String = "",
        morningKey: String = "",
        notifiedAt: Date? = nil,
        readAt: Date? = nil,
        doneAt: Date? = nil,
        dismissed: Bool = false,
        statusFacts: [WatchStatusFact] = []
    ) {
        self.id = id
        self.watchId = watchId
        self.sourceId = sourceId
        self.sourceKind = sourceKind
        self.levelName = level.rawValue
        self.title = title
        self.summary = summary
        self.quote = String(quote.prefix(StandingWatchRules.maxQuoteChars))
        self.actionQuote = String(actionQuote.prefix(StandingWatchRules.maxQuoteChars))
        self.url = url
        self.canonicalUrl = canonicalUrl.isEmpty ? (url.isEmpty ? "" : StandingWatchRules.canonicalUrl(url)) : canonicalUrl
        self.host = host.isEmpty ? (URL(string: url)?.host?.lowercased() ?? "") : host
        self.pageDate = pageDate
        self.checkedAt = checkedAt
        self.dueDay = dueDay
        self.fingerprint = fingerprint
        self.dedupeKey = dedupeKey
        self.morningKey = morningKey
        self.notifiedAt = notifiedAt
        self.readAt = readAt
        self.doneAt = doneAt
        self.dismissed = dismissed
        let cleanFacts = StandingWatchRules.sanitizeStatusFacts(statusFacts)
        self.statusFactsData = cleanFacts.isEmpty ? Data() : (try? JSONEncoder().encode(cleanFacts)) ?? Data()
    }
}

extension Store {
    var allStandingWatches: [StandingWatch] {
        (try? context.fetch(FetchDescriptor<StandingWatch>(sortBy: [SortDescriptor(\.createdAt, order: .reverse), SortDescriptor(\.id)]))) ?? []
    }

    func standingWatch(_ id: UUID?) -> StandingWatch? {
        guard let id else { return nil }
        return try? context.fetch(FetchDescriptor<StandingWatch>(predicate: #Predicate { $0.id == id })).first
    }

    var activeStandingWatches: [StandingWatch] {
        allStandingWatches.filter { $0.state.countsTowardCap }
    }

    var allWatchSources: [WatchSource] {
        (try? context.fetch(FetchDescriptor<WatchSource>(sortBy: [SortDescriptor(\.slotName), SortDescriptor(\.id)]))) ?? []
    }

    func watchSources(for watchId: UUID) -> [WatchSource] {
        (try? context.fetch(FetchDescriptor<WatchSource>(predicate: #Predicate { $0.watchId == watchId }, sortBy: [SortDescriptor(\.slotName), SortDescriptor(\.id)]))) ?? []
    }

    var allWatchEvents: [WatchEvent] {
        (try? context.fetch(FetchDescriptor<WatchEvent>(sortBy: [SortDescriptor(\.checkedAt, order: .reverse), SortDescriptor(\.id)]))) ?? []
    }

    func watchEvents(for watchId: UUID) -> [WatchEvent] {
        (try? context.fetch(FetchDescriptor<WatchEvent>(predicate: #Predicate { $0.watchId == watchId }, sortBy: [SortDescriptor(\.checkedAt, order: .reverse), SortDescriptor(\.id)]))) ?? []
    }

    func watchEvent(_ id: UUID) -> WatchEvent? {
        try? context.fetch(FetchDescriptor<WatchEvent>(predicate: #Predicate { $0.id == id })).first
    }

    var unreadWatchEvents: [WatchEvent] {
        allWatchEvents.filter { !$0.dismissed && $0.readAt == nil && $0.level != .baseline }
    }

    func deleteStandingWatch(_ id: UUID) {
        for e in watchEvents(for: id) { context.delete(e) }
        for s in watchSources(for: id) { context.delete(s) }
        if let w = standingWatch(id) { context.delete(w) }
    }

    /// A watch inherits AppLock solely when linked to a Your health folder.
    func isWatchLocked(_ watch: StandingWatch, lock: AppLock) -> Bool {
        guard lock.isEnabled, let fid = watch.folderId else { return false }
        return folder(fid)?.isHealth == true
    }
}
