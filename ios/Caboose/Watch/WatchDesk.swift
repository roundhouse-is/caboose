import Foundation
import SwiftData

/// Request sent to an off-chat model only when a code diff or unseen feed/search hit exists.
/// `untrustedDiff` is always fenced with `<web_text trust="untrusted">`. Zero mutating tools are offered.
nonisolated struct WatchEvalRequest: Equatable, Sendable {
    var watchTitle: String
    var watchGoal: String
    var watchKind: StandingWatchType
    var slot: WatchSourceSlot
    var sourceUrl: String
    var untrustedDiff: String
    var candidateUrls: [String]
    var toldSummaries: [String]
    var today: Day
}

/// Candidate judgment returned by the off-chat model before code verifies grounding.
nonisolated struct WatchEvalAnswer: Equatable, Sendable {
    var summary: String = ""
    var title: String = ""
    var changeQuote: String = ""
    var actionQuote: String = ""
    var candidateUrl: String = ""
    var pageDate: String = ""
    var goalChance: Double? = nil
    var actionChance: Double? = nil
    var sameEventScore: Double? = nil
    var terminalClaim: String = ""
}

/// Search result abstraction injected in tests; production delegates to `app.searchWeb(_:)`.
nonisolated struct WatchSearchOutcome: Equatable, Sendable {
    var hits: [WebHit] = []
    var refused: Bool = false
    var resting: Bool = false
}

/// Verified notification event emitted for Wave 2 notification / MorningNotice dedup wiring.
nonisolated struct WatchNoticeEvent: Equatable, Sendable {
    var watchId: UUID
    var eventId: UUID
    var level: WatchEventLevel
    var title: String
    var morningKey: String
    var policy: WatchNotifyMode
    var dueDay: String
    var lockedTitle: String
    var lockedBody: String
}

/// Standing-watch persistence, baseline, round-robin check engine, and lifecycle hooks.
/// No chat tool, cards, Watching screens, or notifications UI live here (Wave 2 #547/#548).
@Observable @MainActor final class WatchDesk: Woken {
    static let allPausedKey = "watch.allPaused"
    static let digestDayKey = "watch.digestDay"

    @ObservationIgnored unowned let app: AppModel
    @ObservationIgnored var checker: WatchCheck
    @ObservationIgnored var searchHook: (@MainActor (String) async -> WatchSearchOutcome)?
    @ObservationIgnored var evaluateHook: (@MainActor (WatchEvalRequest) async -> WatchEvalAnswer?)?
    @ObservationIgnored var onNoticeEvents: (@MainActor ([WatchNoticeEvent]) async -> Void)?
    @ObservationIgnored private var activeTask: Task<Void, Never>?
    @ObservationIgnored private(set) var modelCallCount = 0
    @ObservationIgnored private(set) var lastPartialSourceFailure: [UUID: Bool] = [:]
    private(set) var revision = 0

    init(_ app: AppModel, checker: WatchCheck? = nil) {
        self.app = app
        self.checker = checker ?? WatchCheck(defaults: app.defaults)
    }

    var allPaused: Bool {
        get { app.defaults.bool(forKey: Self.allPausedKey) }
        set {
            app.defaults.set(newValue, forKey: Self.allPausedKey)
            recheckSchedule()
            bump()
        }
    }

    var watches: [StandingWatch] { app.store.allStandingWatches }
    var activeCount: Int { app.store.activeStandingWatches.count }
    var canAddWatch: Bool { StandingWatchRules.canAddWatch(activeCount: activeCount) }

    func watch(_ id: UUID?) -> StandingWatch? { app.store.standingWatch(id) }
    func sources(of id: UUID) -> [WatchSource] { app.store.watchSources(for: id) }
    func events(of id: UUID) -> [WatchEvent] { app.store.watchEvents(for: id) }
    func healthLocked(_ watch: StandingWatch) -> Bool { app.store.isWatchLocked(watch, lock: app.lock) }

    // MARK: Creation & lifecycle

    enum CreateResult: Equatable {
        case created(UUID, StandingWatchRules.StartConsent)
        case blocked(StandingWatchRules.StartPlan)
    }

    /// Creates a watch using `StandingWatchRules.planStart` (ADR 0003 consent, cap <= 15,
    /// overlap rule, temp chat prose rule, and URL-only privacy default).
    func createWatch(
        title: String,
        goal: String = "",
        url: String = "",
        query: String = "",
        includeExternalNews: Bool = false,
        isEntity: Bool = false,
        origin: StandingWatchRules.StartOrigin = .chat,
        autoMode: Bool = false,
        toolAlways: Bool = false,
        temporaryChat: Bool = false,
        capsAllowsWeb: Bool = true,
        modelsLoaded: Bool = true,
        existingFolderTracker: String? = nil,
        notifyMode: WatchNotifyMode = .essential,
        followUpMode: WatchFollowUpMode = .report,
        chatId: UUID? = nil,
        folderId: UUID? = nil,
        eventAt: Date? = nil,
        eventEndAt: Date? = nil,
        now: Date = .now
    ) -> CreateResult {
        let isHealth = folderId.flatMap(app.store.folder)?.isHealth == true
        let effectiveExternal = isHealth ? false : includeExternalNews
        let effectiveQuery = isHealth ? "" : query
        if isHealth && url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return .blocked(.blockedByCapability(blocker: "Health watches do not send queries to web search."))
        }
        let plan = StandingWatchRules.planStart(StandingWatchRules.StartRequest(
            title: title,
            goal: goal,
            url: url,
            query: effectiveQuery,
            isEntity: isEntity,
            includeExternalNews: effectiveExternal,
            origin: origin,
            autoMode: autoMode,
            toolAlways: toolAlways,
            temporaryChat: temporaryChat,
            activeNonPriceCount: activeCount,
            capsAllowsWeb: capsAllowsWeb,
            modelsLoaded: modelsLoaded,
            existingFolderTracker: existingFolderTracker
        ))
        guard case .ready(let kind, let consent, let autoBadge, let externalEnabled, let plannedSources, let startNow) = plan else {
            return .blocked(plan)
        }

        let cleanTitle = title.trimmingCharacters(in: .whitespacesAndNewlines)
        let displayTitle = cleanTitle.isEmpty
            ? (plannedSources.first?.query.isEmpty == false ? plannedSources.first!.query : (URL(string: url)?.host ?? url))
            : cleanTitle
        let watch = StandingWatch(
            title: displayTitle,
            goal: goal.trimmingCharacters(in: .whitespacesAndNewlines),
            kind: kind,
            state: startNow ? .reading : .draft,
            notifyMode: notifyMode,
            followUpMode: followUpMode,
            externalEnabled: externalEnabled,
            chatId: chatId,
            folderId: folderId,
            eventAt: eventAt,
            eventEndAt: eventEndAt,
            createdAt: now,
            changedAt: now,
            autoStarted: autoBadge || consent == .startWithUndo
        )
        app.store.context.insert(watch)

        for spec in plannedSources {
            app.store.context.insert(WatchSource(
                watchId: watch.id,
                slot: spec.slot,
                kind: spec.kind,
                url: spec.url,
                query: spec.query
            ))
        }
        save()
        if startNow { recheckSchedule(now: now) }
        return .created(watch.id, consent)
    }

    /// Starts a draft watch and runs its silent baseline fetch (no alert sent).
    func startWatching(_ id: UUID, now: Date = .now, zone: TimeZone = .current) async {
        guard let watch = app.store.standingWatch(id), watch.state == .draft else { return }
        watch.state = .reading
        watch.changedAt = now
        save()
        await establishBaseline(id, now: now, zone: zone)
        recheckSchedule(now: now, zone: zone)
    }

    /// Immediate baseline snapshot on Start watching (obeys robots = false because the user tapped Start).
    /// Discovers RSS/Atom/JSON Feed or parent blog index and records zero alerts.
    func establishBaseline(_ id: UUID, now: Date = .now, zone: TimeZone = .current) async {
        guard let watch = app.store.standingWatch(id) else { return }
        let list = app.store.watchSources(for: id)
        var seenUrls = Set(watch.seenUrls)
        var anyOk = false

        for src in list where src.kind == .page {
            let report = await checker.checkPageSource(
                urlString: src.url,
                etag: "",
                modified: "",
                oldContentHash: "",
                oldSectionHashes: [:],
                oldSnapshot: "",
                hasDiscoveredFeed: !src.discoveredFeedUrl.isEmpty || !src.discoveredIndexUrl.isEmpty,
                obeyRobots: false,
                baseline: true,
                now: now,
                zone: zone
            )
            applyPageReport(src, report: report, today: Day(now, zone), now: now)
            if report.sourceOutcome == .ok {
                anyOk = true
                if !src.canonicalUrl.isEmpty { seenUrls.insert(src.canonicalUrl) }
                attachDiscoveredFeedIfNeeded(watch: watch, report: report)
            }
        }

        // Baseline any newly discovered feed/index silently so existing posts do not spam alerts.
        for src in app.store.watchSources(for: id) where src.kind == .feed || src.kind == .index {
            let originalUrl = app.store.watchSources(for: id).first { $0.slot == .official }?.url ?? src.url
            let report = await checker.checkFeedOrIndexSource(
                kind: src.kind,
                urlString: src.url,
                originalPageUrl: originalUrl,
                etag: "",
                modified: "",
                seenIds: [],
                obeyRobots: false,
                baseline: true,
                now: now,
                zone: zone
            )
            src.etag = report.etag
            src.modified = report.modified
            src.contentHash = report.contentHash
            src.lastCheckedAt = now
            src.lastStatus = report.httpCode
            if report.sourceOutcome == .ok {
                anyOk = true
                src.lastSucceededAt = now
                src.state = .on
                let keys = WatchFeeds.seenKeys(of: report.feedItems)
                src.seenItemIds = keys
                seenUrls.formUnion(report.feedItems.map { StandingWatchRules.canonicalUrl($0.url) }.filter { !$0.isEmpty })
            }
        }

        watch.seenUrls = Array(seenUrls)
        watch.lastCheckedAt = now
        if anyOk { watch.lastSucceededAt = now }
        watch.changedAt = now

        app.store.context.insert(WatchEvent(
            watchId: watch.id,
            sourceKind: WatchEventSourceKind.official.rawValue,
            level: .baseline,
            title: "Baseline saved",
            summary: anyOk ? "Quietly watching for changes." : "Will retry on the next check.",
            url: list.first?.url ?? "",
            checkedAt: now
        ))
        refreshAggregateState(watch, today: Day(now, zone), now: now)
        save()
    }

    func pause(_ id: UUID, now: Date = .now) {
        guard let watch = app.store.standingWatch(id) else { return }
        watch.state = .paused
        watch.snoozedUntilDay = ""
        watch.changedAt = now
        save()
        recheckSchedule(now: now)
    }

    func resume(_ id: UUID, now: Date = .now, zone: TimeZone = .current) {
        guard let watch = app.store.standingWatch(id) else { return }
        watch.snoozedUntilDay = ""
        watch.state = .on
        watch.changedAt = now
        refreshAggregateState(watch, today: Day(now, zone), now: now)
        save()
        recheckSchedule(now: now, zone: zone)
    }

    /// Snooze truly pauses polling until wake date (0 HTTP or model calls).
    func snooze(_ id: UUID, until: Day, now: Date = .now) {
        guard let watch = app.store.standingWatch(id) else { return }
        watch.snoozedUntilDay = until.iso
        watch.state = .snoozed
        watch.changedAt = now
        save()
        recheckSchedule(now: now)
    }

    /// Stops a watch and returns an Undo closure restoring its prior state.
    @discardableResult
    func stop(_ id: UUID, reason: WatchTerminalReason = .stopped, now: Date = .now) -> () -> Void {
        guard let watch = app.store.standingWatch(id) else { return {} }
        let prevState = watch.state
        let prevReason = watch.terminalReason
        let prevEndedAt = watch.endedAt
        watch.state = .ended
        watch.terminalReason = reason
        watch.endedAt = now
        watch.changedAt = now
        save()
        recheckSchedule(now: now)
        return { [weak self] in
            guard let self, let w = self.app.store.standingWatch(id) else { return }
            w.state = prevState
            w.terminalReason = prevReason
            w.endedAt = prevEndedAt
            w.changedAt = .now
            self.save()
            self.recheckSchedule()
        }
    }

    func markRead(_ id: UUID, now: Date = .now, zone: TimeZone = .current) {
        guard let watch = app.store.standingWatch(id) else { return }
        for e in app.store.watchEvents(for: id) where e.readAt == nil && e.level != .baseline {
            e.readAt = now
        }
        watch.unreadCount = 0
        refreshAggregateState(watch, today: Day(now, zone), now: now)
        save()
    }

    func markDone(_ eventId: UUID, now: Date = .now, zone: TimeZone = .current) {
        guard let event = app.store.watchEvent(eventId) else { return }
        event.doneAt = now
        event.readAt = event.readAt ?? now
        if let watch = app.store.standingWatch(event.watchId) {
            watch.unreadCount = app.store.watchEvents(for: watch.id).count { !$0.dismissed && $0.readAt == nil && $0.level != .baseline }
            refreshAggregateState(watch, today: Day(now, zone), now: now)
        }
        save()
    }

    // MARK: Background wake & round-robin execution

    func serve() async {
        let task = Task { @MainActor in
            await checkDue(background: true, batchSize: StandingWatchRules.defaultBackgroundBatchSize)
        }
        activeTask = task
        await task.value
        activeTask = nil
    }

    func timeUp() {
        activeTask?.cancel()
    }

    func recheckSchedule(now: Date = .now, zone: TimeZone = .current) {
        let hasLive = !allPaused && app.store.allStandingWatches.contains { $0.state.isSchedulable || $0.state == .snoozed }
        if hasLive {
            WatchCheck.scheduleNext(now: now, zone: zone)
        } else {
            WatchCheck.cancelScheduled(now: now)
        }
    }

    /// Runs a round-robin batch of 3-5 oldest-due watches in the background, or remaining watches on app open.
    @discardableResult
    func checkDue(
        background: Bool,
        batchSize: Int = StandingWatchRules.defaultBackgroundBatchSize,
        now: Date = .now,
        zone: TimeZone = .current
    ) async -> [UUID] {
        guard !allPaused else { return [] }
        let today = Day(now, zone)
        let inputs = app.store.allStandingWatches.map { w -> StandingWatchRules.DueInput in
            let srcs = app.store.watchSources(for: w.id)
            return StandingWatchRules.DueInput(
                id: w.id,
                state: w.state,
                snoozedUntilDay: w.snoozedUntilDay,
                hasBackgroundSource: srcs.contains { $0.state == .on || $0.state == .failed },
                hasOnOpenSource: srcs.contains { $0.state == .onOpen },
                lastAttemptedAt: w.lastAttemptedAt,
                lastCheckedAt: w.lastCheckedAt,
                createdAt: w.createdAt
            )
        }
        let ids = background
            ? StandingWatchRules.dueWatchesForBackground(inputs, now: now, today: today, globalPaused: allPaused, batchSize: batchSize)
            : StandingWatchRules.dueWatchesOnOpen(inputs, now: now, today: today, globalPaused: allPaused)
        guard !ids.isEmpty else { return [] }

        let timed = RunLog.shared.took(.watching, way: background ? .background : .app, now: now)
        var checked: [UUID] = []
        for id in ids {
            if Task.isCancelled { break }
            await checkWatch(id, onOpen: !background, now: now, zone: zone)
            checked.append(id)
        }
        RunLog.shared.end(timed, Task.isCancelled ? .cut : .done, now: .now)
        if background { recheckSchedule(now: now, zone: zone) }
        return checked
    }

    // MARK: Single-watch check pipeline

    func checkWatch(_ id: UUID, onOpen: Bool = false, now: Date = .now, zone: TimeZone = .current) async {
        guard !allPaused, let watch = app.store.standingWatch(id) else { return }
        let today = Day(now, zone)
        if [.draft, .paused, .ended, .archived].contains(watch.state) { return }
        if StandingWatchRules.isSnoozed(watch.snoozedUntilDay, today: today) { return }
        if watch.state == .snoozed {
            watch.state = .on
            watch.snoozedUntilDay = ""
        }

        // Persist lastAttemptedAt BEFORE network work so a 30s expiration advances round-robin fairly.
        watch.lastAttemptedAt = now
        save()

        let sources = app.store.watchSources(for: id)
        var notices: [WatchNoticeEvent] = []
        var anySuccess = false

        // 1. Official page source
        for src in sources where src.kind == .page && src.state != .ended && (onOpen || src.state != .onOpen) {
            if Task.isCancelled { break }
            let hadEmptySnapshot = src.baselineEmpty || (src.localSnapshotData.isEmpty && !src.contentHash.isEmpty)
            let report = await checker.checkPageSource(
                urlString: src.url,
                etag: src.etag,
                modified: src.modified,
                oldContentHash: src.contentHash,
                oldSectionHashes: src.sectionHashes,
                oldSnapshot: src.localSections["__all__"] ?? "",
                hasDiscoveredFeed: !src.discoveredFeedUrl.isEmpty || !src.discoveredIndexUrl.isEmpty,
                obeyRobots: !onOpen,
                baseline: false,
                now: now,
                zone: zone
            )
            applyPageReport(src, report: report, today: today, now: now)
            if report.sourceOutcome == .ok || report.sourceOutcome == .notModified {
                anySuccess = true
                attachDiscoveredFeedIfNeeded(watch: watch, report: report)
            }

            if hadEmptySnapshot && report.sourceOutcome == .ok {
                src.baselineEmpty = false
                if report.isPostRestoreRebaseline {
                    app.store.context.insert(WatchEvent(
                        watchId: watch.id,
                        sourceId: src.id,
                        sourceKind: WatchEventSourceKind.official.rawValue,
                        level: .baseline,
                        title: "Baseline refreshed after restore",
                        summary: "Re-baselined silently.",
                        url: src.url,
                        checkedAt: now
                    ))
                }
                continue
            }

            if report.needsModel && !report.diffText.isEmpty {
                let pageKnown = src.canonicalUrl.isEmpty ? Set<String>() : Set([src.canonicalUrl])
                if let candidate = await evaluateAndGate(
                    watch: watch,
                    source: src,
                    sourceKind: .official,
                    untrustedDiff: report.diffText,
                    fetchedText: report.fullText,
                    verifiedNewUrls: [],
                    knownUrlsBefore: pageKnown,
                    dedupSeenUrls: [],
                    today: today,
                    now: now
                ) {
                    notices.append(candidate)
                }
            }
        }

        // 2. Discovered feed or parent blog index source (catches new posts even when original stays 304!)
        let currentSources = app.store.watchSources(for: id)
        let originalUrl = currentSources.first { $0.slot == .official }?.url ?? ""
        for src in currentSources where (src.kind == .feed || src.kind == .index) && src.state != .ended && (onOpen || src.state != .onOpen) {
            if Task.isCancelled { break }
            let seenBefore = Set(src.seenItemIds).union(watch.seenUrls)
            let report = await checker.checkFeedOrIndexSource(
                kind: src.kind,
                urlString: src.url,
                originalPageUrl: originalUrl,
                etag: src.etag,
                modified: src.modified,
                seenIds: seenBefore,
                obeyRobots: !onOpen,
                baseline: src.baselineEmpty,
                now: now,
                zone: zone
            )
            src.lastCheckedAt = now
            src.lastAttemptedAt = now
            src.lastStatus = report.httpCode
            if !report.etag.isEmpty { src.etag = report.etag }
            if !report.modified.isEmpty { src.modified = report.modified }
            updateSourceHealth(src, outcome: report.sourceOutcome, today: today, now: now)
            if report.sourceOutcome == .ok || report.sourceOutcome == .notModified {
                anySuccess = true
                src.lastSucceededAt = now
                if src.baselineEmpty {
                    src.baselineEmpty = false
                    recordSeenItems(report.feedItems, on: watch, source: src)
                    continue
                }
            }
            if report.needsModel && !report.newFeedItems.isEmpty {
                let verifiedUrls = report.newFeedItems.map { StandingWatchRules.canonicalUrl($0.url) }.filter { !$0.isEmpty }
                if let candidate = await evaluateAndGate(
                    watch: watch,
                    source: src,
                    sourceKind: .official,
                    untrustedDiff: report.diffText,
                    fetchedText: report.fullText,
                    verifiedNewUrls: verifiedUrls,
                    knownUrlsBefore: seenBefore,
                    dedupSeenUrls: seenBefore,
                    today: today,
                    now: now
                ) {
                    notices.append(candidate)
                }
                recordSeenItems(report.newFeedItems, on: watch, source: src)
            }
        }

        // 3. External search leg (topic, compound with explicit external slot, or entity status)
        let isHealth = healthLocked(watch)
        for src in app.store.watchSources(for: id) where src.kind == .search && src.state != .ended {
            if Task.isCancelled { break }
            guard StandingWatchRules.maySearchPublicly(inheritsHealthLock: isHealth, url: "") else { continue }
            let searchResult = await performSearch(src.query)
            src.lastCheckedAt = now
            src.lastAttemptedAt = now
            if searchResult.refused || searchResult.resting {
                updateSourceHealth(src, outcome: .transientFailure, today: today, now: now)
                continue
            }
            anySuccess = true
            src.lastSucceededAt = now
            src.state = .on
            src.consecutiveFailures = 0
            src.firstFailureAt = nil
            src.fault = ""

            let seenBefore = Set(watch.seenUrls)
            let freshHits = searchResult.hits.filter { hit in
                StandingWatchRules.isAllowedSearchHit(hit.url) && !seenBefore.contains(StandingWatchRules.canonicalUrl(hit.url))
            }
            if freshHits.isEmpty { continue }

            let snippetText = freshHits.prefix(6).map { hit in
                [hit.title, hit.date, hit.snippet, hit.url].filter { !$0.isEmpty }.joined(separator: " | ")
            }.joined(separator: "\n")
            var combinedText = snippetText
            var verifiedUrls = Set(freshHits.prefix(6).map { StandingWatchRules.canonicalUrl($0.url) }.filter { !$0.isEmpty })

            // Fetch at most 3 new pages directly (never third-party fallback readers).
            for hit in freshHits.prefix(StandingWatchRules.maxNewPagesPerSearchCheck) {
                if Task.isCancelled { break }
                let fetched = await checker.fetchDirect(urlString: hit.url, obeyRobots: !onOpen, now: now, zone: zone)
                if fetched.status == .ok, let u = URL(string: fetched.finalUrl.isEmpty ? hit.url : fetched.finalUrl) {
                    let ext = StandingWatchRules.extractMainText(html: fetched.decodedText, url: u)
                    if !ext.normalizedText.isEmpty {
                        combinedText += "\n\n" + String(ext.normalizedText.prefix(4_000))
                        verifiedUrls.insert(StandingWatchRules.canonicalUrl(u.absoluteString))
                    }
                }
            }

            if let candidate = await evaluateAndGate(
                watch: watch,
                source: src,
                sourceKind: .external,
                untrustedDiff: String(combinedText.prefix(StandingWatchRules.maxDiffBytes)),
                fetchedText: combinedText,
                verifiedNewUrls: Array(verifiedUrls),
                knownUrlsBefore: seenBefore,
                dedupSeenUrls: seenBefore,
                today: today,
                now: now
            ) {
                notices.append(candidate)
            }
            var updatedUrls = Set(watch.seenUrls)
            updatedUrls.formUnion(verifiedUrls)
            watch.seenUrls = Array(updatedUrls)
        }

        watch.lastCheckedAt = now
        if anySuccess {
            watch.lastSucceededAt = now
            watch.consecutiveFailures = 0
            watch.firstFailureAt = nil
            watch.fault = ""
        } else {
            watch.consecutiveFailures += 1
            if watch.firstFailureAt == nil { watch.firstFailureAt = now }
        }

        watch.unreadCount = app.store.watchEvents(for: watch.id).count { !$0.dismissed && $0.readAt == nil && $0.level != .baseline }
        watch.changedAt = now
        refreshAggregateState(watch, today: today, now: now)
        save()

        if !notices.isEmpty {
            await onNoticeEvents?(notices)
        }
    }

    // MARK: Internals

    private func evaluateAndGate(
        watch: StandingWatch,
        source: WatchSource,
        sourceKind: WatchEventSourceKind,
        untrustedDiff: String,
        fetchedText: String,
        verifiedNewUrls: [String],
        knownUrlsBefore: Set<String>,
        dedupSeenUrls: Set<String>,
        today: Day,
        now: Date
    ) async -> WatchNoticeEvent? {
        guard let evaluateHook else { return nil }
        modelCallCount += 1
        let req = WatchEvalRequest(
            watchTitle: watch.title,
            watchGoal: watch.goal,
            watchKind: watch.kind,
            slot: source.slot,
            sourceUrl: source.url,
            untrustedDiff: StandingWatchRules.fenceUntrusted(untrustedDiff),
            candidateUrls: verifiedNewUrls,
            toldSummaries: watch.toldSummaries,
            today: today
        )
        guard let answer = await evaluateHook(req) else { return nil }

        let title = answer.title.isEmpty ? watch.title : answer.title
        let fp = StandingWatchRules.fingerprint64("\(title) \(answer.summary)")
        if StandingWatchRules.isDuplicate(
            candidateUrl: answer.candidateUrl,
            candidateTitle: title,
            candidateSummary: answer.summary,
            candidateFingerprint: fp,
            sameEventScore: answer.sameEventScore,
            seenUrls: dedupSeenUrls,
            seenFingerprints: Set(watch.seenFingerprints),
            toldSummaries: watch.toldSummaries
        ) {
            return nil
        }

        let decision = StandingWatchRules.gate(
            candidate: StandingWatchRules.CandidateUpdate(
                summary: answer.summary,
                goalChance: answer.goalChance,
                actionChance: answer.actionChance,
                changeQuote: answer.changeQuote,
                actionQuote: answer.actionQuote,
                candidateUrl: answer.candidateUrl,
                pageDate: answer.pageDate,
                sameEventScore: answer.sameEventScore,
                terminalClaim: answer.terminalClaim
            ),
            fetchedText: fetchedText,
            verifiedNewUrls: Set(verifiedNewUrls),
            knownUrlsBefore: knownUrlsBefore,
            today: today,
            watchType: watch.kind
        )

        guard case .publish(let level, let quote, let actionQuote, let outUrl, let dueDay, let terminalState, _) = decision else {
            return nil
        }

        let finalUrl = outUrl.isEmpty ? source.url : outUrl
        let dedupKey = "\(StandingWatchRules.canonicalUrl(finalUrl))|\(fp)"
        let morningKey = StandingWatchRules.morningKey(watchId: watch.id.uuidString.lowercased(), dedupKey: dedupKey)

        let event = WatchEvent(
            watchId: watch.id,
            sourceId: source.id,
            sourceKind: sourceKind.rawValue,
            level: level,
            title: title,
            summary: answer.summary,
            quote: quote,
            actionQuote: actionQuote,
            url: finalUrl,
            pageDate: answer.pageDate,
            checkedAt: now,
            dueDay: dueDay,
            fingerprint: fp,
            dedupeKey: dedupKey,
            morningKey: morningKey
        )
        app.store.context.insert(event)

        if let terminalState {
            watch.terminalReason = terminalState
            watch.endedAt = now
            watch.state = .ended
        }

        var fps = watch.seenFingerprints
        if !fps.contains(fp) { fps.append(fp) }
        watch.seenFingerprints = fps
        if !outUrl.isEmpty {
            let canon = StandingWatchRules.canonicalUrl(outUrl)
            var urls = watch.seenUrls
            if !canon.isEmpty && !urls.contains(canon) { urls.append(canon) }
            watch.seenUrls = urls
        }
        watch.toldSummaries = StandingWatchRules.appendToldSummary(watch.toldSummaries, answer.summary.isEmpty ? title : answer.summary)

        return WatchNoticeEvent(
            watchId: watch.id,
            eventId: event.id,
            level: level,
            title: title,
            morningKey: morningKey,
            policy: watch.notifyMode,
            dueDay: dueDay,
            lockedTitle: StandingWatchRules.lockedNoticeTitle,
            lockedBody: StandingWatchRules.lockedNoticeBody
        )
    }

    private func performSearch(_ query: String) async -> WatchSearchOutcome {
        if let searchHook { return await searchHook(query) }
        let out = await app.searchWeb(query)
        return WatchSearchOutcome(hits: out.hits, refused: out.refused, resting: out.problem != nil)
    }

    private func applyPageReport(_ src: WatchSource, report: WatchCheck.SourceCheckReport, today: Day, now: Date) {
        src.lastCheckedAt = now
        src.lastAttemptedAt = now
        src.lastStatus = report.httpCode
        if !report.etag.isEmpty { src.etag = report.etag }
        if !report.modified.isEmpty { src.modified = report.modified }
        if !report.discoveredFeedUrl.isEmpty { src.discoveredFeedUrl = report.discoveredFeedUrl }
        if !report.discoveredIndexUrl.isEmpty { src.discoveredIndexUrl = report.discoveredIndexUrl }
        if report.sourceOutcome == .ok {
            src.contentHash = report.contentHash
            src.sectionHashes = report.sectionHashes
            src.localSections = report.snapshotText.isEmpty ? [:] : ["__all__": report.snapshotText]
            src.lastSucceededAt = now
        } else if report.sourceOutcome == .notModified {
            src.lastSucceededAt = now
        }
        updateSourceHealth(src, outcome: report.sourceOutcome, today: today, now: now)
    }

    private func updateSourceHealth(_ src: WatchSource, outcome: StandingWatchRules.SourceOutcome, today: Day, now: Date) {
        switch outcome {
        case .ok, .notModified:
            src.state = .on
            src.consecutiveFailures = 0
            src.firstFailureAt = nil
            src.goneSinceDay = ""
            src.fault = ""
        case .onOpen:
            src.state = .onOpen
            src.fault = "on_open"
        case .blocked:
            src.state = .blocked
            src.fault = "blocked"
        case .gone:
            if src.goneSinceDay.isEmpty {
                src.goneSinceDay = today.iso
            } else if StandingWatchRules.shouldEndGone(goneSinceDay: src.goneSinceDay, today: today) {
                src.state = .ended
                src.fault = "gone"
            }
        case .transientFailure:
            src.consecutiveFailures += 1
            if src.firstFailureAt == nil { src.firstFailureAt = now }
            if StandingWatchRules.shouldFlagFailed(consecutiveFailures: src.consecutiveFailures, firstFailureAt: src.firstFailureAt, now: now) {
                src.state = .failed
                src.fault = "failed"
            }
        }
    }

    private func attachDiscoveredFeedIfNeeded(watch: StandingWatch, report: WatchCheck.SourceCheckReport) {
        let existing = app.store.watchSources(for: watch.id)
        let targetUrl = !report.discoveredFeedUrl.isEmpty ? report.discoveredFeedUrl : report.discoveredIndexUrl
        let targetKind: WatchSourceKind = !report.discoveredFeedUrl.isEmpty ? .feed : .index
        guard !targetUrl.isEmpty else { return }
        let canon = StandingWatchRules.canonicalUrl(targetUrl)
        if existing.contains(where: { $0.canonicalUrl == canon }) { return }
        app.store.context.insert(WatchSource(watchId: watch.id, slot: .feed, kind: targetKind, url: targetUrl))
    }

    private func recordSeenItems(_ items: [FeedItem], on watch: StandingWatch, source: WatchSource) {
        let keys = WatchFeeds.seenKeys(of: items)
        var srcSeen = Set(source.seenItemIds)
        srcSeen.formUnion(keys)
        source.seenItemIds = Array(srcSeen)
        var watchUrls = Set(watch.seenUrls)
        watchUrls.formUnion(items.map { StandingWatchRules.canonicalUrl($0.url) }.filter { !$0.isEmpty })
        watch.seenUrls = Array(watchUrls)
    }

    private func refreshAggregateState(_ watch: StandingWatch, today: Day, now: Date) {
        let events = app.store.watchEvents(for: watch.id).filter { !$0.dismissed }
        let hasUnreadAction = events.contains { $0.level == .action && $0.doneAt == nil }
        let hasUnreadFyi = events.contains { $0.level == .fyi && $0.readAt == nil }
        let snapshots = app.store.watchSources(for: watch.id).map {
            StandingWatchRules.SourceSnapshot(slot: $0.slot, state: $0.state, consecutiveFailures: $0.consecutiveFailures, firstFailureAt: $0.firstFailureAt)
        }
        let agg = StandingWatchRules.aggregateState(
            watchType: watch.kind,
            current: watch.state,
            snoozedUntilDay: watch.snoozedUntilDay,
            today: today,
            sources: snapshots,
            hasUnreadAction: hasUnreadAction,
            hasUnreadFyi: hasUnreadFyi,
            terminalReason: watch.terminalReason,
            eventEndAt: watch.eventEndAt,
            now: now
        )
        watch.state = agg.state
        lastPartialSourceFailure[watch.id] = agg.partialSourceFailure
        if agg.ended && watch.endedAt == nil { watch.endedAt = now }
    }

    private func save() {
        try? app.store.context.save()
        bump()
    }

    private func bump() {
        revision += 1
    }
}
