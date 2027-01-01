import Foundation

/// Payload for a dedicated client-drawn `WATCH · DRAFT` (or auto-started `Undo` receipt) card.
/// Never rendered via `ui_show`. Decoding failures fall back to calm plain text.
nonisolated struct WatchDraftNote: Codable, Equatable, Sendable {
    var watchId: String
    var title: String
    var goal: String = ""
    var kind: String = StandingWatchType.page.rawValue
    var url: String = ""
    var query: String = ""
    var discoveredFeedUrl: String = ""
    var discoveredIndexUrl: String = ""
    var externalEnabled: Bool = false
    var notifyMode: String = WatchNotifyMode.essential.rawValue
    var followUpMode: String = WatchFollowUpMode.report.rawValue
    /// `draft`, `watching`, `cancelled`, or `undone`.
    var state: String = "draft"
    var autoMode: Bool = false
    var at: Int64 = 0

    var uuid: UUID? { UUID(uuidString: watchId) }
    var watchType: StandingWatchType { StandingWatchType(rawValue: kind) ?? .page }
    var notify: WatchNotifyMode { WatchNotifyMode(rawValue: notifyMode) ?? .essential }
    var followUp: WatchFollowUpMode { WatchFollowUpMode(rawValue: followUpMode) ?? .report }

    func encode() -> String {
        (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? ""
    }

    static func decode(_ raw: String) -> WatchDraftNote? {
        guard let d = raw.data(using: .utf8),
              let n = try? JSONDecoder().decode(WatchDraftNote.self, from: d),
              !n.title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            return nil
        }
        return n
    }

    func with(state: String) -> WatchDraftNote {
        var copy = self
        copy.state = state
        return copy
    }

    /// Plain-text fallback when a card cannot be decoded or copied as prose.
    static func fallbackText(from raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if let n = decode(trimmed) {
            return n.goal.isEmpty ? "Watch: \(n.title)" : "Watch: \(n.title). Goal: \(n.goal)"
        }
        return trimmed.hasPrefix("{") ? "Watch draft details are unavailable." : trimmed
    }
}

/// Payload for a dedicated client-drawn `WATCH UPDATE` card.
/// Every update (FYI included) requires a verified verbatim quote OR verified new canonical URL.
/// Never rendered via `ui_show`.
nonisolated struct WatchUpdateNote: Codable, Equatable, Sendable {
    var watchId: String
    var eventId: String
    var watchTitle: String
    var goal: String = ""
    var level: String = WatchEventLevel.fyi.rawValue
    var title: String
    var summary: String = ""
    var quote: String = ""
    var actionQuote: String = ""
    var sourceKind: String = WatchEventSourceKind.official.rawValue
    var url: String = ""
    var host: String = ""
    var externalNote: String = ""
    var pageDate: String = ""
    var dueDay: String = ""
    var checkedAt: Int64 = 0
    /// `open`, `done`, `paused`, or `ended`.
    var state: String = "open"
    /// Optional Slice 2 bounded read-only follow-up fields (default empty for backward compatibility).
    var followUpNote: String = ""
    var followUpActionUrl: String = ""
    var followUpActionLabel: String = ""
    var followUpDueDay: String = ""
    var draftTo: String = ""
    var draftSubject: String = ""
    var draftBody: String = ""
    /// Optional Slice 3 verified entity status facts (matches Android `WatchUpdateNote.entityFacts`).
    var entityFacts: [WatchStatusFact] = []
    var terminalState: String = ""
    var watchKind: String = ""

    var watchUUID: UUID? { UUID(uuidString: watchId) }
    var eventUUID: UUID? { UUID(uuidString: eventId) }
    var eventLevel: WatchEventLevel { WatchEventLevel(rawValue: level) ?? .fyi }

    init(
        watchId: String,
        eventId: String,
        watchTitle: String,
        goal: String = "",
        level: String = WatchEventLevel.fyi.rawValue,
        title: String,
        summary: String = "",
        quote: String = "",
        actionQuote: String = "",
        sourceKind: String = WatchEventSourceKind.official.rawValue,
        url: String = "",
        host: String = "",
        externalNote: String = "",
        pageDate: String = "",
        dueDay: String = "",
        checkedAt: Int64 = 0,
        state: String = "open",
        followUpNote: String = "",
        followUpActionUrl: String = "",
        followUpActionLabel: String = "",
        followUpDueDay: String = "",
        draftTo: String = "",
        draftSubject: String = "",
        draftBody: String = "",
        entityFacts: [WatchStatusFact] = [],
        terminalState: String = "",
        watchKind: String = ""
    ) {
        self.watchId = watchId
        self.eventId = eventId
        self.watchTitle = watchTitle
        self.goal = goal
        self.level = level
        self.title = title
        self.summary = summary
        self.quote = quote
        self.actionQuote = actionQuote
        self.sourceKind = sourceKind
        self.url = url
        self.host = host
        self.externalNote = externalNote
        self.pageDate = pageDate
        self.dueDay = dueDay
        self.checkedAt = checkedAt
        self.state = state
        self.followUpNote = followUpNote
        self.followUpActionUrl = followUpActionUrl
        self.followUpActionLabel = followUpActionLabel
        self.followUpDueDay = followUpDueDay
        self.draftTo = draftTo
        self.draftSubject = draftSubject
        self.draftBody = draftBody
        self.entityFacts = StandingWatchRules.sanitizeStatusFacts(entityFacts)
        self.terminalState = terminalState
        self.watchKind = watchKind
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        watchId = try c.decode(String.self, forKey: .watchId)
        eventId = try c.decode(String.self, forKey: .eventId)
        watchTitle = try c.decode(String.self, forKey: .watchTitle)
        goal = try c.decodeIfPresent(String.self, forKey: .goal) ?? ""
        level = try c.decodeIfPresent(String.self, forKey: .level) ?? WatchEventLevel.fyi.rawValue
        title = try c.decode(String.self, forKey: .title)
        summary = try c.decodeIfPresent(String.self, forKey: .summary) ?? ""
        quote = try c.decodeIfPresent(String.self, forKey: .quote) ?? ""
        actionQuote = try c.decodeIfPresent(String.self, forKey: .actionQuote) ?? ""
        sourceKind = try c.decodeIfPresent(String.self, forKey: .sourceKind) ?? WatchEventSourceKind.official.rawValue
        url = try c.decodeIfPresent(String.self, forKey: .url) ?? ""
        host = try c.decodeIfPresent(String.self, forKey: .host) ?? ""
        externalNote = try c.decodeIfPresent(String.self, forKey: .externalNote) ?? ""
        pageDate = try c.decodeIfPresent(String.self, forKey: .pageDate) ?? ""
        dueDay = try c.decodeIfPresent(String.self, forKey: .dueDay) ?? ""
        checkedAt = try c.decodeIfPresent(Int64.self, forKey: .checkedAt) ?? 0
        state = try c.decodeIfPresent(String.self, forKey: .state) ?? "open"
        followUpNote = try c.decodeIfPresent(String.self, forKey: .followUpNote) ?? ""
        followUpActionUrl = try c.decodeIfPresent(String.self, forKey: .followUpActionUrl) ?? ""
        followUpActionLabel = try c.decodeIfPresent(String.self, forKey: .followUpActionLabel) ?? ""
        followUpDueDay = try c.decodeIfPresent(String.self, forKey: .followUpDueDay) ?? ""
        draftTo = try c.decodeIfPresent(String.self, forKey: .draftTo) ?? ""
        draftSubject = try c.decodeIfPresent(String.self, forKey: .draftSubject) ?? ""
        draftBody = try c.decodeIfPresent(String.self, forKey: .draftBody) ?? ""
        entityFacts = StandingWatchRules.sanitizeStatusFacts((try? c.decodeIfPresent([WatchStatusFact].self, forKey: .entityFacts)) ?? [])
        terminalState = try c.decodeIfPresent(String.self, forKey: .terminalState) ?? ""
        watchKind = try c.decodeIfPresent(String.self, forKey: .watchKind) ?? ""
    }

    /// Ungrounded updates (missing quote AND missing URL) must not render as a card.
    var isGrounded: Bool {
        let hasQuote = !quote.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || !actionQuote.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let hasUrl = !url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        return hasQuote || hasUrl
    }

    var shouldUseProseFallback: Bool {
        title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || !isGrounded
    }

    func encode() -> String {
        (try? JSONEncoder().encode(self)).map { String(decoding: $0, as: UTF8.self) } ?? ""
    }

    static func decode(_ raw: String) -> WatchUpdateNote? {
        guard let d = raw.data(using: .utf8),
              let n = try? JSONDecoder().decode(WatchUpdateNote.self, from: d) else {
            return nil
        }
        return n
    }

    func with(state: String) -> WatchUpdateNote {
        var copy = self
        copy.state = state
        return copy
    }

    func plainProse(now: Date = .now, zone: TimeZone = .current) -> String {
        var parts: [String] = []
        let head = [watchTitle, title].filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }.joined(separator: ": ")
        if !head.isEmpty { parts.append(head) }
        if !summary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && summary != title {
            parts.append(summary)
        }
        let cleanFacts = StandingWatchRules.sanitizeStatusFacts(entityFacts)
        if !cleanFacts.isEmpty {
            parts.append(cleanFacts.map { "\($0.label): \($0.value)" }.joined(separator: " · "))
        }
        let q = !quote.isEmpty ? quote : actionQuote
        if !q.isEmpty { parts.append("\"\(q)\"") }
        let checked = checkedAt > 0 ? WatchUiRules.checkedLine(at: Date(ms: checkedAt), now: now, zone: zone) : ""
        let meta = [host, checked].filter { !$0.isEmpty }.joined(separator: " · ")
        if !meta.isEmpty { parts.append(meta) }
        return parts.joined(separator: "\n")
    }

    /// Assistant-visible summary injected into the user turn tail so follow-up questions see grounded context.
    func assistantSummary(zone: TimeZone = .current) -> String {
        var base = StandingWatchRules.assistantSummary(
            watchTitle: watchTitle,
            goal: goal,
            level: eventLevel,
            eventTitle: title,
            quote: quote,
            actionQuote: actionQuote,
            url: url,
            dueDay: dueDay.isEmpty ? followUpDueDay : dueDay,
            checkedAt: checkedAt > 0 ? Date(ms: checkedAt) : .now,
            zone: zone,
            statusFacts: entityFacts,
            terminalState: terminalState
        )
        if !followUpNote.isEmpty { base += "\nFollow-up: \(followUpNote)" }
        if !followUpActionUrl.isEmpty { base += "\nPortal link: \(followUpActionUrl)" }
        if !draftSubject.isEmpty { base += "\nUnsent draft prepared: \(draftSubject)" }
        return base
    }
}

/// Adaptive share-chip URL classification.
/// `Watch this page` shows universally on non-temporary pasted/shared links.
/// `Watch its price` and `Check this listing` show only for shop/listing URLs.
nonisolated enum WatchLinks {
    private static let shopPathPrefixes = [
        "/p/", "/dp/", "/gp/product/", "/product/", "/products/", "/item/", "/items/",
        "/listing/", "/listings/", "/angebot/", "/angebote/", "/artikel/", "/goods/", "/sku/",
        "/shop/", "/buy/",
    ]
    private static let numericListingPath = Pattern(#"^/a/\d+"#)
    private static let shopHostPrefixes = ["shop.", "store.", "buy.", "market.", "markt."]

    static func isShopOrListing(_ raw: String) -> Bool {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let url = URL(string: Web.whole(trimmed)),
              let host = url.host?.lowercased(),
              !host.isEmpty else {
            return false
        }
        if ListingCheck.marketplace(host) { return true }
        if shopHostPrefixes.contains(where: { host.hasPrefix($0) }) { return true }
        let path = url.path.lowercased()
        if shopPathPrefixes.contains(where: { path.contains($0) }) { return true }
        if numericListingPath.matches(path) { return true }
        return false
    }

    static func hostLabel(_ raw: String) -> String {
        let h = Closed.host(of: raw)
        if !h.isEmpty { return h }
        return URL(string: Web.whole(raw))?.host?.lowercased() ?? ""
    }

    static func safeWebURL(_ raw: String) -> URL? {
        let cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty, let url = URL(string: cleaned),
              let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https",
              url.host?.isEmpty == false else {
            return nil
        }
        return url
    }
}

/// Pure UI rules for Watching inside Timetable, pushed All watches, Watch detail, and Customize sheets.
/// Zero SwiftUI or SwiftData dependencies so unit tests can verify every rule directly.
nonisolated enum WatchUiRules {
    enum WatchFilter: String, CaseIterable, Identifiable, Sendable {
        case all
        case pagesAndTopics = "pages_topics"
        case prices
        case ended

        var id: String { rawValue }
        var label: String {
            switch self {
            case .all: "All"
            case .pagesAndTopics: "Pages & topics"
            case .prices: "Prices"
            case .ended: "Ended"
            }
        }
    }

    enum HubGroup: String, CaseIterable, Identifiable, Sendable {
        case needsYou = "needs_you"
        case newUpdates = "new"
        case quietlyWatching = "quiet"
        case pausedAndPast = "paused_or_past"

        var id: String { rawValue }
        var title: String {
            switch self {
            case .needsYou: "Needs you"
            case .newUpdates: "New updates"
            case .quietlyWatching: "Quietly watching"
            case .pausedAndPast: "Paused & past"
            }
        }
    }

    struct RowSummary: Equatable, Identifiable, Sendable {
        var id: UUID
        var title: String
        var goal: String
        var kind: StandingWatchType
        var state: StandingWatchState
        var unreadCount: Int
        var lastCheckedAt: Date?
        var snoozedUntilDay: String = ""
        var terminalReason: WatchTerminalReason? = nil
        var primaryLine: String = ""
        var healthLocked: Bool = false
        var partialFailure: Bool = false
        var createdAt: Date = .distantPast
        /// True when projected from an existing `PriceWatch` (no duplicate store or engine).
        var isPrice: Bool = false
        var priceBought: Bool = false
        var hasOpenDeal: Bool = false

        var typeLabel: String { isPrice ? "Price" : kind.label }
    }

    /// Input for projecting an existing `PriceWatch` into unified `Watching` rows.
    struct PriceWatchProjection: Equatable, Sendable {
        var id: UUID
        var name: String
        var state: String
        var shoppingPaused: Bool
        var hasOpenDeal: Bool
        var hasAskedAlert: Bool
        var hasFault: Bool
        var allRobotsOrClosed: Bool = false
        var summaryLine: String = ""
        var lastCheckedAt: Date?
        var createdAt: Date = .distantPast
    }

    static func projectPriceWatch(_ input: PriceWatchProjection, now: Date = .now, zone: TimeZone = .current) -> RowSummary {
        let state: StandingWatchState
        let line: String
        let bought = input.state == "bought"
        if bought {
            state = .ended
            line = "Bought. Watch ended."
        } else if input.state == "stopped" {
            state = .ended
            line = "Stopped."
        } else if input.shoppingPaused {
            state = .paused
            line = "Paused. Zero background checks."
        } else if input.hasAskedAlert {
            state = .needsYou
            line = "A price alert mail to look at"
        } else if input.hasOpenDeal {
            state = .new
            line = input.summaryLine.isEmpty ? "Cheaper today" : "Cheaper today · \(input.summaryLine)"
        } else if input.allRobotsOrClosed {
            state = .onOpen
            line = input.summaryLine.isEmpty ? "Checks when you open Your shopping." : input.summaryLine
        } else if input.hasFault {
            state = .needsYou
            line = input.summaryLine.isEmpty ? "Check this price watch" : input.summaryLine
        } else {
            state = .on
            line = input.summaryLine.isEmpty ? checkedLine(at: input.lastCheckedAt, now: now, zone: zone) : input.summaryLine
        }
        return RowSummary(
            id: input.id,
            title: input.name,
            goal: "",
            kind: .page,
            state: state,
            unreadCount: 0,
            lastCheckedAt: input.lastCheckedAt,
            terminalReason: input.state == "stopped" || bought ? .stopped : nil,
            primaryLine: line,
            createdAt: input.createdAt,
            isPrice: true,
            priceBought: bought,
            hasOpenDeal: input.hasOpenDeal
        )
    }

    static func shopShortcutSummary(activeCount: Int, cheaperCount: Int = 0, alertCount: Int = 0, paused: Bool = false, giftOnly: Bool = false) -> String {
        if giftOnly || activeCount == 0 {
            return "Only gift ideas are watched. They stand in your gift lists."
        }
        var parts = [activeCount == 1 ? "1 price watch in Watching" : "\(activeCount) price watches in Watching"]
        if paused {
            parts.append("Paused")
        } else if cheaperCount > 0 {
            parts.append("\(cheaperCount) cheaper today")
        } else if alertCount > 0 {
            parts.append(alertCount == 1 ? "1 alert to look at" : "\(alertCount) alerts to look at")
        }
        return parts.joined(separator: " · ")
    }

    /// Filter chips show ONLY when >5 watches or >1 watch type exist.
    static func showsFilterChips(totalWatches: Int, types: Set<StandingWatchType>, hasPriceWatches: Bool = false) -> Bool {
        let distinctTypes = types.count + (hasPriceWatches ? 1 : 0)
        return totalWatches > 5 || distinctTypes > 1
    }

    static func hubGroup(for state: StandingWatchState) -> HubGroup {
        switch state {
        case .needsYou, .blocked, .failed: .needsYou
        case .new: .newUpdates
        case .paused, .snoozed, .ended, .archived: .pausedAndPast
        case .draft, .reading, .on, .onOpen: .quietlyWatching
        }
    }

    static func matches(filter: WatchFilter, kind: StandingWatchType, state: StandingWatchState, isPrice: Bool = false) -> Bool {
        switch filter {
        case .all:
            true
        case .pagesAndTopics:
            !isPrice && !isEnded(state)
        case .prices:
            isPrice
        case .ended:
            isEnded(state)
        }
    }

    static func isEnded(_ state: StandingWatchState) -> Bool {
        state == .ended || state == .archived
    }

    static func groupRows(_ rows: [RowSummary], filter: WatchFilter) -> [(group: HubGroup, rows: [RowSummary])] {
        let filtered = rows.filter { matches(filter: filter, kind: $0.kind, state: $0.state, isPrice: $0.isPrice) }
        return HubGroup.allCases.compactMap { g in
            let list = filtered.filter { hubGroup(for: $0.state) == g }.sorted { a, b in
                let at = a.lastCheckedAt ?? a.createdAt
                let bt = b.lastCheckedAt ?? b.createdAt
                return (at, a.title) > (bt, b.title)
            }
            return list.isEmpty ? nil : (g, list)
        }
    }

    struct StripSummary: Equatable, Sendable {
        var newRows: [RowSummary]
        var unreadNewCount: Int
        var quietCount: Int
        var yourTurnCount: Int
        var pausedOrPastCount: Int
        var totalCount: Int
        var countLine: String
        var allButtonLabel: String
    }

    /// Compact Timetable Watching strip: shows ONLY unread `NEW` (FYI) rows, never repeating
    /// `ACTION`/`BLOCKED`/`FAILED` rows or open price deals that already live in `Your turn`.
    static func stripSummary(_ rows: [RowSummary]) -> StripSummary {
        let visible = rows.filter { $0.state != .draft }
        let newRows = visible.filter { $0.state == .new && !($0.isPrice && $0.hasOpenDeal) }.sorted { ($0.lastCheckedAt ?? $0.createdAt) > ($1.lastCheckedAt ?? $1.createdAt) }
        let yourTurnCount = visible.filter { $0.state == .needsYou || $0.state == .blocked || $0.state == .failed || ($0.isPrice && $0.state == .new && $0.hasOpenDeal) }.count
        let quietCount = visible.filter { $0.state == .reading || $0.state == .on || $0.state == .onOpen }.count
        let pausedOrPastCount = visible.filter { $0.state == .paused || $0.state == .snoozed || $0.state == .ended || $0.state == .archived }.count
        var parts: [String] = []
        if quietCount > 0 { parts.append("\(quietCount) quiet") }
        if yourTurnCount > 0 { parts.append("\(yourTurnCount) in Your turn") }
        if pausedOrPastCount > 0 { parts.append("\(pausedOrPastCount) paused or past") }
        let total = visible.count
        let allLabel = total == 1 ? "All watches" : "All \(total) watches"
        return StripSummary(
            newRows: newRows,
            unreadNewCount: newRows.count,
            quietCount: quietCount,
            yourTurnCount: yourTurnCount,
            pausedOrPastCount: pausedOrPastCount,
            totalCount: total,
            countLine: parts.joined(separator: " · "),
            allButtonLabel: allLabel
        )
    }

    static func checkedLine(at date: Date?, now: Date = .now, zone: TimeZone = .current) -> String {
        guard let date else { return "Not checked yet" }
        let today = Day(now, zone)
        let d = Day(date, zone)
        let m = Moment(date, zone)
        let clock = ActionRules.timeText(m.minute)
        if d == today { return "Checked today \(clock)" }
        if d == today.plus(days: -1) { return "Checked yesterday \(clock)" }
        return "Checked \(ActionRules.dayText(d))"
    }

    /// Plain-word status description with zero HTTP codes or exception strings.
    static func statusDescription(state: StandingWatchState, snoozedUntilDay: String = "", terminalReason: WatchTerminalReason? = nil, partialFailure: Bool = false) -> String {
        if partialFailure {
            return "Official page unavailable. External search is still running."
        }
        return switch state {
        case .draft: "Nothing is checked until you start watching."
        case .reading: "Saving the first snapshot. No alert on setup."
        case .on: "No change on the last check."
        case .onOpen: "Checks when you open this watch."
        case .new: "New update available."
        case .needsYou: "Action needed."
        case .paused: "Paused. Zero background checks."
        case .snoozed:
            if let wake = Day(String(snoozedUntilDay.prefix(10))) {
                "Snoozed until \(ActionRules.dayText(wake)). Zero background checks."
            } else {
                "Snoozed. Zero background checks."
            }
        case .blocked: "Site asks you to sign in or complete a check."
        case .failed: "Could not reach this source after retries."
        case .ended:
            switch terminalReason {
            case .landed: "Landed. Watch ended."
            case .final: "Final result. Watch ended."
            case .cancelled: "Cancelled. Watch ended."
            case .gone: "Page is no longer available."
            case .stopped, nil: "Stopped."
            }
        case .archived: "Past watch."
        }
    }

    static func sourceStateWords(_ state: WatchSourceState, kind: WatchSourceKind, fault: String = "") -> String {
        switch state {
        case .on:
            switch kind {
            case .feed: "Feed active"
            case .index: "Blog index active"
            case .search: "Web search active"
            case .page: "Active"
            }
        case .onOpen:
            fault == "robots" || fault == "closed" ? "Checks on open (site rules)" : "Checks on open"
        case .blocked:
            "Site asks you to sign in or complete a check"
        case .failed:
            "Could not reach this source"
        case .ended:
            fault == "gone" ? "Page is no longer available" : "Stopped"
        }
    }

    static func notifyLabel(_ mode: WatchNotifyMode) -> String {
        switch mode {
        case .essential: "Essential updates"
        case .actionOnly: "Action needed only"
        case .quiet: "Quiet"
        }
    }

    static func notifyDescription(_ mode: WatchNotifyMode) -> String {
        switch mode {
        case .essential: "Immediate notice for action needed. At most one daily digest for FYI. Quiet 22:00 to 07:00."
        case .actionOnly: "Notify only when action is needed. FYI stays quiet inside the app."
        case .quiet: "No notices. Check updates inside All watches."
        }
    }

    static func followUpLabel(_ mode: WatchFollowUpMode) -> String {
        switch mode {
        case .report: "Report updates"
        case .lookDeeper: "Report and look deeper"
        }
    }

    static func followUpDescription(_ mode: WatchFollowUpMode) -> String {
        switch mode {
        case .report: "Saves the verified update and offers Open page or a due-date reminder."
        case .lookDeeper: "Runs one read-only follow-up check and prepares a link, reminder, or unsent draft. Never sends anything."
        }
    }

    /// Honest generic disclosure without hardcoded search vendor names.
    static func searchDisclosure(officialHost: String, hasSearch: Bool) -> String {
        let host = officialHost.trimmingCharacters(in: .whitespacesAndNewlines)
        if !host.isEmpty && hasSearch {
            return "Checks \(host) directly. Web search sends the query to your chosen search service. Summaries go to your server."
        }
        if !host.isEmpty {
            return "Checks \(host) directly. Summaries go to your server."
        }
        return "Web search sends the query to your chosen search service. Summaries go to your server."
    }

    static func cadenceLine(kind: StandingWatchType, externalEnabled: Bool, notify: WatchNotifyMode, followUp: WatchFollowUpMode) -> String {
        let cadence = kind == .entity ? "Day/event checks" : "Daily morning"
        let shortNotify = switch notify {
        case .essential: "Essential"
        case .actionOnly: "Action only"
        case .quiet: "Quiet"
        }
        let shortFollow = followUp == .report ? "Report only" : "Look deeper"
        let parts: [String?] = [cadence, externalEnabled ? "Official + external" : nil, shortNotify, shortFollow]
        return parts.compactMap(\.self).joined(separator: " · ")
    }

    static func lampTone(for state: StandingWatchState) -> LampTone {
        switch state {
        case .new: .green
        case .needsYou, .reading: .amber
        case .blocked, .failed: .red
        case .draft, .on, .onOpen, .paused, .snoozed, .ended, .archived: .hollow
        }
    }

    enum LampTone: String, Equatable, Sendable {
        case green, amber, red, hollow
    }

    static func sourceLabel(_ sourceKind: String) -> String {
        switch sourceKind {
        case WatchEventSourceKind.external.rawValue: "External"
        case WatchEventSourceKind.mail.rawValue: "Mail"
        default: "Official"
        }
    }

    static func endedHeaderWord(terminalState: String) -> String {
        switch terminalState.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case WatchTerminalReason.landed.rawValue: "ENDED · LANDED"
        case WatchTerminalReason.final.rawValue: "ENDED · FINAL"
        case WatchTerminalReason.cancelled.rawValue: "ENDED · CANCELLED"
        default: "ENDED"
        }
    }

    static func entitySourceLine(sourceKind: String, host: String) -> String {
        let h = host.trimmingCharacters(in: .whitespacesAndNewlines)
        switch sourceKind {
        case WatchEventSourceKind.external.rawValue:
            return h.isEmpty ? "Public search summary" : "Public search summary · \(h)"
        case WatchEventSourceKind.mail.rawValue:
            return h.isEmpty ? "Mail" : "Mail · \(h)"
        default:
            return h.isEmpty ? "Official" : "Official · \(h)"
        }
    }

    /// Picks the latest verified entity status snapshot, refusing stale pre-end facts on ended entity watches.
    static func latestEntityStatus(
        kind: StandingWatchType,
        state: StandingWatchState,
        terminalReason: WatchTerminalReason?,
        watchFacts: [WatchStatusFact],
        watchStatusCheckedAt: Date?,
        events: [(level: WatchEventLevel, facts: [WatchStatusFact], checkedAt: Date)]
    ) -> (facts: [WatchStatusFact], checkedAt: Date)? {
        guard kind == .entity else { return nil }
        let stored = StandingWatchRules.sanitizeStatusFacts(watchFacts)
        if !stored.isEmpty, let checked = watchStatusCheckedAt {
            return (stored, checked)
        }
        let newestEndedAt = events.filter { $0.level == .ended }.map(\.checkedAt).max()
        if state == .ended || state == .archived {
            guard let newestEndedAt,
                  let endEv = events.first(where: {
                      $0.level == .ended
                          && $0.checkedAt == newestEndedAt
                          && !StandingWatchRules.sanitizeStatusFacts($0.facts).isEmpty
                  }) else {
                return nil
            }
            return (StandingWatchRules.sanitizeStatusFacts(endEv.facts), endEv.checkedAt)
        }
        guard let ev = events.first(where: { ev in
            ev.level != .ended
                && (newestEndedAt.map { ev.checkedAt > $0 } ?? true)
                && !StandingWatchRules.sanitizeStatusFacts(ev.facts).isEmpty
        }) else {
            return nil
        }
        return (StandingWatchRules.sanitizeStatusFacts(ev.facts), ev.checkedAt)
    }

    /// Parses the 1-field Add a watch input into a URL, entity query, or topic query.
    struct ParsedAddInput: Equatable, Sendable {
        var title: String
        var url: String
        var query: String
        var isEntity: Bool
    }

    private static let flightCode = Pattern(#"^\s*(?:(?i:flight)\s+)?[A-Z]{2,3}\s?\d{2,4}\b"#)
    private static let bareUrl = Pattern(#"(?i)^[a-z0-9.-]+\.[a-z]{2,}(?:/\S*)?$"#)
    private static let vsEntity = Pattern(#"(?i)\b(?:vs\.?|versus|v\.)\b"#)

    static func parseAddInput(_ raw: String) -> ParsedAddInput? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let single = ShopLinks.one(trimmed)
        let hasScheme = trimmed.lowercased().hasPrefix("http://") || trimmed.lowercased().hasPrefix("https://")
        let isBareHost = !trimmed.contains(where: \.isWhitespace) && bareUrl.matches(trimmed)
        if !single.isEmpty || hasScheme || isBareHost {
            let candidate = single.isEmpty ? trimmed : single
            let whole = Web.whole(candidate)
            if hasScheme || !single.isEmpty || whole.lowercased().hasPrefix("https://") {
                let cleaned = StandingWatchRules.cleanUrl(whole)
                let host = WatchLinks.hostLabel(cleaned)
                return ParsedAddInput(title: host.isEmpty ? cleaned : host, url: cleaned, query: "", isEntity: false)
            }
        }
        let isEntity = flightCode.matches(trimmed) || vsEntity.matches(trimmed)
        return ParsedAddInput(title: trimmed, url: "", query: trimmed, isEntity: isEntity)
    }

    /// Suggests the day before a verified deadline (or `dueDay` itself when already today/tomorrow).
    static func suggestedRemindDay(dueDay: String, today: Day = Day(.now, .current)) -> Day? {
        guard let due = Day(String(dueDay.prefix(10))) else { return nil }
        if due < today { return nil }
        let before = due.plus(days: -1)
        return before >= today ? before : due
    }

    static func reminderButtonLabel(dueDay: String, today: Day = Day(.now, .current)) -> String? {
        guard let d = suggestedRemindDay(dueDay: dueDay, today: today) else { return nil }
        return "Remind me \(TripFrame.monthDay(d))"
    }

    /// Injects grounded WATCH UPDATE context into the user turn tail so follow-up questions
    /// directly beneath a client card always see verified quote, URL, and checked time.
    @MainActor static func watchUpdateTail(entries: [Entry], maxCards: Int = 3, zone: TimeZone = .current) -> String {
        let updates = entries.compactMap { e -> WatchUpdateNote? in
            guard e.kind == .watchUpdate, let n = WatchUpdateNote.decode(e.text), n.isGrounded else { return nil }
            return n
        }
        guard !updates.isEmpty else { return "" }
        let block = updates.suffix(maxCards).map { $0.assistantSummary(zone: zone) }.joined(separator: "\n\n")
        return "\n\n[Grounded watch updates shown above in this chat:\n\(block)]"
    }

    /// Compact reminder/status text when the user stopped, paused, or undid a watch draft inside this chat.
    @MainActor static func watchDraftTail(entries: [Entry], since: Int64) -> String {
        let changed = entries.compactMap { e -> WatchDraftNote? in
            guard e.kind == .watchDraft, let n = WatchDraftNote.decode(e.text), n.at > since, n.state != "draft" else { return nil }
            return n
        }
        guard !changed.isEmpty else { return "" }
        let lines = changed.map { n in
            switch n.state {
            case "watching": "Started watching \"\(n.title)\"."
            case "cancelled": "Declined watching \"\(n.title)\"."
            case "undone": "Stopped watching \"\(n.title)\" (undone)."
            default: "Watch \"\(n.title)\" state: \(n.state)."
            }
        }
        return "\n\n[On watch cards in this chat: \(lines.joined(separator: " "))]"
    }
}
