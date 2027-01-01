import Foundation

/// Unsent email draft prepared by opt-in `Report & look deeper`.
/// Never sent automatically (ADR 0003). The user reviews, opens in Mail, or copies manually.
nonisolated struct PreparedMailDraft: Codable, Equatable, Sendable {
    var to: String = ""
    var subject: String
    var body: String

    var mailtoURL: URL? {
        let recipients = to.isEmpty ? [] : [to]
        return Mailto.url(recipients, subject, body)
    }
}

/// Bounded read-only follow-up result stored on a verified `WatchEvent` (no raw HTML, no secrets).
nonisolated struct WatchFollowUpResult: Codable, Equatable, Sendable {
    enum Status: String, Codable, Equatable, Sendable {
        case prepared
        case skipped
        case none
    }

    var eventId: String
    var status: Status
    var skipReason: String = ""
    var summary: String = ""
    var pagesRead: Int = 0
    var searchesRun: Int = 0
    var actionUrl: String = ""
    var actionLabel: String = ""
    var suggestedDueDay: String = ""
    var draft: PreparedMailDraft? = nil
    var sourceUrls: [String] = []
    var ranAt: Int64 = 0

    var hasActionableStep: Bool {
        !actionUrl.isEmpty || !suggestedDueDay.isEmpty || draft != nil || !summary.isEmpty
    }

    var costLine: String {
        if status == .skipped {
            return switch skipReason {
            case "local_only": "Look deeper skipped (local only)."
            case "temporary_chat": "Look deeper skipped in temporary chat."
            case "offline": "Look deeper skipped while offline."
            case "web_unavailable": "Look deeper skipped (web reading is off)."
            default: "Look deeper skipped."
            }
        }
        if pagesRead > 0 {
            return pagesRead == 1 ? "Looked deeper · read 1 page" : "Looked deeper · read \(pagesRead) pages"
        }
        if searchesRun > 0 {
            return "Looked deeper · 1 confirming search"
        }
        return status == .prepared ? "Looked deeper" : ""
    }

    func clamped() -> WatchFollowUpResult {
        var copy = self
        copy.pagesRead = min(max(0, copy.pagesRead), WatchFollowUp.maxPages)
        copy.searchesRun = copy.pagesRead > 0 ? 0 : min(max(0, copy.searchesRun), WatchFollowUp.maxSearches)
        copy.summary = String(copy.summary.trimmingCharacters(in: .whitespacesAndNewlines).prefix(WatchFollowUp.maxSummaryChars))
        copy.sourceUrls = Array(copy.sourceUrls.prefix(WatchFollowUp.maxPages))
        if !copy.actionUrl.isEmpty && WatchLinks.safeWebURL(copy.actionUrl) == nil {
            copy.actionUrl = ""
            copy.actionLabel = ""
        }
        return copy
    }
}

/// Request passed to an injectable follow-up hook or the default bounded read-only runner.
nonisolated struct WatchFollowUpRequest: Equatable, Sendable {
    var watchId: UUID
    var eventId: UUID
    var watchTitle: String
    var watchGoal: String
    var eventTitle: String
    var eventLevel: WatchEventLevel
    var verifiedQuote: String
    var actionQuote: String
    var sourceUrl: String
    var candidateUrls: [String]
    var existingDueDay: String
    var allowSearch: Bool
    var today: Day
}

/// Pure rules for Slice 2 opt-in `Report & look deeper` (#551).
/// Strictly read-only, single pass (no loops), max 3 linked pages OR 1 search,
/// disabled for local-only, temporary chats, offline, or non-update events.
/// Never sends email, submits forms, cancels orders, or books anything (ADR 0003).
nonisolated enum WatchFollowUp {
    static let maxPages = 3
    static let maxSearches = 1
    static let maxDepth = 1
    static let maxSummaryChars = 300
    static let maxDraftSubjectChars = 140
    static let maxDraftBodyChars = 1200

    enum RunGate: Equatable, Sendable {
        case run
        case skip(reason: String)
    }

    struct Availability: Equatable, Sendable {
        var canLookDeeper: Bool
        var hideLookDeeper: Bool
        var reason: String
    }

    static func availability(
        localOnly: Bool,
        inheritsHealth: Bool,
        officialUrl: String,
        offline: Bool
    ) -> Availability {
        let trimmed = officialUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        if inheritsHealth {
            return Availability(
                canLookDeeper: false,
                hideLookDeeper: true,
                reason: "Look deeper is off for watches linked to Your health."
            )
        }
        if !trimmed.isEmpty {
            let normalized = Web.whole(trimmed)
            if !PageReading.isPublic(normalized) {
                return Availability(
                    canLookDeeper: false,
                    hideLookDeeper: true,
                    reason: "Look deeper is off for private or local links."
                )
            }
        }
        if localOnly {
            return Availability(
                canLookDeeper: false,
                hideLookDeeper: false,
                reason: "Look deeper is skipped while local-only mode is on."
            )
        }
        if offline {
            return Availability(
                canLookDeeper: false,
                hideLookDeeper: false,
                reason: "Look deeper is unavailable while offline."
            )
        }
        return Availability(canLookDeeper: true, hideLookDeeper: false, reason: "")
    }

    static func canRun(
        mode: WatchFollowUpMode,
        level: WatchEventLevel,
        alreadyRan: Bool,
        localOnly: Bool,
        temporaryChat: Bool,
        offline: Bool,
        capsAllowsWeb: Bool = true,
        modelsLoaded: Bool = true
    ) -> RunGate {
        if mode != .lookDeeper { return .skip(reason: "mode_report") }
        if alreadyRan { return .skip(reason: "already_ran") }
        if temporaryChat { return .skip(reason: "temporary_chat") }
        if localOnly { return .skip(reason: "local_only") }
        if offline { return .skip(reason: "offline") }
        if modelsLoaded && !capsAllowsWeb { return .skip(reason: "web_unavailable") }
        if level != .action && level != .fyi { return .skip(reason: "level_ignored") }
        return .run
    }

    private static let anchorTag = Pattern(#"(?is)<a\b[^>]*?\bhref\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))[^>]*>(.*?)</a\s*>"#)
    private static let literalUrl = Pattern(#"(?i)https?://[^\s<>"'\)\]]+"#)
    private static let literalEmail = Pattern(#"[A-Za-z0-9._%+'-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+"#)
    private static let contactCue = Pattern(#"(?i)\b(?:email|e-mail|mail|write to|contact|reach out|reply to|get in touch|message us|schreib(?:en|t)?|kontakt)\b"#)
    private static let portalCue = Pattern(#"(?i)\b(?:confirm|verify|portal|account|address|update|manage|order|booking|slot|form|submit|complete|sign in|login|bestätig|aktualisier|konto|adresse)\b"#)
    private static let portalPathWords = [
        "portal", "account", "confirm", "verify", "address", "order", "orders",
        "manage", "update", "status", "shipping", "track", "form", "support",
        "contact", "help", "booking", "slot", "settings", "billing", "bestaetig", "konto",
    ]
    private static let noReplyPrefixes = ["noreply", "donotreply", "donotrespond", "noresponse", "mailerdaemon", "automated", "postmaster"]

    /// Extracts up to `max` public linked URLs from HTML, preferring same-host and portal/action links.
    static func extractLinkedUrls(in html: String, baseUrl: URL, verifiedQuote: String = "", max: Int = maxPages) -> [URL] {
        let cap = min(Swift.max(0, max), maxPages)
        guard cap > 0, !html.isEmpty else { return [] }
        let baseKey = StandingWatchRules.canonicalUrl(baseUrl.absoluteString)
        let baseHost = normalizedHost(baseUrl.host ?? "")
        let quoteTokens = StandingWatchRules.tokens(verifiedQuote)

        var scored: [(score: Int, index: Int, url: URL)] = []
        var seen = Set<String>()
        var idx = 0

        for m in anchorTag.each(html) {
            let rawHref = Web.decode(m.groups[1] + m.groups[2] + m.groups[3]).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !rawHref.isEmpty,
                  !rawHref.hasPrefix("#"),
                  !rawHref.lowercased().hasPrefix("mailto:"),
                  !rawHref.lowercased().hasPrefix("javascript:") else { continue }
            guard let resolved = URL(string: rawHref, relativeTo: baseUrl)?.absoluteURL,
                  let scheme = resolved.scheme?.lowercased(), scheme == "http" || scheme == "https" else { continue }
            let cleaned = StandingWatchRules.cleanUrl(resolved.absoluteString)
            guard StandingWatchRules.isAllowedSearchHit(cleaned),
                  !Closed.urlClosed(cleaned),
                  !PageReading.hasLongToken(cleaned),
                  let cleanUrl = URL(string: cleaned) else { continue }
            let key = StandingWatchRules.canonicalUrl(cleaned)
            guard key != baseKey, seen.insert(key).inserted else { continue }

            let host = normalizedHost(cleanUrl.host ?? "")
            let label = Web.plain(m.groups[4]).lowercased()
            let path = cleanUrl.path.lowercased()
            var score = 0
            if !baseHost.isEmpty && (host == baseHost || host.hasSuffix("." + baseHost)) { score += 10 }
            if portalPathWords.contains(where: { path.contains($0) || label.contains($0) }) { score += 8 }
            if !quoteTokens.isEmpty {
                let overlap = quoteTokens.intersection(StandingWatchRules.tokens("\(label) \(path)")).count
                score += overlap * 3
            }
            if score > 0 {
                scored.append((score, idx, cleanUrl))
            }
            idx += 1
        }

        return scored
            .sorted { ($0.score, -$0.index) > ($1.score, -$1.index) }
            .prefix(cap)
            .map(\.url)
    }

    /// Returns a verified portal/action URL only when quoted literally or matching an official portal candidate.
    static func extractActionUrl(verifiedQuote: String, candidateUrls: [String], fallbackUrl: String = "") -> (url: String, label: String) {
        if let m = literalUrl.first(verifiedQuote) {
            let trimmed = m.groups[0].trimmingCharacters(in: CharacterSet(charactersIn: ".,;:!?)"))
            let cleaned = StandingWatchRules.cleanUrl(trimmed)
            if StandingWatchRules.isAllowedSearchHit(cleaned) && WatchLinks.safeWebURL(cleaned) != nil {
                return (cleaned, "Open portal")
            }
        }
        guard portalCue.matches(verifiedQuote) else { return ("", "") }
        for raw in candidateUrls {
            let cleaned = StandingWatchRules.cleanUrl(raw)
            guard StandingWatchRules.isAllowedSearchHit(cleaned),
                  let u = WatchLinks.safeWebURL(cleaned) else { continue }
            let path = u.path.lowercased()
            if portalPathWords.contains(where: { path.contains($0) }) {
                return (cleaned, "Open portal")
            }
        }
        if !fallbackUrl.isEmpty {
            let cleaned = StandingWatchRules.cleanUrl(fallbackUrl)
            if WatchLinks.safeWebURL(cleaned) != nil && StandingWatchRules.isAllowedSearchHit(cleaned) {
                return (cleaned, "Open page")
            }
        }
        return ("", "")
    }

    static func shouldDraftMail(verifiedQuote: String) -> Bool {
        contactCue.matches(verifiedQuote)
    }

    /// Extracts a real email address from verified quote first, or same-host official follow-up text
    /// when the verified quote asks to contact someone. Rejects automated no-reply addresses.
    static func extractContactEmail(verifiedQuote: String, sameHostText: String = "", officialHost: String = "") -> String {
        if let found = firstRealEmail(in: verifiedQuote, requiredHost: "") {
            return found
        }
        guard shouldDraftMail(verifiedQuote: verifiedQuote), !sameHostText.isEmpty, !officialHost.isEmpty else {
            return ""
        }
        return firstRealEmail(in: sameHostText, requiredHost: normalizedHost(officialHost)) ?? ""
    }

    static func buildUnsentDraft(
        watchTitle: String,
        eventTitle: String,
        verifiedQuote: String,
        sourceUrl: String,
        to: String
    ) -> PreparedMailDraft {
        let safeTo = MailBuilder.valid(to) && !isNoReply(to) ? to.trimmingCharacters(in: .whitespacesAndNewlines) : ""
        let rawSubject = watchTitle.isEmpty ? eventTitle : "\(watchTitle): \(eventTitle)"
        let subject = String(MailBuilder.oneLine(rawSubject).prefix(maxDraftSubjectChars))
        var lines: [String] = []
        lines.append("Hello,")
        lines.append("")
        let about = eventTitle.isEmpty ? watchTitle : eventTitle
        lines.append("I am writing about \(about).")
        let cleanQuote = verifiedQuote.trimmingCharacters(in: .whitespacesAndNewlines)
        if !cleanQuote.isEmpty {
            lines.append("Reference: \"\(String(cleanQuote.prefix(240)))\"")
        }
        if !sourceUrl.isEmpty && WatchLinks.safeWebURL(sourceUrl) != nil {
            lines.append("Page: \(sourceUrl)")
        }
        lines.append("")
        lines.append("Could you please share the next step or confirm?")
        lines.append("Thank you.")
        let body = String(lines.joined(separator: "\n").prefix(maxDraftBodyChars))
        return PreparedMailDraft(to: safeTo, subject: subject.isEmpty ? "Watch follow-up" : subject, body: body)
    }

    /// Evaluates one completed bounded read-only pass into a grounded `WatchFollowUpResult`.
    /// Never invents URLs, dates, or email addresses, and never sends anything.
    static func buildResult(
        request: WatchFollowUpRequest,
        pagesRead: Int,
        searchesRun: Int,
        readUrls: [String],
        officialFollowUpText: String,
        now: Date
    ) -> WatchFollowUpResult {
        let combinedQuote = [request.actionQuote, request.verifiedQuote]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        let officialHost = WatchLinks.hostLabel(request.sourceUrl)
        let action = extractActionUrl(
            verifiedQuote: combinedQuote,
            candidateUrls: readUrls + request.candidateUrls,
            fallbackUrl: request.sourceUrl
        )
        let dueDay = !request.existingDueDay.isEmpty
            ? request.existingDueDay
            : (StandingWatchRules.extractDueDay(from: combinedQuote, today: request.today)?.iso ?? "")
        let email = extractContactEmail(
            verifiedQuote: combinedQuote,
            sameHostText: officialFollowUpText,
            officialHost: officialHost
        )
        let draft: PreparedMailDraft? = (shouldDraftMail(verifiedQuote: combinedQuote) || !email.isEmpty)
            ? buildUnsentDraft(
                watchTitle: request.watchTitle,
                eventTitle: request.eventTitle,
                verifiedQuote: request.verifiedQuote.isEmpty ? request.actionQuote : request.verifiedQuote,
                sourceUrl: action.url.isEmpty ? request.sourceUrl : action.url,
                to: email
            )
            : nil

        var summaryParts: [String] = []
        if !action.url.isEmpty { summaryParts.append("Action link ready.") }
        if !dueDay.isEmpty { summaryParts.append("Deadline quoted: \(dueDay).") }
        if draft != nil { summaryParts.append("Unsent mail draft ready.") }
        let summary = summaryParts.isEmpty
            ? (pagesRead > 0 || searchesRun > 0 ? "Checked once. Nothing extra to prepare." : "")
            : summaryParts.joined(separator: " ")

        let hasSomething = !action.url.isEmpty || !dueDay.isEmpty || draft != nil || pagesRead > 0 || searchesRun > 0
        return WatchFollowUpResult(
            eventId: request.eventId.uuidString,
            status: hasSomething ? .prepared : .none,
            summary: summary,
            pagesRead: pagesRead,
            searchesRun: searchesRun,
            actionUrl: action.url,
            actionLabel: action.label,
            suggestedDueDay: dueDay,
            draft: draft,
            sourceUrls: readUrls.filter { StandingWatchRules.isAllowedSearchHit($0) },
            ranAt: Int64(now.milliseconds)
        ).clamped()
    }

    static func buildSearchQuery(watchTitle: String, eventTitle: String) -> String {
        let joined = [watchTitle, eventTitle]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        return String(joined.prefix(StandingWatchRules.maxQueryChars))
    }

    private static func normalizedHost(_ raw: String) -> String {
        let lower = raw.lowercased()
        return lower.hasPrefix("www.") ? String(lower.dropFirst(4)) : lower
    }

    private static func isNoReply(_ email: String) -> Bool {
        guard let at = email.firstIndex(of: "@") else { return false }
        let local = String(email[..<at]).lowercased().filter { $0.isLetter || $0.isNumber }
        return noReplyPrefixes.contains { local.hasPrefix($0) }
    }

    private static func firstRealEmail(in text: String, requiredHost: String) -> String? {
        for m in literalEmail.each(text) {
            let candidate = m.groups[0].trimmingCharacters(in: CharacterSet(charactersIn: ".,;:!?)>"))
            guard MailBuilder.valid(candidate), !isNoReply(candidate) else { continue }
            if !requiredHost.isEmpty {
                let domain = normalizedHost(Providers.domain(candidate))
                guard domain == requiredHost || domain.hasSuffix("." + requiredHost) else { continue }
            }
            return candidate
        }
        return nil
    }
}

/// Pure rules wrapping existing `WatchStill.of` for standing watch 3m-quiet / 6m-old check-ins (#551).
/// Zero duplicated window math. One calm check-in per window with deduped keys.
nonisolated enum WatchCheckInRules {
    struct WatchInput: Equatable, Sendable {
        var id: UUID
        var title: String
        var kind: StandingWatchType
        var state: StandingWatchState
        var snoozedUntilDay: String = ""
        var createdAt: Day
        var stillAt: Day? = nil
    }

    struct EventInput: Equatable, Sendable {
        var watchId: UUID
        var level: WatchEventLevel
        var at: Day
    }

    struct CheckIn: Equatable, Sendable {
        var watchId: UUID
        var watchTitle: String
        var why: String
        var title: String
        var message: String
        var windowKey: String
        var morningKey: String
    }

    static func copy(watchTitle: String, why: String) -> (title: String, message: String) {
        let message = why == "months"
            ? "Watching for 6 months. Still watching?"
            : "No updates for 3 months. Still watching?"
        return ("Still watching \(watchTitle)?", message)
    }

    static func windowKey(watchId: UUID, why: String, createdAt: Day, stillAt: Day?) -> String {
        let anchor = stillAt?.iso ?? createdAt.iso
        return "watchstill:\(watchId.uuidString.lowercased()):\(why):\(anchor)"
    }

    static func eligible(_ watches: [WatchInput], today: Day) -> [WatchInput] {
        watches.filter { w in
            w.kind != .entity
                && w.state == .on
                && !StandingWatchRules.isSnoozed(w.snoozedUntilDay, today: today)
        }
    }

    /// Returns the oldest eligible standing watch currently due for a check-in (reuses `WatchStill.of`).
    static func due(watches: [WatchInput], events: [EventInput], today: Day) -> CheckIn? {
        let open = eligible(watches, today: today)
        guard !open.isEmpty else { return nil }
        let deals = events
            .filter { $0.level == .action || $0.level == .fyi }
            .map { WatchStill.Deal(watchId: $0.watchId.uuidString, at: $0.at.iso) }
        let res = WatchStill.of(
            watches: open.map { w in
                WatchStill.Watch(
                    id: w.id.uuidString,
                    groupId: "",
                    title: w.title,
                    createdAt: w.createdAt.iso,
                    stillAt: w.stillAt?.iso ?? "",
                    state: "on"
                )
            },
            deals: deals,
            today: today.iso
        )
        guard res.row, let match = open.first(where: { $0.id.uuidString == res.watchId }) else {
            return nil
        }
        return makeCheckIn(for: match, why: res.why)
    }

    /// Checks a single watch for `WatchDetailView` so its `CHECK IN` card appears even if another watch is older.
    static func due(for watch: WatchInput, events: [EventInput], today: Day) -> CheckIn? {
        due(watches: [watch], events: events, today: today)
    }

    private static func makeCheckIn(for watch: WatchInput, why: String) -> CheckIn {
        let words = copy(watchTitle: watch.title, why: why)
        let wKey = windowKey(watchId: watch.id, why: why, createdAt: watch.createdAt, stillAt: watch.stillAt)
        let mKey = StandingWatchRules.morningKey(watchId: watch.id.uuidString.lowercased(), dedupKey: wKey)
        return CheckIn(
            watchId: watch.id,
            watchTitle: watch.title,
            why: why,
            title: words.title,
            message: words.message,
            windowKey: wKey,
            morningKey: mKey
        )
    }
}
