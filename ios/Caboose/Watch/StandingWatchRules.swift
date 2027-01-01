import CryptoKit
import Foundation

/// Pure standing-watch rules aligned with Android (`WatchRulesCore.kt`, `WatchTextNorm.kt`, `watch-rules.json`).
/// Zero SwiftData, network, or UI dependencies.
nonisolated enum StandingWatchRules {
    static let maxActiveWatches = 15
    static let thinTextChars = 200
    static let maxDiffBytes = 30 * 1024
    static let maxSnapshotBytes = 64 * 1024
    static let maxSectionHashesBytes = 64 * 1024
    static let maxQuoteChars = 400
    static let maxQueryChars = 400
    static let maxEntityFacts = 3
    static let maxEntityFactLabelChars = 24
    static let maxEntityFactValueChars = 48
    static let maxToldSummaries = 20
    static let maxSeenFingerprints = 200
    static let maxSeenUrls = 200
    static let maxNewPagesPerSearchCheck = 3
    static let minBackgroundBatchSize = 3
    static let maxBackgroundBatchSize = 5
    static let defaultBackgroundBatchSize = 4
    static let iosPlannedNoticesCeiling = 64
    static let quietStartHour = 22
    static let quietEndHour = 7
    static let quietStartMinute = quietStartHour * 60
    static let quietEndMinute = quietEndHour * 60
    static let failureCountThreshold = 3
    static let failureDurationSeconds: TimeInterval = 48 * 3600
    static let eventAutoEndHoursAfter = 24
    static let archiveAfterDays = 7
    static let openRefreshSeconds: TimeInterval = 12 * 3600
    static let dailyPollSeconds: TimeInterval = 20 * 3600
    static let decisionThreshold = WatchRules.sure
    static let sameEventThreshold = 0.7
    static let fingerprintHammingLimit = 4
    static let titleJaccardLimit = 0.85

    static let lockedNoticeTitle = "Caboose"
    static let lockedNoticeBody = "An update from your watches. Unlock to view."
    static let tempChatRefusal = "Watches need a saved chat, so this temporary chat cannot keep one. Copy the link into a saved chat to start watching."
    static let tempChatProseRule = "In a temporary chat, standing watches are unavailable. Answer in plain prose that watches need a saved chat."
    static let cadenceDisclaimer = "No live gate or belt alerts. On iPhone, checks run when the app refreshes or opens."

    // MARK: Cap & initial source slots

    static func canAddWatch(activeCount: Int) -> Bool {
        activeCount < maxActiveWatches
    }

    enum StartOrigin: String, Equatable, Sendable {
        case chat
        case shareChip = "share_chip"
        case hubAdd = "hub_add"
    }

    enum StartConsent: String, Equatable, Sendable {
        case draftAskFirst = "draft_ask_first"
        case autoStartWithUndo = "auto_start_with_undo"
        case startWithUndo = "start_with_undo"
    }

    struct StartRequest: Equatable, Sendable {
        var title: String
        var goal: String
        var url: String = ""
        var query: String = ""
        var isEntity: Bool = false
        var includeExternalNews: Bool = false
        var origin: StartOrigin = .chat
        var autoMode: Bool = false
        var toolAlways: Bool = false
        var temporaryChat: Bool = false
        var activeNonPriceCount: Int = 0
        var capsAllowsWeb: Bool = true
        var modelsLoaded: Bool = true
        var existingFolderTracker: String? = nil
    }

    struct PlannedSource: Equatable, Sendable {
        var slot: WatchSourceSlot
        var kind: WatchSourceKind
        var url: String = ""
        var query: String = ""
    }

    enum StartPlan: Equatable, Sendable {
        case ready(kind: StandingWatchType, consent: StartConsent, autoModeBadge: Bool, externalEnabled: Bool, sources: [PlannedSource], startPollingImmediately: Bool)
        case tempChatProse(message: String)
        case linkExistingTracker(trackerName: String, message: String)
        case blockedByCapability(blocker: String)
        case capReached(limit: Int)
    }

    /// ADR 0003 start planning, Invariant 2 (never refuse when model list is unloaded),
    /// overlap rule (link existing folder tracker), and URL-only privacy default.
    static func planStart(_ req: StartRequest) -> StartPlan {
        if req.temporaryChat {
            return .tempChatProse(message: tempChatRefusal)
        }
        if let tracker = req.existingFolderTracker?.trimmingCharacters(in: .whitespacesAndNewlines), !tracker.isEmpty {
            return .linkExistingTracker(trackerName: tracker, message: "Already tracked in \(tracker).")
        }
        if req.modelsLoaded && !req.capsAllowsWeb {
            return .blockedByCapability(blocker: "Web reading and search are unavailable right now. Turn on web search or check your server settings.")
        }
        if !canAddWatch(activeCount: req.activeNonPriceCount) {
            return .capReached(limit: maxActiveWatches)
        }

        let trimmedUrl = req.url.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanUrl = trimmedUrl.isEmpty ? "" : cleanUrl(trimmedUrl)
        let cleanQuery = String(req.query.trimmingCharacters(in: .whitespacesAndNewlines).prefix(maxQueryChars))
        let wantExternal = req.isEntity || cleanUrl.isEmpty || req.includeExternalNews || !cleanQuery.isEmpty
        let kind: StandingWatchType = req.isEntity ? .entity : (!cleanUrl.isEmpty && wantExternal ? .compound : (!cleanUrl.isEmpty ? .page : .topic))

        var sources: [PlannedSource] = []
        if !cleanUrl.isEmpty {
            sources.append(PlannedSource(slot: .official, kind: .page, url: cleanUrl))
        }
        if wantExternal {
            let q = cleanQuery.isEmpty ? buildSearchQuery(title: req.title, goal: req.goal) : cleanQuery
            if !q.isEmpty {
                sources.append(PlannedSource(slot: .external, kind: .search, query: q))
            }
        }

        let consent: StartConsent = switch req.origin {
        case .shareChip, .hubAdd: .startWithUndo
        case .chat: (req.autoMode || req.toolAlways) ? .autoStartWithUndo : .draftAskFirst
        }
        return .ready(
            kind: kind,
            consent: consent,
            autoModeBadge: req.origin == .chat && (req.autoMode || req.toolAlways),
            externalEnabled: wantExternal && !cleanUrl.isEmpty,
            sources: sources,
            startPollingImmediately: consent != .draftAskFirst
        )
    }

    static func buildSearchQuery(title: String, goal: String) -> String {
        let joined = [title, goal]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        return String(joined.split(whereSeparator: \.isWhitespace).joined(separator: " ").prefix(maxQueryChars))
    }

    // MARK: URL canonicalization, safety, and privacy

    private static let trackingParams: Set<String> = [
        "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "gad_source", "gad_campaignid",
        "fbclid", "msclkid", "yclid", "ttclid", "twclid", "igshid", "li_fat_id", "srsltid",
        "mc_cid", "mc_eid", "mkt_tok", "_ga", "_gl", "_hsenc", "_hsmi", "irclickid",
        "cjevent", "s_kwcid", "_trkparms", "_trksid", "click_key", "click_sum",
    ]

    static func canonicalUrl(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        return FoundLinks.key(trimmed)
    }

    /// Strips fragment and tracking query parameters (`utm_*`, `fbclid`, `gclid`, etc.), keeping sorted query params.
    static func cleanUrl(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard var comps = URLComponents(string: trimmed) else { return trimmed }
        comps.fragment = nil
        if let items = comps.queryItems {
            let kept = items
                .filter { item in
                    let lower = item.name.lowercased()
                    return !lower.hasPrefix("utm_") && !trackingParams.contains(lower)
                }
                .sorted { ($0.name, $0.value ?? "") < ($1.name, $1.value ?? "") }
            comps.queryItems = kept.isEmpty ? nil : kept
        }
        return comps.url?.absoluteString ?? trimmed
    }

    static func isAllowedSearchHit(_ raw: String) -> Bool {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return Addresses.isWeb(trimmed)
            && !PageKinds.isAd(trimmed)
            && !PageKinds.isResults(trimmed)
            && PageReading.isPublic(trimmed)
    }

    static func isBackgroundFetchAllowed(url: String) -> Bool {
        let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        return Addresses.isWeb(trimmed)
            && PageReading.isPublic(trimmed)
            && !Closed.urlClosed(trimmed)
    }

    /// Health-folder watches and private/token URLs never send details to public web search automatically.
    static func maySearchPublicly(inheritsHealthLock: Bool, url: String = "") -> Bool {
        if inheritsHealthLock { return false }
        if !url.isEmpty && (!PageReading.isPublic(url) || PageReading.hasLongToken(url)) { return false }
        return true
    }

    // MARK: HTML extraction, relative-time/counter normalization, SHA-256 section hashes & diff

    static func extractMainText(html: String, url: URL) -> (title: String, text: String, normalizedText: String, contentHash: String, sectionHashes: [String: String], isThin: Bool) {
        let parsed = Web.text(html: html, at: url, page: true, facts: false)
        let title = parsed.title.trimmingCharacters(in: .whitespacesAndNewlines)
        let rawBody = parsed.text.trimmingCharacters(in: .whitespacesAndNewlines)
        let combined = (title.isEmpty ? rawBody : "# \(title)\n\n\(rawBody)").trimmingCharacters(in: .whitespacesAndNewlines)
        let stripped = stripConsentLines(combined)
        let normalized = normalizeForHash(stripped)
        let hash = sha256Hex(canonicalForHash(normalized))
        let sections = sectionHashes(fromNormalized: normalized)
        return (title, stripped, normalized, hash, sections, rawBody.count < thinTextChars)
    }

    private static let consentLine = Pattern(#"(?i)^(?:we use cookies|this site uses cookies|accept all cookies|manage cookie preferences|reject non-essential cookies|cookie settings|privacy preferences|diese website verwendet cookies|alle cookies akzeptieren)\b.*$"#)
    private static let justNow = Pattern(#"(?i)\b(?:just now|moments? ago|a moment ago|gerade eben|soeben)\b"#)
    private static let relAgoLong = Pattern(#"(?i)\b(?:about |around |almost |over |nearly |an? |\d+)\s+(?:seconds?|secs?|minutes?|mins?|hours?|hrs?|days?|weeks?|wks?|months?|mos?|years?|yrs?)\s+ago\b"#)
    private static let relAgoShort = Pattern(#"(?i)\b\d+\s*[smhdwy]\s+ago\b"#)
    private static let relAgoDe = Pattern(#"(?i)\bvor\s+(?:ein(?:em|er|en)?|\d+)\s+(?:sekunde[n]?|minute[n]?|stunde[n]?|tag(?:e|en)?|woche[n]?|monat(?:e|en)?|jahr(?:e|en)?)\b"#)
    private static let relMetaDay = Pattern(#"(?i)\b(posted|updated|edited|published|modified|last\s+checked|aktualisiert|veröffentlicht)(\s*:?\s+)(?:today|yesterday|heute|gestern)\b"#)
    private static let relUpdatedOn = Pattern(#"(?i)\b(updated|posted|edited|published|modified)\s+(?:\d{1,2}\s*[smhdwy])\b"#)
    private static let counterWord = #"(?:comments?|kommentare?n?|views?|aufrufe?n?|likes?|gefällt\s+mir|replies|reply|antworten|antwort|shares?|upvotes?|reactions?|reaktionen|reads?)"#
    private static let volatileCounter = Pattern(#"(?i)(?<![\p{L}\d])\d+(?:[.,]\d+)?\s*[kKmMbB]?\s+("# + counterWord + #")(?![\p{L}\d])"#)
    private static let volatileCounterLabel = Pattern(#"(?i)\b(comments?|views?|likes?|replies|shares?|upvotes?|reactions?|kommentare|aufrufe)\s*[:\(]\s*\d+(?:[.,]\d+)?\s*[kKmMbB]?\s*\)?"#)
    private static let multiInlineSpace = Pattern(#"[ \t]+"#)
    private static let headingLine = Pattern(#"^(#{1,6})\s+(.+)$"#)
    private static let multiBlank = Pattern(#"\n{3,}"#)

    static func stripConsentLines(_ text: String) -> String {
        let kept = text.split(separator: "\n", omittingEmptySubsequences: false).filter { raw in
            let t = raw.trimmingCharacters(in: .whitespaces)
            return !(t.count >= 1 && t.count <= 240 && consentLine.isWhole(t))
        }.map(String.init).joined(separator: "\n")
        return multiBlank.replacing(kept, with: "\n\n").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func normalizeForHash(_ text: String) -> String {
        var clean = String()
        clean.reserveCapacity(text.count)
        for ch in text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n") {
            switch ch {
            case "\u{2018}", "\u{2019}", "\u{201A}", "\u{201B}": clean.append("'")
            case "\u{201C}", "\u{201D}", "\u{201E}", "\u{201F}", "\u{00AB}", "\u{00BB}": clean.append("\"")
            case "\u{2013}", "\u{2014}", "\u{2212}", "\u{2011}": clean.append("-")
            case "\u{00A0}", "\u{202F}": clean.append(" ")
            default: clean.append(ch)
            }
        }
        var s = relAgoLong.replacing(clean, with: "<rel_time>")
        s = relAgoShort.replacing(s, with: "<rel_time>")
        s = relAgoDe.replacing(s, with: "<rel_time>")
        s = justNow.replacing(s, with: "<rel_time>")
        s = relMetaDay.replacing(s) { "\($0.groups[1])\($0.groups[2])<rel_time>" }
        s = relUpdatedOn.replacing(s) { "\($0.groups[1]) <rel_time>" }
        s = volatileCounter.replacing(s) { "<count> \(canonicalCounterWord($0.groups[1]))" }
        s = volatileCounterLabel.replacing(s) { "\(canonicalCounterWord($0.groups[1])): <count>" }
        let lines = s.split(separator: "\n", omittingEmptySubsequences: false).map {
            multiInlineSpace.replacing(String($0), with: " ").trimmingCharacters(in: .whitespaces)
        }.joined(separator: "\n")
        return multiBlank.replacing(lines, with: "\n\n").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func canonicalCounterWord(_ raw: String) -> String {
        switch multiInlineSpace.replacing(raw.lowercased(), with: " ") {
        case "comment", "comments": "comments"
        case "kommentar", "kommentare", "kommentaren": "kommentare"
        case "view", "views": "views"
        case "aufruf", "aufrufe", "aufrufen": "aufrufe"
        case "like", "likes": "likes"
        case "reply", "replies": "replies"
        case "antwort", "antworten": "antworten"
        case "share", "shares": "shares"
        case "upvote", "upvotes": "upvotes"
        case "reaction", "reactions": "reactions"
        case "reaktion", "reaktionen": "reaktionen"
        case "read", "reads": "reads"
        default: raw.lowercased()
        }
    }

    static func canonicalForHash(_ normalizedText: String) -> String {
        normalizedText
            .lowercased()
            .split(separator: "\n")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .joined(separator: "\n")
    }

    /// SHA-256 hex digest matching Android `WatchTextNorm.sha256Hex`.
    static func sha256Hex(_ text: String) -> String {
        SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    static func sections(fromNormalized normalizedText: String) -> [String: String] {
        var out: [String: [String]] = [:]
        var order: [String] = []
        var current = "intro"
        for raw in normalizedText.split(separator: "\n", omittingEmptySubsequences: false) {
            let line = String(raw).trimmingCharacters(in: .whitespaces)
            if let m = headingLine.first(line) {
                let label = String(m.groups[2].trimmingCharacters(in: .whitespaces).lowercased().prefix(120))
                if !label.isEmpty { current = label }
                if out[current] == nil { out[current] = []; order.append(current) }
            } else if !line.isEmpty {
                if out[current] == nil { out[current] = []; order.append(current) }
                out[current]?.append(line)
            }
        }
        var result: [String: String] = [:]
        for k in order {
            let joined = (out[k] ?? []).joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            if !joined.isEmpty { result[k] = joined }
        }
        return result
    }

    static func sectionHashes(fromNormalized normalizedText: String, maxBytes: Int = maxSectionHashesBytes) -> [String: String] {
        let raw = sections(fromNormalized: normalizedText)
        var hashed: [String: String] = [:]
        for (k, body) in raw {
            hashed[k] = sha256Hex(canonicalForHash(body))
        }
        return capSectionHashes(hashed, maxBytes: maxBytes)
    }

    static func capSectionHashes(_ hashes: [String: String], maxBytes: Int = maxSectionHashesBytes) -> [String: String] {
        var out: [String: String] = [:]
        var used = 2
        for k in hashes.keys.sorted() {
            let v = hashes[k] ?? ""
            let cost = k.utf8.count + v.utf8.count + 6
            if used + cost > maxBytes { break }
            out[k] = v
            used += cost
        }
        return out
    }

    static func capUtf8(_ text: String, maxBytes: Int) -> String {
        let bytes = Array(text.utf8)
        guard bytes.count > maxBytes else { return text }
        var end = maxBytes
        while end > 0 && (bytes[end] & 0xC0) == 0x80 { end -= 1 }
        return String(decoding: bytes[0..<end], as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    struct SnapshotDiff: Equatable, Sendable {
        var isInitialBaseline: Bool
        var isPostRestoreRebaseline: Bool
        var changed: Bool
        var newHash: String
        var newSectionHashes: [String: String]
        var changedSections: [String]
        var diffText: String
        var snapshotText: String
    }

    static func diffBlocks(oldSnapshot: String, newSnapshot: String, newRaw: String = "", maxBytes: Int = maxDiffBytes) -> String {
        let oldLines = Set(oldSnapshot.split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty })
        if newRaw.isEmpty {
            let added = newSnapshot.split(separator: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty && !oldLines.contains($0) }
            return capUtf8(added.joined(separator: "\n"), maxBytes: maxBytes)
        }
        let added = newRaw.split(separator: "\n").compactMap { rawLine -> String? in
            let trimmed = rawLine.trimmingCharacters(in: .whitespaces)
            guard !trimmed.isEmpty else { return nil }
            let norm = normalizeForHash(trimmed)
            guard !norm.isEmpty, !oldLines.contains(norm) else { return nil }
            return trimmed
        }
        return capUtf8(added.joined(separator: "\n"), maxBytes: maxBytes)
    }

    static func compareSnapshot(
        oldHash: String,
        oldSectionHashes: [String: String],
        oldSnapshot: String,
        newNormalized: String,
        newRaw: String = ""
    ) -> SnapshotDiff {
        let newHash = sha256Hex(canonicalForHash(newNormalized))
        let newSections = sectionHashes(fromNormalized: newNormalized)
        let boundedSnapshot = capUtf8(newNormalized, maxBytes: maxSnapshotBytes)
        if oldHash.isEmpty {
            return SnapshotDiff(isInitialBaseline: true, isPostRestoreRebaseline: false, changed: false, newHash: newHash, newSectionHashes: newSections, changedSections: [], diffText: "", snapshotText: boundedSnapshot)
        }
        if newHash == oldHash {
            return SnapshotDiff(isInitialBaseline: false, isPostRestoreRebaseline: false, changed: false, newHash: newHash, newSectionHashes: newSections, changedSections: [], diffText: "", snapshotText: boundedSnapshot)
        }
        let changedSections = newSections.filter { oldSectionHashes[$0.key] != $0.value }.map(\.key).sorted()
        if oldSnapshot.isEmpty {
            return SnapshotDiff(isInitialBaseline: false, isPostRestoreRebaseline: true, changed: true, newHash: newHash, newSectionHashes: newSections, changedSections: changedSections, diffText: capUtf8(newRaw.isEmpty ? newNormalized : newRaw, maxBytes: maxDiffBytes), snapshotText: boundedSnapshot)
        }
        let diff = diffBlocks(oldSnapshot: oldSnapshot, newSnapshot: newNormalized, newRaw: newRaw, maxBytes: maxDiffBytes)
        return SnapshotDiff(isInitialBaseline: false, isPostRestoreRebaseline: false, changed: !diff.isEmpty || !changedSections.isEmpty, newHash: newHash, newSectionHashes: newSections, changedSections: changedSections, diffText: diff, snapshotText: boundedSnapshot)
    }

    // MARK: Deduplication, syndication & 64-bit SimHash fingerprint

    private static let nonWord = Pattern(#"[^\p{L}\p{N}]+"#)
    private static let multiSpace = Pattern(#"\s+"#)

    static func normalizeTitle(_ title: String) -> String {
        let cleaned = nonWord.replacing(title.lowercased(), with: " ")
        return multiSpace.replacing(cleaned, with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func tokens(_ text: String) -> Set<String> {
        Set(normalizeTitle(text).split(separator: " ").map(String.init).filter { $0.count >= 2 })
    }

    static func jaccard(_ a: String, _ b: String) -> Double {
        let ta = tokens(a)
        let tb = tokens(b)
        guard !ta.isEmpty && !tb.isEmpty else { return 0 }
        let overlap = ta.intersection(tb).count
        let union = ta.union(tb).count
        return union == 0 ? 0 : Double(overlap) / Double(union)
    }

    /// Deterministic 64-bit SimHash encoded as 16 lowercase hex chars (matches Android `WatchDedup.fingerprint64`).
    static func fingerprint64(_ text: String) -> String {
        let words = Set(normalizeTitle(text).split(separator: " ").map(String.init).filter { !$0.isEmpty })
        guard !words.isEmpty else { return "0000000000000000" }
        var weights = Array(repeating: 0, count: 64)
        for w in words {
            let h = fnv1a64(w)
            for bit in 0..<64 {
                if ((h >> UInt64(bit)) & 1) == 1 { weights[bit] += 1 } else { weights[bit] -= 1 }
            }
        }
        var out: UInt64 = 0
        for bit in 0..<64 where weights[bit] > 0 {
            out |= (1 << UInt64(bit))
        }
        return String(format: "%016llx", out)
    }

    static func hammingDistance(_ hexA: String, _ hexB: String) -> Int {
        guard let a = UInt64(hexA, radix: 16), let b = UInt64(hexB, radix: 16) else { return 64 }
        return (a ^ b).nonzeroBitCount
    }

    private static func fnv1a64(_ text: String) -> UInt64 {
        var h: UInt64 = 0xcbf29ce484222325
        let prime: UInt64 = 0x100000001b3
        for b in text.utf8 {
            h ^= UInt64(b)
            h = h &* prime
        }
        return h
    }

    static func isDuplicate(
        candidateUrl: String,
        candidateTitle: String,
        candidateSummary: String,
        candidateFingerprint: String = "",
        sameEventScore: Double? = nil,
        seenUrls: Set<String>,
        seenFingerprints: Set<String>,
        toldSummaries: [String]
    ) -> Bool {
        if let score = sameEventScore, score >= sameEventThreshold { return true }
        if !candidateUrl.isEmpty && seenUrls.contains(canonicalUrl(candidateUrl)) { return true }
        let fp = candidateFingerprint.isEmpty ? fingerprint64("\(candidateTitle) \(candidateSummary)") : candidateFingerprint
        if fp != "0000000000000000" && seenFingerprints.contains(where: { hammingDistance($0, fp) <= fingerprintHammingLimit }) {
            return true
        }
        let normTitle = normalizeTitle(candidateTitle)
        let normSummary = normalizeTitle(candidateSummary)
        for told in toldSummaries {
            let normTold = normalizeTitle(told)
            guard !normTold.isEmpty else { continue }
            if !normTitle.isEmpty && normTitle == normTold { return true }
            if !normSummary.isEmpty && normSummary == normTold { return true }
            if !normTitle.isEmpty && jaccard(candidateTitle, told) >= titleJaccardLimit { return true }
            if !normSummary.isEmpty && jaccard(candidateSummary, told) >= titleJaccardLimit { return true }
        }
        return false
    }

    static func appendToldSummary(_ existing: [String], _ newSummary: String) -> [String] {
        let clean = newSummary.split(whereSeparator: \.isWhitespace).joined(separator: " ")
        guard !clean.isEmpty else { return Array(existing.suffix(maxToldSummaries)) }
        var out = existing.filter { $0 != clean }
        out.append(String(clean.prefix(240)))
        return Array(out.suffix(maxToldSummaries))
    }

    // MARK: Quote / new-URL grounding gate (ACTION vs FYI / downgrade / drop)

    struct CandidateUpdate: Equatable, Sendable {
        var summary: String
        var goalChance: Double? = nil
        var actionChance: Double? = nil
        var changeQuote: String = ""
        var actionQuote: String = ""
        var candidateUrl: String = ""
        var pageDate: String = ""
        var sameEventScore: Double? = nil
        var terminalClaim: String = ""
    }

    enum GroundDecision: Equatable, Sendable {
        case drop(reason: String)
        case publish(kind: WatchEventLevel, quote: String, actionQuote: String, url: String, dueDay: String, terminalState: WatchTerminalReason?, downgradedFromAction: Bool)
    }

    private static let landedRx = Pattern(#"(?i)\b(?:landed|arrived)\b"#)
    private static let finalRx = Pattern(#"(?i)\b(?:final|full[- ]?time|match ended|game over)\b"#)
    private static let cancelledRx = Pattern(#"(?i)\b(?:cancelled|canceled)\b"#)
    private static let liveGateBeltRx = Pattern(#"(?i)\b(?:gates?|boarding\s+gates?|baggage\s+belts?|luggage\s+belts?|baggage\s+claims?|carousels?|belts?|flugsteig(?:e)?|gep[aä]ckb[aä]nd(?:er)?|kofferb[aä]nd(?:er)?)\b"#)
    private static let liveClaimRx = Pattern(#"(?i)\b(?:live\s+(?:status|updates?|track(?:ing|er)?|alerts?|push|feed)|real[- ]?time)\b"#)
    private static let scoreDashRx = Pattern(#"(\d)\s*-\s*(\d)"#)

    private static func collapseSpaces(_ raw: String) -> String {
        raw.split(whereSeparator: \.isWhitespace).joined(separator: " ")
    }

    static func normalizeFactText(_ raw: String) -> String {
        scoreDashRx.replacing(ResearchGround.normalise(raw)) { "\($0.groups[1])-\($0.groups[2])" }
    }

    static func isForbiddenEntityFact(_ text: String) -> Bool {
        let lower = text.lowercased()
        if lower.contains("http://") || lower.contains("https://") { return true }
        if text.contains("{") || text.contains("}") || text.contains("<") || text.contains(">") { return true }
        return liveGateBeltRx.matches(text) || liveClaimRx.matches(text)
    }

    /// Structural sanitization for decoded or persisted entity facts (no source text needed).
    static func sanitizeStatusFacts(_ facts: [WatchStatusFact]) -> [WatchStatusFact] {
        var out: [WatchStatusFact] = []
        var seenLabels = Set<String>()
        for fact in facts {
            let label = collapseSpaces(fact.label)
            let value = collapseSpaces(fact.value)
            guard !label.isEmpty, !value.isEmpty,
                  label.count <= maxEntityFactLabelChars,
                  value.count <= maxEntityFactValueChars,
                  !isForbiddenEntityFact(label),
                  !isForbiddenEntityFact(value) else { continue }
            let key = normalizeFactText(label)
            guard seenLabels.insert(key).inserted else { continue }
            out.append(WatchStatusFact(label: label, value: value))
            if out.count == maxEntityFacts { break }
        }
        return out
    }

    private static func hasUnnegatedMatch(_ needle: String, in haystack: String) -> Bool {
        guard !needle.isEmpty else { return false }
        var searchStart = haystack.startIndex
        while let range = haystack.range(of: needle, range: searchStart..<haystack.endIndex) {
            let leftOk: Bool
            if range.lowerBound == haystack.startIndex {
                leftOk = true
            } else {
                let prev = haystack[haystack.index(before: range.lowerBound)]
                leftOk = !prev.isLetter && !prev.isNumber
            }
            let rightOk: Bool
            if range.upperBound == haystack.endIndex {
                rightOk = true
            } else {
                let next = haystack[range.upperBound]
                rightOk = !next.isLetter && !next.isNumber
            }
            if leftOk && rightOk {
                let prefix = haystack[..<range.lowerBound]
                let negated = ["not ", "never ", "no "].contains { word in
                    guard prefix.hasSuffix(word) else { return false }
                    let wordStart = prefix.index(prefix.endIndex, offsetBy: -word.count)
                    if wordStart == prefix.startIndex { return true }
                    let before = prefix[prefix.index(before: wordStart)]
                    return !before.isLetter && !before.isNumber
                }
                if !negated { return true }
            }
            searchStart = range.upperBound
        }
        return false
    }

    /// Verifies up to 3 short entity facts strictly against verified quote/source text (matching Android `WatchEntityFacts.filterGrounded`).
    /// Requires each fact value verbatim after normalization (with boundary and negation checks).
    /// Non-entity watches ignore all facts. Live gate, baggage-belt, live-alert, oversized,
    /// duplicate-label, and ungrounded facts are dropped silently.
    static func verifyStatusFacts(
        _ candidates: [WatchStatusFact],
        sourceText: String,
        watchType: StandingWatchType
    ) -> [WatchStatusFact] {
        guard watchType == .entity, !candidates.isEmpty else { return [] }
        let normSource = normalizeFactText(sourceText)
        guard !normSource.isEmpty else { return [] }
        var out: [WatchStatusFact] = []
        var seenLabels = Set<String>()

        for fact in candidates {
            let label = collapseSpaces(fact.label)
            let value = collapseSpaces(fact.value)
            guard !label.isEmpty, !value.isEmpty,
                  label.count <= maxEntityFactLabelChars,
                  value.count <= maxEntityFactValueChars,
                  !isForbiddenEntityFact(label),
                  !isForbiddenEntityFact(value) else { continue }
            let normValue = normalizeFactText(value)
            guard hasUnnegatedMatch(normValue, in: normSource) else { continue }
            let key = normalizeFactText(label)
            guard seenLabels.insert(key).inserted else { continue }
            out.append(WatchStatusFact(label: label, value: value))
            if out.count == maxEntityFacts { break }
        }
        return out
    }

    /// Grounding gate aligned with Android `WatchGate.evaluate`.
    /// Every update (FYI included) requires a verified quote OR a verified new canonical URL.
    /// ACTION requires a verified `actionQuote` (otherwise downgrades to FYI).
    static func gate(
        candidate: CandidateUpdate,
        fetchedText: String,
        verifiedNewUrls: Set<String>,
        knownUrlsBefore: Set<String>,
        today: Day,
        watchType: StandingWatchType = .page
    ) -> GroundDecision {
        if let g = candidate.goalChance, g < decisionThreshold {
            return .drop(reason: "below_goal_threshold")
        }
        if let s = candidate.sameEventScore, s >= sameEventThreshold {
            return .drop(reason: "same_event")
        }

        let cleanChange = candidate.changeQuote.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanAction = candidate.actionQuote.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasChange = !cleanChange.isEmpty && ResearchGround.quoteFound(fetchedText, cleanChange)
        let hasAction = !cleanAction.isEmpty && ResearchGround.quoteFound(fetchedText, cleanAction)

        let candidateKey = candidate.candidateUrl.isEmpty ? "" : canonicalUrl(candidate.candidateUrl)
        let verifiedKeys = Set(verifiedNewUrls.map(canonicalUrl))
        let knownKeys = Set(knownUrlsBefore.map(canonicalUrl))
        let hasNewUrl = !candidateKey.isEmpty && verifiedKeys.contains(candidateKey) && !knownKeys.contains(candidateKey)

        guard hasChange || hasAction || hasNewUrl else {
            return .drop(reason: "ungrounded")
        }

        let wantsAction = candidate.actionChance.map { $0 >= decisionThreshold } ?? !cleanAction.isEmpty
        let keptQuote = hasChange ? String(cleanChange.prefix(maxQuoteChars)) : (hasAction ? String(cleanAction.prefix(maxQuoteChars)) : "")
        let outUrl = candidate.candidateUrl.isEmpty ? "" : cleanUrl(candidate.candidateUrl)
        let terminal = verifyTerminalState(claim: candidate.terminalClaim, verifiedQuote: "\(keptQuote) \(hasAction ? cleanAction : "")", watchType: watchType)

        if wantsAction && hasAction {
            let due = extractDueDay(from: cleanAction, today: today)?.iso ?? ""
            return .publish(
                kind: .action,
                quote: keptQuote,
                actionQuote: String(cleanAction.prefix(maxQuoteChars)),
                url: outUrl,
                dueDay: due,
                terminalState: terminal,
                downgradedFromAction: false
            )
        }
        return .publish(
            kind: .fyi,
            quote: keptQuote,
            actionQuote: "",
            url: outUrl,
            dueDay: "",
            terminalState: terminal,
            downgradedFromAction: wantsAction
        )
    }

    /// Parses a concrete deadline strictly from a verified quote using `FolderDates`. Never invents dates.
    static func extractDueDay(from verifiedQuote: String, today: Day) -> Day? {
        guard !verifiedQuote.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        let found = FolderDates.find(verifiedQuote)
        guard let first = found.first, !first.unsure else { return nil }
        return FolderDates.missingMonth(verifiedQuote, known: [], today: today).day
    }

    static func verifyTerminalState(claim: String, verifiedQuote: String, watchType: StandingWatchType) -> WatchTerminalReason? {
        guard watchType == .entity else { return nil }
        let c = claim.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let q = verifiedQuote.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return nil }
        if c == WatchTerminalReason.landed.rawValue && landedRx.matches(q) { return .landed }
        if c == WatchTerminalReason.final.rawValue && finalRx.matches(q) { return .final }
        if c == WatchTerminalReason.cancelled.rawValue && cancelledRx.matches(q) { return .cancelled }
        return nil
    }

    // MARK: Quiet hours, notification dedup & redaction

    static func isQuietHours(hour: Int) -> Bool {
        let h = ((hour % 24) + 24) % 24
        return h >= quietStartHour || h < quietEndHour
    }

    static func isQuietHours(minuteOfDay: Int) -> Bool {
        let m = ((minuteOfDay % 1_440) + 1_440) % 1_440
        return m >= quietStartMinute || m < quietEndMinute
    }

    static func morningKey(watchId: String, dedupKey: String) -> String {
        "watch:\(watchId):\(sha256Hex(dedupKey).prefix(12))"
    }

    struct PendingNotice: Equatable, Sendable {
        var id: UUID
        var watchId: UUID
        var level: WatchEventLevel
        var title: String
        var morningKey: String
        var policy: WatchNotifyMode
        var eventDayBypass: Bool = false
        var notifiedAt: Date? = nil
    }

    struct NoticePlan: Equatable, Sendable {
        var immediate: [PendingNotice]
        var digest: [PendingNotice]
        var heldForMorning: [PendingNotice]
        var markedSaidKeys: Set<String>
        var digestDayToSave: String?
    }

    static func planNotifications(
        events: [PendingNotice],
        today: Day,
        hour: Int,
        alreadySaidKeys: Set<String>,
        digestDay: String,
        allowDigestWindow: Bool = true
    ) -> NoticePlan {
        let quiet = isQuietHours(hour: hour)
        var immediate: [PendingNotice] = []
        var held: [PendingNotice] = []
        var fyiPool: [PendingNotice] = []
        var said = Set<String>()

        for ev in events {
            if ev.notifiedAt != nil { continue }
            if !ev.morningKey.isEmpty && alreadySaidKeys.contains(ev.morningKey) { continue }
            if ev.policy == .quiet || ev.level == .baseline { continue }
            let isUrgent = ev.level == .action || ev.level == .blocked || ev.level == .failed || ev.level == .ended
            if isUrgent {
                if !quiet || (ev.eventDayBypass && ev.level == .action) {
                    immediate.append(ev)
                    if !ev.morningKey.isEmpty { said.insert(ev.morningKey) }
                } else {
                    held.append(ev)
                }
            } else if ev.level == .fyi && ev.policy == .essential {
                fyiPool.append(ev)
            }
        }

        let effectiveSaid = alreadySaidKeys.union(said)
        let digest = (!quiet && allowDigestWindow && digestDay != today.iso)
            ? fyiPool.filter { $0.morningKey.isEmpty || !effectiveSaid.contains($0.morningKey) }
            : []
        for ev in digest where !ev.morningKey.isEmpty { said.insert(ev.morningKey) }

        return NoticePlan(
            immediate: immediate,
            digest: digest,
            heldForMorning: held,
            markedSaidKeys: said,
            digestDayToSave: digest.isEmpty ? nil : today.iso
        )
    }

    /// Respects iPhone's 64-notice PlannedNotices ceiling.
    static func availableNoticeSlots(alreadyScheduled: Int, requested: Int, ceiling: Int = iosPlannedNoticesCeiling) -> Int {
        min(max(0, requested), max(0, ceiling - alreadyScheduled))
    }

    // MARK: HTTP failure classification, partial compound failures & auto-end

    enum SourceOutcome: String, Equatable, Sendable {
        case ok
        case notModified = "not_modified"
        case onOpen = "on_open"
        case blocked
        case gone
        case transientFailure = "transient"
    }

    private static let captchaMarkers = [
        "verify you are human", "cf-turnstile", "g-recaptcha", "hcaptcha", "captcha-delivery", "attention required! | cloudflare",
    ]

    static func looksLikeCaptcha(_ html: String) -> Bool {
        let lower = html.lowercased()
        return captchaMarkers.contains { lower.contains($0) }
    }

    static func classifyHttp(
        status: Int,
        html: String = "",
        isThin: Bool,
        hasFeed: Bool,
        robotsStatus: String = "allowed",
        isClosedHost: Bool = false,
        finalUrl: String = ""
    ) -> SourceOutcome {
        if isClosedHost || robotsStatus == "refused" { return .onOpen }
        if robotsStatus == "notnow" { return .transientFailure }
        if status == 304 { return .notModified }
        if status == 401 || status == 402 || status == 403 { return .blocked }
        if status == 404 || status == 410 { return .gone }
        if status == 0 || status == 429 || status >= 500 { return .transientFailure }
        if (200..<300).contains(status) {
            if !finalUrl.isEmpty, let comps = URLComponents(string: finalUrl), PageKinds.isSignIn(comps) {
                return .blocked
            }
            if !html.isEmpty {
                let sample = String(html.prefix(12_000))
                if Web.hasSignIn(sample, String(Web.plain(sample).prefix(1_600))) || Web.isPaid(html) || looksLikeCaptcha(sample) {
                    return .blocked
                }
            }
            if isThin && !hasFeed { return .onOpen }
            return .ok
        }
        return .transientFailure
    }

    static func shouldFlagFailed(consecutiveFailures: Int, firstFailureAt: Date?, now: Date) -> Bool {
        if consecutiveFailures >= failureCountThreshold { return true }
        if let first = firstFailureAt, now.timeIntervalSince(first) >= failureDurationSeconds { return true }
        return false
    }

    static func shouldEndGone(goneSinceDay: String, today: Day) -> Bool {
        guard !goneSinceDay.isEmpty else { return false }
        return WatchRules.leaves(goneSince: goneSinceDay, today: today.iso)
    }

    struct SourceSnapshot: Equatable, Sendable {
        var slot: WatchSourceSlot
        var state: WatchSourceState
        var consecutiveFailures: Int = 0
        var firstFailureAt: Date? = nil
    }

    struct AggregatedState: Equatable, Sendable {
        var state: StandingWatchState
        var partialSourceFailure: Bool
        var ended: Bool
    }

    /// Aggregates source states into watch lifecycle state (aligned with Android `WatchLifecycle.aggregate`).
    /// Compound partial failure: if official is blocked/on_open/ended while external stays on,
    /// external remains alive and `partialSourceFailure = true`.
    static func aggregateState(
        watchType: StandingWatchType,
        current: StandingWatchState,
        snoozedUntilDay: String,
        snoozedUntil: Date? = nil,
        today: Day,
        sources: [SourceSnapshot],
        hasUnreadAction: Bool,
        hasUnreadFyi: Bool,
        terminalReason: WatchTerminalReason?,
        eventEndAt: Date?,
        now: Date
    ) -> AggregatedState {
        if current == .draft || current == .paused || current == .ended || current == .archived {
            return AggregatedState(state: current, partialSourceFailure: false, ended: current == .ended || current == .archived)
        }
        let snoozed = snoozedUntil != nil ? isSnoozed(until: snoozedUntil, now: now) : isSnoozed(snoozedUntilDay, today: today)
        if current == .snoozed && snoozed {
            return AggregatedState(state: .snoozed, partialSourceFailure: false, ended: false)
        }
        if shouldAutoEnd(kind: watchType, terminal: terminalReason, eventEndAt: eventEndAt, now: now) {
            return AggregatedState(state: .ended, partialSourceFailure: false, ended: true)
        }
        let officialSources = sources.filter { $0.slot == .official || $0.slot == .feed }
        let externalSources = sources.filter { $0.slot == .external }
        let officialDown = !officialSources.isEmpty && officialSources.allSatisfy {
            $0.state == .blocked || $0.state == .onOpen || $0.state == .ended
        }
        let externalAlive = externalSources.contains { $0.state == .on }
        let partialFailure = watchType == .compound && officialDown && externalAlive

        if !sources.isEmpty && sources.allSatisfy({ $0.state == .ended }) {
            return AggregatedState(state: .ended, partialSourceFailure: false, ended: true)
        }

        let hasBlocked = sources.contains { $0.state == .blocked }
        let hasFailed = sources.contains { $0.state == .failed }
        let allOnOpen = !sources.isEmpty && sources.allSatisfy { $0.state == .onOpen }

        let next: StandingWatchState
        if hasUnreadAction {
            next = .needsYou
        } else if hasBlocked && !externalAlive {
            next = .blocked
        } else if hasBlocked && externalAlive {
            next = .needsYou
        } else if hasFailed {
            next = .failed
        } else if allOnOpen {
            next = .onOpen
        } else if hasUnreadFyi {
            next = .new
        } else {
            next = .on
        }
        return AggregatedState(state: next, partialSourceFailure: partialFailure, ended: false)
    }

    static func shouldAutoEnd(kind: StandingWatchType, terminal: WatchTerminalReason?, eventEndAt: Date?, now: Date) -> Bool {
        if let terminal, terminal.isEntityEnded { return true }
        if kind == .entity, let end = eventEndAt, now.timeIntervalSince(end) >= Double(eventAutoEndHoursAfter) * 3600 {
            return true
        }
        return false
    }

    static func shouldArchive(state: StandingWatchState, endedAt: Date?, now: Date) -> Bool {
        state == .ended && endedAt.map { now.timeIntervalSince($0) >= Double(archiveAfterDays) * 86_400 } == true
    }

    // MARK: Snooze & iPhone round-robin scheduling (3-5 oldest-due watches per wake)

    static func isSnoozed(_ snoozedUntilDay: String, today: Day) -> Bool {
        guard !snoozedUntilDay.isEmpty, let wake = Day(String(snoozedUntilDay.prefix(10))) else { return false }
        return today < wake
    }

    static func isSnoozed(until: Date?, now: Date) -> Bool {
        guard let until else { return false }
        return now < until
    }

    struct DueInput: Equatable, Sendable {
        var id: UUID
        var state: StandingWatchState
        var snoozedUntilDay: String
        var snoozedUntil: Date? = nil
        var hasBackgroundSource: Bool
        var hasOnOpenSource: Bool
        var lastAttemptedAt: Date?
        var lastCheckedAt: Date?
        var createdAt: Date
    }

    /// Selects 3-5 oldest-due watches for one iPhone BGAppRefreshTask wake (no 15-watch / 45-page wake).
    static func dueWatchesForBackground(
        _ watches: [DueInput],
        now: Date,
        today: Day,
        globalPaused: Bool = false,
        batchSize: Int = defaultBackgroundBatchSize,
        staleAfter: TimeInterval = dailyPollSeconds
    ) -> [UUID] {
        guard !globalPaused else { return [] }
        let cap = min(max(batchSize, minBackgroundBatchSize), maxBackgroundBatchSize)
        let eligible = watches.filter { w in
            let snoozed = w.snoozedUntil != nil ? isSnoozed(until: w.snoozedUntil, now: now) : isSnoozed(w.snoozedUntilDay, today: today)
            if w.state == .snoozed && !snoozed {
                return w.hasBackgroundSource
            }
            guard w.state.isSchedulable, w.hasBackgroundSource else { return false }
            if snoozed { return false }
            if let last = w.lastAttemptedAt, now.timeIntervalSince(last) < staleAfter { return false }
            return true
        }
        return eligible.sorted { a, b in
            let at = a.lastAttemptedAt ?? .distantPast
            let bt = b.lastAttemptedAt ?? .distantPast
            return (at, a.createdAt, a.id.uuidString) < (bt, b.createdAt, b.id.uuidString)
        }.prefix(cap).map(\.id)
    }

    /// Returns remaining due watches on app open, including ON OPEN sources (thin SPA / robots / closed) if stale.
    static func dueWatchesOnOpen(
        _ watches: [DueInput],
        now: Date,
        today: Day,
        globalPaused: Bool = false,
        staleAfter: TimeInterval = openRefreshSeconds
    ) -> [UUID] {
        guard !globalPaused else { return [] }
        return watches.filter { w in
            if [.draft, .paused, .ended, .archived, .blocked].contains(w.state) { return false }
            let snoozed = w.snoozedUntil != nil ? isSnoozed(until: w.snoozedUntil, now: now) : isSnoozed(w.snoozedUntilDay, today: today)
            if snoozed { return false }
            guard w.hasBackgroundSource || w.hasOnOpenSource else { return false }
            if let last = w.lastCheckedAt, now.timeIntervalSince(last) < staleAfter { return false }
            return true
        }.sorted { a, b in
            let at = a.lastAttemptedAt ?? .distantPast
            let bt = b.lastAttemptedAt ?? .distantPast
            return (at, a.createdAt, a.id.uuidString) < (bt, b.createdAt, b.id.uuidString)
        }.map(\.id)
    }

    // MARK: Assistant-visible summary & untrusted prompt fencing

    static func assistantSummary(
        watchTitle: String,
        goal: String,
        level: WatchEventLevel,
        eventTitle: String,
        quote: String,
        actionQuote: String,
        url: String,
        dueDay: String,
        checkedAt: Date,
        zone: TimeZone = .current,
        statusFacts: [WatchStatusFact] = [],
        terminalState: String = ""
    ) -> String {
        var lines: [String] = []
        let head = goal.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? "Watch update: \(watchTitle)"
            : "Watch update: \(watchTitle) (Goal: \(goal.trimmingCharacters(in: .whitespacesAndNewlines)))"
        lines.append(head)
        let status = level == .action
            ? "Action needed"
            : (level == .ended && !terminalState.isEmpty ? "ENDED · \(terminalState.uppercased())" : level.rawValue.uppercased())
        lines.append("Status: \(status)" + (dueDay.isEmpty ? "" : " · Due \(dueDay)"))
        if !eventTitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            lines.append(eventTitle.trimmingCharacters(in: .whitespacesAndNewlines))
        }
        let cleanFacts = sanitizeStatusFacts(statusFacts)
        if !cleanFacts.isEmpty {
            lines.append("Facts: " + cleanFacts.map { "\($0.label): \($0.value)" }.joined(separator: " · "))
        }
        if !quote.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            lines.append("Quote: \"\(quote.trimmingCharacters(in: .whitespacesAndNewlines))\"")
        }
        if !actionQuote.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && actionQuote != quote {
            lines.append("Action quote: \"\(actionQuote.trimmingCharacters(in: .whitespacesAndNewlines))\"")
        }
        if !url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            lines.append("Source: \(url.trimmingCharacters(in: .whitespacesAndNewlines))")
        }
        let m = Moment(checkedAt, zone)
        lines.append("Checked at: \(m.day.iso) \(String(format: "%02d:%02d", m.minute / 60, m.minute % 60))")
        return lines.joined(separator: "\n")
    }

    static func fenceUntrusted(_ text: String, maxBytes: Int = maxDiffBytes) -> String {
        WebText.web(capUtf8(text, maxBytes: maxBytes))
    }
}
