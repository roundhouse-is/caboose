import Foundation
import SwiftData

/// Backup layout aligned with Android `WatchCopy` (`BackupDoc.watches`).
/// Keeps config, URLs, compact SHA-256 hashes, short verified quotes, and last-20 summaries ONLY.
/// Never writes raw HTML or `baselineSnapshot` / local snapshot text to backups.
nonisolated struct WatchCopy: Codable, Equatable, Sendable {
    struct Watch: Codable, Equatable, Sendable {
        var id: Int
        var title: String
        var goal: String
        var kind: String
        var state: String
        var notifyPolicy: String = WatchNotifyMode.essential.rawValue
        var followUpMode: String = WatchFollowUpMode.report.rawValue
        var externalEnabled: Bool = false
        var snoozeUntil: Int = 0
        var eventStartAt: Int = 0
        var eventEndAt: Int = 0
        var eventDayChecks: Bool = false
        var terminalState: String = ""
        var chatId: String? = nil
        var folderId: Int = 0
        var stillAt: Int = 0
        var createdAt: Int
        var updatedAt: Int
        var lastAttemptedAt: Int = 0
        var lastCheckedAt: Int = 0
        var endedAt: Int = 0
        var lastRunState: String = ""
        var consecutiveFailures: Int = 0
        var firstFailureAt: Int = 0
        var toldSummariesJson: String = "[]"
        var seenUrlsJson: String = "[]"
        var seenFingerprintsJson: String = "[]"
        /// Matches Android `WatchRow.entityStatusJson` (`{"facts":[...],"checkedAt":<ms>}`).
        var entityStatusJson: String = ""

        init(
            id: Int,
            title: String,
            goal: String,
            kind: String,
            state: String,
            notifyPolicy: String = WatchNotifyMode.essential.rawValue,
            followUpMode: String = WatchFollowUpMode.report.rawValue,
            externalEnabled: Bool = false,
            snoozeUntil: Int = 0,
            eventStartAt: Int = 0,
            eventEndAt: Int = 0,
            eventDayChecks: Bool = false,
            terminalState: String = "",
            chatId: String? = nil,
            folderId: Int = 0,
            stillAt: Int = 0,
            createdAt: Int,
            updatedAt: Int,
            lastAttemptedAt: Int = 0,
            lastCheckedAt: Int = 0,
            endedAt: Int = 0,
            lastRunState: String = "",
            consecutiveFailures: Int = 0,
            firstFailureAt: Int = 0,
            toldSummariesJson: String = "[]",
            seenUrlsJson: String = "[]",
            seenFingerprintsJson: String = "[]",
            entityStatusJson: String = ""
        ) {
            self.id = id
            self.title = title
            self.goal = goal
            self.kind = kind
            self.state = state
            self.notifyPolicy = notifyPolicy
            self.followUpMode = followUpMode
            self.externalEnabled = externalEnabled
            self.snoozeUntil = snoozeUntil
            self.eventStartAt = eventStartAt
            self.eventEndAt = eventEndAt
            self.eventDayChecks = eventDayChecks
            self.terminalState = terminalState
            self.chatId = chatId
            self.folderId = folderId
            self.stillAt = stillAt
            self.createdAt = createdAt
            self.updatedAt = updatedAt
            self.lastAttemptedAt = lastAttemptedAt
            self.lastCheckedAt = lastCheckedAt
            self.endedAt = endedAt
            self.lastRunState = lastRunState
            self.consecutiveFailures = consecutiveFailures
            self.firstFailureAt = firstFailureAt
            self.toldSummariesJson = toldSummariesJson
            self.seenUrlsJson = seenUrlsJson
            self.seenFingerprintsJson = seenFingerprintsJson
            self.entityStatusJson = entityStatusJson
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            id = try c.decode(Int.self, forKey: .id)
            title = try c.decode(String.self, forKey: .title)
            goal = try c.decode(String.self, forKey: .goal)
            kind = try c.decode(String.self, forKey: .kind)
            state = try c.decode(String.self, forKey: .state)
            notifyPolicy = try c.decodeIfPresent(String.self, forKey: .notifyPolicy) ?? WatchNotifyMode.essential.rawValue
            followUpMode = try c.decodeIfPresent(String.self, forKey: .followUpMode) ?? WatchFollowUpMode.report.rawValue
            externalEnabled = try c.decodeIfPresent(Bool.self, forKey: .externalEnabled) ?? false
            snoozeUntil = try c.decodeIfPresent(Int.self, forKey: .snoozeUntil) ?? 0
            eventStartAt = try c.decodeIfPresent(Int.self, forKey: .eventStartAt) ?? 0
            eventEndAt = try c.decodeIfPresent(Int.self, forKey: .eventEndAt) ?? 0
            eventDayChecks = try c.decodeIfPresent(Bool.self, forKey: .eventDayChecks) ?? false
            terminalState = try c.decodeIfPresent(String.self, forKey: .terminalState) ?? ""
            chatId = try c.decodeIfPresent(String.self, forKey: .chatId)
            folderId = try c.decodeIfPresent(Int.self, forKey: .folderId) ?? 0
            stillAt = try c.decodeIfPresent(Int.self, forKey: .stillAt) ?? 0
            createdAt = try c.decode(Int.self, forKey: .createdAt)
            updatedAt = try c.decode(Int.self, forKey: .updatedAt)
            lastAttemptedAt = try c.decodeIfPresent(Int.self, forKey: .lastAttemptedAt) ?? 0
            lastCheckedAt = try c.decodeIfPresent(Int.self, forKey: .lastCheckedAt) ?? 0
            endedAt = try c.decodeIfPresent(Int.self, forKey: .endedAt) ?? 0
            lastRunState = try c.decodeIfPresent(String.self, forKey: .lastRunState) ?? ""
            consecutiveFailures = try c.decodeIfPresent(Int.self, forKey: .consecutiveFailures) ?? 0
            firstFailureAt = try c.decodeIfPresent(Int.self, forKey: .firstFailureAt) ?? 0
            toldSummariesJson = try c.decodeIfPresent(String.self, forKey: .toldSummariesJson) ?? "[]"
            seenUrlsJson = try c.decodeIfPresent(String.self, forKey: .seenUrlsJson) ?? "[]"
            seenFingerprintsJson = try c.decodeIfPresent(String.self, forKey: .seenFingerprintsJson) ?? "[]"
            entityStatusJson = try c.decodeIfPresent(String.self, forKey: .entityStatusJson) ?? ""
        }
    }

    struct Source: Codable, Equatable, Sendable {
        var id: Int
        var watchId: Int
        var slot: String
        var kind: String? = nil
        var url: String = ""
        var query: String = ""
        var discoveredFeedUrl: String = ""
        var discoveredIndexUrl: String = ""
        var state: String = WatchSourceState.on.rawValue
        var etag: String = ""
        var lastModified: String = ""
        var contentHash: String = ""
        var sectionHashesJson: String = "{}"
        /// Always empty in backups; restore sets `baselineEmpty = true` for silent re-baseline + last-20 check.
        var baselineSnapshot: String = ""
        var seenItemIdsJson: String = "[]"
        var goneSinceDay: String = ""
        var consecutiveFailures: Int = 0
        var firstFailureAt: Int = 0
        var lastCheckedAt: Int = 0
        var lastAttemptedAt: Int = 0
        var lastFault: String = ""
    }

    struct Event: Codable, Equatable, Sendable {
        var id: Int
        var watchId: Int
        var sourceId: Int = 0
        var kind: String
        var sourceKind: String
        var title: String
        var quote: String = ""
        var actionQuote: String = ""
        var url: String = ""
        var host: String = ""
        var pageDate: String = ""
        var checkedAt: Int
        var dueDay: String = ""
        var dedupKey: String = ""
        var fingerprint: String = ""
        var morningKey: String = ""
        var readAt: Int = 0
        var doneAt: Int = 0
        var notifiedAt: Int = 0
        var followUpJson: String = ""
        /// Matches Android `WatchEventRow.entityFactsJson` (`[{"label":"...","value":"..."}]`).
        var entityFactsJson: String = ""

        init(
            id: Int,
            watchId: Int,
            sourceId: Int = 0,
            kind: String,
            sourceKind: String,
            title: String,
            quote: String = "",
            actionQuote: String = "",
            url: String = "",
            host: String = "",
            pageDate: String = "",
            checkedAt: Int,
            dueDay: String = "",
            dedupKey: String = "",
            fingerprint: String = "",
            morningKey: String = "",
            readAt: Int = 0,
            doneAt: Int = 0,
            notifiedAt: Int = 0,
            followUpJson: String = "",
            entityFactsJson: String = ""
        ) {
            self.id = id
            self.watchId = watchId
            self.sourceId = sourceId
            self.kind = kind
            self.sourceKind = sourceKind
            self.title = title
            self.quote = quote
            self.actionQuote = actionQuote
            self.url = url
            self.host = host
            self.pageDate = pageDate
            self.checkedAt = checkedAt
            self.dueDay = dueDay
            self.dedupKey = dedupKey
            self.fingerprint = fingerprint
            self.morningKey = morningKey
            self.readAt = readAt
            self.doneAt = doneAt
            self.notifiedAt = notifiedAt
            self.followUpJson = followUpJson
            self.entityFactsJson = entityFactsJson
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            id = try c.decode(Int.self, forKey: .id)
            watchId = try c.decode(Int.self, forKey: .watchId)
            sourceId = try c.decodeIfPresent(Int.self, forKey: .sourceId) ?? 0
            kind = try c.decode(String.self, forKey: .kind)
            sourceKind = try c.decode(String.self, forKey: .sourceKind)
            title = try c.decode(String.self, forKey: .title)
            quote = try c.decodeIfPresent(String.self, forKey: .quote) ?? ""
            actionQuote = try c.decodeIfPresent(String.self, forKey: .actionQuote) ?? ""
            url = try c.decodeIfPresent(String.self, forKey: .url) ?? ""
            host = try c.decodeIfPresent(String.self, forKey: .host) ?? ""
            pageDate = try c.decodeIfPresent(String.self, forKey: .pageDate) ?? ""
            checkedAt = try c.decode(Int.self, forKey: .checkedAt)
            dueDay = try c.decodeIfPresent(String.self, forKey: .dueDay) ?? ""
            dedupKey = try c.decodeIfPresent(String.self, forKey: .dedupKey) ?? ""
            fingerprint = try c.decodeIfPresent(String.self, forKey: .fingerprint) ?? ""
            morningKey = try c.decodeIfPresent(String.self, forKey: .morningKey) ?? ""
            readAt = try c.decodeIfPresent(Int.self, forKey: .readAt) ?? 0
            doneAt = try c.decodeIfPresent(Int.self, forKey: .doneAt) ?? 0
            notifiedAt = try c.decodeIfPresent(Int.self, forKey: .notifiedAt) ?? 0
            followUpJson = try c.decodeIfPresent(String.self, forKey: .followUpJson) ?? ""
            entityFactsJson = try c.decodeIfPresent(String.self, forKey: .entityFactsJson) ?? ""
        }
    }

    var watches: [Watch] = []
    var sources: [Source] = []
    var events: [Event] = []

    private static func encodeList(_ items: [String], max: Int) -> String {
        var out: [String] = []
        var seen = Set<String>()
        for item in items where !item.isEmpty && seen.insert(item).inserted { out.append(item) }
        let capped = Array(out.suffix(max))
        return (try? JSONEncoder().encode(capped)).map { String(decoding: $0, as: UTF8.self) } ?? "[]"
    }

    private static func decodeList(_ raw: String) -> [String] {
        guard !raw.isEmpty, raw != "[]", let d = raw.data(using: .utf8) else { return [] }
        return (try? JSONDecoder().decode([String].self, from: d)) ?? []
    }

    private static func encodeHashes(_ map: [String: String]) -> String {
        let capped = StandingWatchRules.capSectionHashes(map)
        return (try? JSONEncoder().encode(capped)).map { String(decoding: $0, as: UTF8.self) } ?? "{}"
    }

    private static func decodeHashes(_ raw: String) -> [String: String] {
        guard !raw.isEmpty, raw != "{}", let d = raw.data(using: .utf8) else { return [:] }
        return (try? JSONDecoder().decode([String: String].self, from: d)) ?? [:]
    }

    private struct EntityStatusPayload: Codable {
        var facts: [WatchStatusFact] = []
        var checkedAt: Int = 0

        private enum CodingKeys: String, CodingKey {
            case facts, checkedAt
        }

        init(facts: [WatchStatusFact] = [], checkedAt: Int = 0) {
            self.facts = facts
            self.checkedAt = checkedAt
        }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            self.facts = try c.decodeIfPresent([WatchStatusFact].self, forKey: .facts) ?? []
            self.checkedAt = try c.decodeIfPresent(Int.self, forKey: .checkedAt) ?? 0
        }
    }

    private static func encodeEntityStatus(_ facts: [WatchStatusFact], checkedAt: Date?) -> String {
        let clean = StandingWatchRules.sanitizeStatusFacts(facts)
        guard !clean.isEmpty,
              let d = try? JSONEncoder().encode(EntityStatusPayload(facts: clean, checkedAt: max(0, checkedAt?.milliseconds ?? 0))) else {
            return ""
        }
        return String(decoding: d, as: UTF8.self)
    }

    private static func decodeEntityStatus(_ raw: String) -> (facts: [WatchStatusFact], checkedAt: Date?) {
        guard !raw.isEmpty, let d = raw.data(using: .utf8),
              let decoded = try? JSONDecoder().decode(EntityStatusPayload.self, from: d) else {
            return ([], nil)
        }
        let clean = StandingWatchRules.sanitizeStatusFacts(decoded.facts)
        guard !clean.isEmpty else { return ([], nil) }
        return (clean, decoded.checkedAt > 0 ? Date(milliseconds: decoded.checkedAt) : nil)
    }

    private static func encodeFacts(_ facts: [WatchStatusFact]) -> String {
        let clean = StandingWatchRules.sanitizeStatusFacts(facts)
        guard !clean.isEmpty, let d = try? JSONEncoder().encode(clean) else { return "" }
        return String(decoding: d, as: UTF8.self)
    }

    private static func decodeFacts(_ raw: String) -> [WatchStatusFact] {
        guard !raw.isEmpty, raw != "[]", let d = raw.data(using: .utf8),
              let decoded = try? JSONDecoder().decode([WatchStatusFact].self, from: d) else { return [] }
        return StandingWatchRules.sanitizeStatusFacts(decoded)
    }

    @MainActor static func of(_ store: Store, zone: TimeZone = .current) -> WatchCopy? {
        let allWatches = Array(store.allStandingWatches.reversed())
        guard !allWatches.isEmpty else { return nil }
        let codeOf = Dictionary(store.shelf.map { ($0.id, $0.code) }, uniquingKeysWith: { a, _ in a })
        var out = WatchCopy()
        var watchIds: [UUID: Int] = [:]
        var sourceIds: [UUID: Int] = [:]

        for (idx, w) in allWatches.enumerated() {
            let wid = idx + 1
            watchIds[w.id] = wid
            let snoozeMs = Day(w.snoozedUntilDay).map { Moment($0, 0).date(zone).milliseconds } ?? 0
            out.watches.append(Watch(
                id: wid,
                title: w.title,
                goal: w.goal,
                kind: w.kindName,
                state: w.stateName,
                notifyPolicy: w.notifyModeName,
                followUpMode: w.followUpModeName,
                externalEnabled: w.externalEnabled,
                snoozeUntil: snoozeMs,
                eventStartAt: w.eventAt?.milliseconds ?? 0,
                eventEndAt: w.eventEndAt?.milliseconds ?? 0,
                eventDayChecks: false,
                terminalState: w.terminalReasonName,
                chatId: w.chatId?.uuidString.lowercased(),
                folderId: w.folderId.flatMap { codeOf[$0] } ?? 0,
                stillAt: w.stillAt?.milliseconds ?? 0,
                createdAt: w.createdAt.milliseconds,
                updatedAt: w.changedAt.milliseconds,
                lastAttemptedAt: w.lastAttemptedAt?.milliseconds ?? 0,
                lastCheckedAt: w.lastCheckedAt?.milliseconds ?? 0,
                endedAt: w.endedAt?.milliseconds ?? 0,
                lastRunState: w.fault,
                consecutiveFailures: w.consecutiveFailures,
                firstFailureAt: w.firstFailureAt?.milliseconds ?? 0,
                toldSummariesJson: encodeList(w.toldSummaries, max: StandingWatchRules.maxToldSummaries),
                seenUrlsJson: encodeList(w.seenUrls, max: StandingWatchRules.maxSeenUrls),
                seenFingerprintsJson: encodeList(w.seenFingerprints, max: StandingWatchRules.maxSeenFingerprints),
                entityStatusJson: encodeEntityStatus(w.statusFacts, checkedAt: w.statusCheckedAt)
            ))
        }

        let allSources = store.allWatchSources
        var companionSeenByWatch: [UUID: [String]] = [:]
        for s in allSources where s.kind == .feed || s.kind == .index {
            companionSeenByWatch[s.watchId, default: []].append(contentsOf: s.seenItemIds)
        }

        var nextSourceId = 1
        for s in allSources {
            guard let wid = watchIds[s.watchId] else { continue }
            let sid = nextSourceId
            nextSourceId += 1
            sourceIds[s.id] = sid
            let combinedSeen = s.slot == .official
                ? s.seenItemIds + (companionSeenByWatch[s.watchId] ?? [])
                : s.seenItemIds
            out.sources.append(Source(
                id: sid,
                watchId: wid,
                slot: s.slotName,
                kind: s.kindName,
                url: s.url,
                query: s.query,
                discoveredFeedUrl: s.discoveredFeedUrl,
                discoveredIndexUrl: s.discoveredIndexUrl,
                state: s.stateName,
                etag: s.etag,
                lastModified: s.modified,
                contentHash: s.contentHash,
                sectionHashesJson: encodeHashes(s.sectionHashes),
                baselineSnapshot: "",
                seenItemIdsJson: encodeList(combinedSeen, max: StandingWatchRules.maxSeenUrls),
                goneSinceDay: s.goneSinceDay,
                consecutiveFailures: s.consecutiveFailures,
                firstFailureAt: s.firstFailureAt?.milliseconds ?? 0,
                lastCheckedAt: s.lastCheckedAt?.milliseconds ?? 0,
                lastAttemptedAt: s.lastAttemptedAt?.milliseconds ?? 0,
                lastFault: s.fault
            ))
        }

        var nextEventId = 1
        for e in store.allWatchEvents.reversed() {
            guard let wid = watchIds[e.watchId] else { continue }
            out.events.append(Event(
                id: nextEventId,
                watchId: wid,
                sourceId: e.sourceId.flatMap { sourceIds[$0] } ?? 0,
                kind: e.levelName,
                sourceKind: e.sourceKind,
                title: String(e.title.prefix(200)),
                quote: String(e.quote.prefix(StandingWatchRules.maxQuoteChars)),
                actionQuote: String(e.actionQuote.prefix(StandingWatchRules.maxQuoteChars)),
                url: e.url,
                host: e.host,
                pageDate: e.pageDate,
                checkedAt: e.checkedAt.milliseconds,
                dueDay: e.dueDay,
                dedupKey: e.dedupeKey,
                fingerprint: e.fingerprint,
                morningKey: e.morningKey,
                readAt: e.readAt?.milliseconds ?? 0,
                doneAt: e.doneAt?.milliseconds ?? 0,
                notifiedAt: e.notifiedAt?.milliseconds ?? 0,
                followUpJson: e.followUpData.isEmpty ? "" : String(decoding: e.followUpData, as: UTF8.self),
                entityFactsJson: encodeFacts(e.statusFacts)
            ))
            nextEventId += 1
        }

        return out.watches.isEmpty ? nil : out
    }

    @MainActor func restore(into store: Store, folders: [Folder], chats: [String: UUID], zone: TimeZone = .current) {
        for e in store.allWatchEvents { store.context.delete(e) }
        for s in store.allWatchSources { store.context.delete(s) }
        for w in store.allStandingWatches { store.context.delete(w) }

        let byCode = Dictionary(folders.map { ($0.code, $0.id) }, uniquingKeysWith: { a, _ in a })
        var watchById: [Int: StandingWatch] = [:]
        var sourceById: [Int: WatchSource] = [:]

        for w in watches {
            let watchKind = StandingWatchType(rawValue: w.kind) ?? .page
            let snoozeIso = w.snoozeUntil > 0 ? Day(Date(milliseconds: w.snoozeUntil), zone).iso : ""
            let entityStatus: (facts: [WatchStatusFact], checkedAt: Date?) = watchKind == .entity
                ? Self.decodeEntityStatus(w.entityStatusJson)
                : ([], nil)
            let model = StandingWatch(
                title: w.title,
                goal: w.goal,
                kind: watchKind,
                state: StandingWatchState(rawValue: w.state) ?? .on,
                notifyMode: WatchNotifyMode(rawValue: w.notifyPolicy) ?? .essential,
                followUpMode: WatchFollowUpMode(rawValue: w.followUpMode) ?? .report,
                externalEnabled: w.externalEnabled,
                chatId: w.chatId.flatMap { chats[$0] ?? UUID(uuidString: $0) },
                folderId: w.folderId > 0 ? byCode[w.folderId] : nil,
                eventAt: w.eventStartAt > 0 ? Date(milliseconds: w.eventStartAt) : nil,
                eventEndAt: w.eventEndAt > 0 ? Date(milliseconds: w.eventEndAt) : nil,
                terminalReason: w.terminalState.isEmpty ? nil : WatchTerminalReason(rawValue: w.terminalState),
                snoozedUntilDay: snoozeIso,
                createdAt: Date(milliseconds: w.createdAt),
                changedAt: Date(milliseconds: w.updatedAt),
                lastCheckedAt: w.lastCheckedAt > 0 ? Date(milliseconds: w.lastCheckedAt) : nil,
                lastAttemptedAt: w.lastAttemptedAt > 0 ? Date(milliseconds: w.lastAttemptedAt) : nil,
                consecutiveFailures: w.consecutiveFailures,
                firstFailureAt: w.firstFailureAt > 0 ? Date(milliseconds: w.firstFailureAt) : nil,
                fault: w.lastRunState,
                endedAt: w.endedAt > 0 ? Date(milliseconds: w.endedAt) : nil,
                stillAt: w.stillAt > 0 ? Date(milliseconds: w.stillAt) : nil,
                statusFacts: entityStatus.facts,
                statusCheckedAt: entityStatus.checkedAt
            )
            model.toldSummaries = Self.decodeList(w.toldSummariesJson)
            model.seenUrls = Self.decodeList(w.seenUrlsJson)
            model.seenFingerprints = Self.decodeList(w.seenFingerprintsJson)
            store.context.insert(model)
            watchById[w.id] = model
        }

        var restoredSources: [WatchSource] = []
        for s in sources {
            guard let watch = watchById[s.watchId] else { continue }
            let resolvedKind: WatchSourceKind = s.kind.flatMap(WatchSourceKind.init) ?? (
                s.slot == WatchSourceSlot.external.rawValue ? .search : (s.slot == WatchSourceSlot.feed.rawValue ? .feed : .page)
            )
            // Backups omit baselineSnapshot/raw HTML; flag baselineEmpty so restore re-baselines silently.
            let model = WatchSource(
                watchId: watch.id,
                slot: WatchSourceSlot(rawValue: s.slot) ?? .official,
                kind: resolvedKind,
                url: s.url,
                query: s.query,
                discoveredFeedUrl: s.discoveredFeedUrl,
                discoveredIndexUrl: s.discoveredIndexUrl,
                state: WatchSourceState(rawValue: s.state) ?? .on,
                etag: s.etag,
                modified: s.lastModified,
                contentHash: s.contentHash,
                lastCheckedAt: s.lastCheckedAt > 0 ? Date(milliseconds: s.lastCheckedAt) : nil,
                lastAttemptedAt: s.lastAttemptedAt > 0 ? Date(milliseconds: s.lastAttemptedAt) : nil,
                consecutiveFailures: s.consecutiveFailures,
                firstFailureAt: s.firstFailureAt > 0 ? Date(milliseconds: s.firstFailureAt) : nil,
                goneSinceDay: s.goneSinceDay,
                fault: s.lastFault,
                baselineEmpty: true
            )
            model.sectionHashes = Self.decodeHashes(s.sectionHashesJson)
            model.seenItemIds = Self.decodeList(s.seenItemIdsJson)
            store.context.insert(model)
            sourceById[s.id] = model
            restoredSources.append(model)
        }

        // Android stores discoveredFeedUrl/discoveredIndexUrl on the official source without a separate feed row.
        var existingByWatch: [UUID: Set<String>] = [:]
        for src in restoredSources where !src.canonicalUrl.isEmpty {
            existingByWatch[src.watchId, default: []].insert(src.canonicalUrl)
        }
        for src in restoredSources where src.slot == .official {
            let companionUrl = !src.discoveredFeedUrl.isEmpty ? src.discoveredFeedUrl : src.discoveredIndexUrl
            let companionKind: WatchSourceKind = !src.discoveredFeedUrl.isEmpty ? .feed : .index
            guard !companionUrl.isEmpty else { continue }
            let canon = StandingWatchRules.canonicalUrl(companionUrl)
            guard !canon.isEmpty, existingByWatch[src.watchId, default: []].insert(canon).inserted else { continue }
            let companion = WatchSource(
                watchId: src.watchId,
                slot: .feed,
                kind: companionKind,
                url: companionUrl,
                baselineEmpty: true
            )
            companion.seenItemIds = src.seenItemIds
            store.context.insert(companion)
        }

        var unreadByWatch: [UUID: Int] = [:]
        for e in events {
            guard let watch = watchById[e.watchId] else { continue }
            let level = WatchEventLevel(rawValue: e.kind) ?? .fyi
            let model = WatchEvent(
                watchId: watch.id,
                sourceId: e.sourceId > 0 ? sourceById[e.sourceId]?.id : nil,
                sourceKind: e.sourceKind,
                level: level,
                title: String(e.title.prefix(200)),
                quote: String(e.quote.prefix(StandingWatchRules.maxQuoteChars)),
                actionQuote: String(e.actionQuote.prefix(StandingWatchRules.maxQuoteChars)),
                url: e.url,
                host: e.host,
                pageDate: e.pageDate,
                checkedAt: Date(milliseconds: e.checkedAt),
                dueDay: e.dueDay,
                fingerprint: e.fingerprint,
                dedupeKey: e.dedupKey,
                morningKey: e.morningKey,
                notifiedAt: e.notifiedAt > 0 ? Date(milliseconds: e.notifiedAt) : nil,
                readAt: e.readAt > 0 ? Date(milliseconds: e.readAt) : nil,
                doneAt: e.doneAt > 0 ? Date(milliseconds: e.doneAt) : nil,
                statusFacts: watch.kind == .entity ? Self.decodeFacts(e.entityFactsJson) : []
            )
            if !e.followUpJson.isEmpty,
               let d = e.followUpJson.data(using: .utf8),
               let decoded = try? JSONDecoder().decode(WatchFollowUpResult.self, from: d) {
                model.followUp = decoded
            }
            store.context.insert(model)
            if model.readAt == nil && level != .baseline {
                unreadByWatch[watch.id, default: 0] += 1
            }
        }
        for watch in watchById.values {
            watch.unreadCount = unreadByWatch[watch.id, default: 0]
        }
    }
}
