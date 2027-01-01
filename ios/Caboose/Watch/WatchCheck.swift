import BackgroundTasks
import Foundation
import Synchronization

/// Direct HTTP check engine for standing watches.
/// Reuses Robots (24h cache), Closed list, PageReading.isPublic SSRF check, conditional ETag/Last-Modified,
/// Web.appAgent, and Slice 1 RSS/Atom/JSON Feed + parent blog-index discovery.
/// Background polls NEVER invoke third-party fallback readers or the headless browser.
final class WatchCheck {
    nonisolated static let wakeId = "is.roundhouse.caboose.watching"
    nonisolated static let maxRedirects = 5
    nonisolated static let requestTimeout: TimeInterval = 25
    nonisolated static let maxBodyBytes = 3_000_000

    nonisolated enum FetchStatus: String, Equatable, Sendable {
        case ok
        case notModified = "not_modified"
        case blocked
        case gone
        case robots
        case closed
        case privateUrl = "private_url"
        case notNow = "not_now"
        case failed
    }

    nonisolated struct FetchOutcome: Equatable, Sendable {
        var status: FetchStatus
        var httpCode: Int = 0
        var finalUrl: String = ""
        var body: Data = Data()
        var contentType: String = ""
        var etag: String = ""
        var modified: String = ""
        var encodingName: String? = nil

        var decodedText: String {
            let capped = body.prefix(WatchCheck.maxBodyBytes)
            if encodingName?.lowercased().hasPrefix("iso-8859") == true {
                return String(data: capped, encoding: .isoLatin1) ?? ""
            }
            return String(decoding: capped, as: UTF8.self)
        }
    }

    nonisolated struct SourceCheckReport: Equatable, Sendable {
        var fetchStatus: FetchStatus
        var httpCode: Int = 0
        var finalUrl: String = ""
        var sourceOutcome: StandingWatchRules.SourceOutcome = .transientFailure
        var changed: Bool = false
        var needsModel: Bool = false
        var isThinSpa: Bool = false
        var isDirectFeed: Bool = false
        var isPostRestoreRebaseline: Bool = false
        var pageTitle: String = ""
        var diffText: String = ""
        var fullText: String = ""
        var contentHash: String = ""
        var sectionHashes: [String: String] = [:]
        var snapshotText: String = ""
        var etag: String = ""
        var modified: String = ""
        var discoveredFeedUrl: String = ""
        var discoveredIndexUrl: String = ""
        var feedItems: [FeedItem] = []
        var newFeedItems: [FeedItem] = []
        /// Transient in-memory linked URLs for opt-in `Report & look deeper`. Never persisted.
        var linkedUrls: [URL] = []
    }

    private struct RobotsCache: Codable {
        var day: String
        var status: Int
        var body: String
    }

    typealias Transport = @Sendable (URLRequest) async -> FetchOutcome

    let defaults: UserDefaults
    let transport: Transport

    init(session: URLSession = WatchCheck.defaultSession(), defaults: UserDefaults = .standard, transport: Transport? = nil) {
        self.defaults = defaults
        self.transport = transport ?? { request in
            await WatchCheck.perform(request, session: session)
        }
    }

    static func defaultSession() -> URLSession {
        let cfg = URLSessionConfiguration.ephemeral
        cfg.timeoutIntervalForRequest = requestTimeout
        cfg.timeoutIntervalForResource = requestTimeout
        return URLSession(configuration: cfg)
    }

    /// Direct HTTP fetch with public-URL check, Closed list check, optional robots.txt (24h cache),
    /// conditional ETag/Last-Modified, max 5 public redirects, and zero third-party fallback readers.
    func fetchDirect(
        urlString: String,
        etag: String = "",
        modified: String = "",
        obeyRobots: Bool = true,
        now: Date = .now,
        zone: TimeZone = .current
    ) async -> FetchOutcome {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed),
              let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https",
              let host = url.host?.lowercased(), !host.isEmpty else {
            return FetchOutcome(status: .failed, finalUrl: trimmed)
        }
        guard PageReading.isPublic(trimmed) else {
            return FetchOutcome(status: .privateUrl, finalUrl: trimmed)
        }
        if obeyRobots {
            if Closed.isClosed(host) {
                return FetchOutcome(status: .closed, finalUrl: trimmed)
            }
            let robots = await robotsStatus(scheme: scheme, host: host, path: Self.requestPath(url), now: now, zone: zone)
            if robots == .refused { return FetchOutcome(status: .robots, finalUrl: trimmed) }
            if robots == .notnow { return FetchOutcome(status: .notNow, finalUrl: trimmed) }
        }

        var req = URLRequest(url: url)
        req.timeoutInterval = Self.requestTimeout
        req.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        req.setValue("text/html,application/xhtml+xml,application/rss+xml,application/atom+xml,application/feed+json,application/json;q=0.9,*/*;q=0.5", forHTTPHeaderField: "Accept")
        if !etag.isEmpty { req.setValue(etag, forHTTPHeaderField: "If-None-Match") }
        if !modified.isEmpty { req.setValue(modified, forHTTPHeaderField: "If-Modified-Since") }

        let outcome = await transport(req)
        if outcome.status == .ok && !outcome.finalUrl.isEmpty && !PageReading.isPublic(outcome.finalUrl) {
            return FetchOutcome(status: .privateUrl, finalUrl: outcome.finalUrl)
        }
        return outcome
    }

    /// Discovers a verified RSS/Atom/JSON Feed link or parent blog index URL for a watched page/permalink.
    func discoverForPermalink(
        urlString: String,
        html: String,
        obeyRobots: Bool,
        now: Date = .now,
        zone: TimeZone = .current
    ) async -> (feedUrl: String, indexUrl: String) {
        guard let baseUrl = URL(string: urlString) else { return ("", "") }

        for candidate in WatchFeeds.discoverFeeds(html: html, baseUrl: baseUrl) {
            let fetched = await fetchDirect(urlString: candidate.absoluteString, obeyRobots: obeyRobots, now: now, zone: zone)
            if fetched.status == .ok,
               let parsed = WatchFeeds.parse(data: fetched.body, contentType: fetched.contentType, baseUrl: URL(string: fetched.finalUrl) ?? candidate),
               !parsed.items.isEmpty {
                return (fetched.finalUrl.isEmpty ? candidate.absoluteString : fetched.finalUrl, "")
            }
        }

        for indexCandidate in WatchFeeds.parentIndexURLs(for: baseUrl) {
            let fetched = await fetchDirect(urlString: indexCandidate.absoluteString, obeyRobots: obeyRobots, now: now, zone: zone)
            if fetched.status == .ok {
                let idxUrl = URL(string: fetched.finalUrl) ?? indexCandidate
                let links = WatchFeeds.extractBlogIndexLinks(html: fetched.decodedText, indexUrl: idxUrl, originalUrl: baseUrl)
                if !links.isEmpty {
                    return ("", idxUrl.absoluteString)
                }
            }
        }
        return ("", "")
    }

    /// Checks one page source (direct HTTP only), returning `changed = false, needsModel = false`
    /// on 304 or normalized unchanged SHA-256 hash.
    func checkPageSource(
        urlString: String,
        etag: String,
        modified: String,
        oldContentHash: String,
        oldSectionHashes: [String: String],
        oldSnapshot: String,
        hasDiscoveredFeed: Bool,
        seenIds: Set<String> = [],
        obeyRobots: Bool,
        baseline: Bool,
        now: Date = .now,
        zone: TimeZone = .current
    ) async -> SourceCheckReport {
        let fetched = await fetchDirect(urlString: urlString, etag: etag, modified: modified, obeyRobots: obeyRobots, now: now, zone: zone)
        switch fetched.status {
        case .notModified:
            return SourceCheckReport(
                fetchStatus: .notModified,
                httpCode: 304,
                finalUrl: fetched.finalUrl.isEmpty ? urlString : fetched.finalUrl,
                sourceOutcome: .notModified,
                changed: false,
                needsModel: false,
                etag: fetched.etag.isEmpty ? etag : fetched.etag,
                modified: fetched.modified.isEmpty ? modified : fetched.modified
            )
        case .robots, .closed:
            return SourceCheckReport(fetchStatus: fetched.status, httpCode: fetched.httpCode, finalUrl: fetched.finalUrl, sourceOutcome: .onOpen)
        case .blocked, .privateUrl:
            return SourceCheckReport(fetchStatus: fetched.status, httpCode: fetched.httpCode, finalUrl: fetched.finalUrl, sourceOutcome: .blocked)
        case .gone:
            return SourceCheckReport(fetchStatus: fetched.status, httpCode: fetched.httpCode, finalUrl: fetched.finalUrl, sourceOutcome: .gone)
        case .notNow, .failed:
            return SourceCheckReport(fetchStatus: fetched.status, httpCode: fetched.httpCode, finalUrl: fetched.finalUrl, sourceOutcome: .transientFailure)
        case .ok:
            break
        }

        let finalUrl = fetched.finalUrl.isEmpty ? urlString : fetched.finalUrl
        let html = fetched.decodedText
        guard let urlObj = URL(string: finalUrl) ?? URL(string: urlString) else {
            return SourceCheckReport(fetchStatus: .failed, httpCode: fetched.httpCode, finalUrl: finalUrl, sourceOutcome: .transientFailure)
        }
        let httpCode = fetched.httpCode == 0 ? 200 : fetched.httpCode
        if let comps = URLComponents(string: finalUrl), PageKinds.isSignIn(comps) {
            return SourceCheckReport(fetchStatus: .blocked, httpCode: httpCode, finalUrl: finalUrl, sourceOutcome: .blocked)
        }
        if let parsed = WatchFeeds.parse(data: fetched.body, contentType: fetched.contentType, baseUrl: urlObj) {
            let unseen = baseline ? [] : WatchFeeds.newItems(in: parsed.items, seenIds: seenIds)
            let summaryLines = unseen.map { item in
                [item.title, item.publishedAt, item.summary, item.url].filter { !$0.isEmpty }.joined(separator: " | ")
            }.joined(separator: "\n")
            return SourceCheckReport(
                fetchStatus: .ok,
                httpCode: httpCode,
                finalUrl: finalUrl,
                sourceOutcome: .ok,
                changed: !unseen.isEmpty,
                needsModel: !unseen.isEmpty,
                isDirectFeed: true,
                pageTitle: parsed.title,
                diffText: summaryLines,
                fullText: summaryLines,
                contentHash: StandingWatchRules.sha256Hex(parsed.items.map { $0.id + ":" + $0.url }.sorted().joined(separator: "\n")),
                etag: fetched.etag,
                modified: fetched.modified,
                feedItems: parsed.items,
                newFeedItems: unseen
            )
        }
        let extracted = StandingWatchRules.extractMainText(html: html, url: urlObj)
        let earlyOutcome = StandingWatchRules.classifyHttp(status: httpCode, html: html, isThin: extracted.isThin, hasFeed: hasDiscoveredFeed, finalUrl: finalUrl)

        if earlyOutcome == .blocked {
            return SourceCheckReport(fetchStatus: .blocked, httpCode: httpCode, finalUrl: finalUrl, sourceOutcome: .blocked, pageTitle: extracted.title)
        }
        if earlyOutcome == .gone {
            return SourceCheckReport(fetchStatus: .gone, httpCode: httpCode, finalUrl: finalUrl, sourceOutcome: .gone, pageTitle: extracted.title)
        }

        let discovered = ((baseline || oldContentHash.isEmpty || extracted.isThin) && !hasDiscoveredFeed)
            ? await discoverForPermalink(urlString: finalUrl, html: html, obeyRobots: obeyRobots, now: now, zone: zone)
            : (feedUrl: "", indexUrl: "")
        let hasFeedNow = hasDiscoveredFeed || !discovered.feedUrl.isEmpty || !discovered.indexUrl.isEmpty
        let finalOutcome = StandingWatchRules.classifyHttp(status: httpCode, html: html, isThin: extracted.isThin, hasFeed: hasFeedNow, finalUrl: finalUrl)

        if finalOutcome == .onOpen {
            return SourceCheckReport(
                fetchStatus: .ok,
                httpCode: fetched.httpCode,
                finalUrl: finalUrl,
                sourceOutcome: .onOpen,
                changed: false,
                needsModel: false,
                isThinSpa: true,
                pageTitle: extracted.title,
                contentHash: extracted.contentHash,
                sectionHashes: extracted.sectionHashes,
                snapshotText: StandingWatchRules.capUtf8(extracted.normalizedText, maxBytes: StandingWatchRules.maxSnapshotBytes),
                etag: fetched.etag,
                modified: fetched.modified,
                discoveredFeedUrl: discovered.feedUrl,
                discoveredIndexUrl: discovered.indexUrl
            )
        }

        let diff = StandingWatchRules.compareSnapshot(
            oldHash: baseline ? "" : oldContentHash,
            oldSectionHashes: oldSectionHashes,
            oldSnapshot: oldSnapshot,
            newNormalized: extracted.normalizedText,
            newRaw: extracted.text
        )

        let linked = (diff.changed && !extracted.isThin)
            ? WatchFollowUp.extractLinkedUrls(in: html, baseUrl: urlObj, max: WatchFollowUp.maxPages)
            : []

        return SourceCheckReport(
            fetchStatus: .ok,
            httpCode: fetched.httpCode,
            finalUrl: finalUrl,
            sourceOutcome: .ok,
            changed: diff.changed,
            needsModel: diff.changed && !extracted.isThin,
            isThinSpa: extracted.isThin,
            isPostRestoreRebaseline: diff.isPostRestoreRebaseline,
            pageTitle: extracted.title,
            diffText: diff.diffText,
            fullText: extracted.text,
            contentHash: diff.newHash,
            sectionHashes: diff.newSectionHashes,
            snapshotText: diff.snapshotText,
            etag: fetched.etag,
            modified: fetched.modified,
            discoveredFeedUrl: discovered.feedUrl,
            discoveredIndexUrl: discovered.indexUrl,
            linkedUrls: linked
        )
    }

    /// Checks a discovered RSS/Atom/JSON Feed or parent blog index for unseen posts/entries.
    func checkFeedOrIndexSource(
        kind: WatchSourceKind,
        urlString: String,
        originalPageUrl: String,
        etag: String,
        modified: String,
        seenIds: Set<String>,
        obeyRobots: Bool,
        baseline: Bool,
        now: Date = .now,
        zone: TimeZone = .current
    ) async -> SourceCheckReport {
        let fetched = await fetchDirect(urlString: urlString, etag: etag, modified: modified, obeyRobots: obeyRobots, now: now, zone: zone)
        switch fetched.status {
        case .notModified:
            return SourceCheckReport(
                fetchStatus: .notModified,
                httpCode: 304,
                finalUrl: fetched.finalUrl.isEmpty ? urlString : fetched.finalUrl,
                sourceOutcome: .notModified,
                changed: false,
                needsModel: false,
                etag: fetched.etag.isEmpty ? etag : fetched.etag,
                modified: fetched.modified.isEmpty ? modified : fetched.modified
            )
        case .robots, .closed:
            return SourceCheckReport(fetchStatus: fetched.status, httpCode: fetched.httpCode, finalUrl: fetched.finalUrl, sourceOutcome: .onOpen)
        case .blocked, .privateUrl:
            return SourceCheckReport(fetchStatus: fetched.status, httpCode: fetched.httpCode, finalUrl: fetched.finalUrl, sourceOutcome: .blocked)
        case .gone:
            return SourceCheckReport(fetchStatus: fetched.status, httpCode: fetched.httpCode, finalUrl: fetched.finalUrl, sourceOutcome: .gone)
        case .notNow, .failed:
            return SourceCheckReport(fetchStatus: fetched.status, httpCode: fetched.httpCode, finalUrl: fetched.finalUrl, sourceOutcome: .transientFailure)
        case .ok:
            break
        }

        let finalUrl = fetched.finalUrl.isEmpty ? urlString : fetched.finalUrl
        guard let resolvedUrl = URL(string: finalUrl) ?? URL(string: urlString) else {
            return SourceCheckReport(fetchStatus: .failed, httpCode: fetched.httpCode, finalUrl: finalUrl, sourceOutcome: .transientFailure)
        }
        let allItems: [FeedItem]
        let title: String
        if kind == .feed {
            guard let parsed = WatchFeeds.parse(data: fetched.body, contentType: fetched.contentType, baseUrl: resolvedUrl) else {
                return SourceCheckReport(fetchStatus: .failed, httpCode: fetched.httpCode, finalUrl: finalUrl, sourceOutcome: .transientFailure)
            }
            allItems = parsed.items
            title = parsed.title
        } else {
            let original = URL(string: originalPageUrl) ?? resolvedUrl
            allItems = WatchFeeds.extractBlogIndexLinks(html: fetched.decodedText, indexUrl: resolvedUrl, originalUrl: original)
            title = ""
        }

        let unseen = baseline ? [] : WatchFeeds.newItems(in: allItems, seenIds: seenIds)
        let summaryLines = unseen.map { item in
            [item.title, item.publishedAt, item.summary, item.url].filter { !$0.isEmpty }.joined(separator: " | ")
        }.joined(separator: "\n")

        return SourceCheckReport(
            fetchStatus: .ok,
            httpCode: fetched.httpCode,
            finalUrl: finalUrl,
            sourceOutcome: .ok,
            changed: !unseen.isEmpty,
            needsModel: !unseen.isEmpty,
            pageTitle: title,
            diffText: summaryLines,
            fullText: summaryLines,
            contentHash: StandingWatchRules.sha256Hex(allItems.map { $0.id + ":" + $0.url }.sorted().joined(separator: "\n")),
            etag: fetched.etag,
            modified: fetched.modified,
            feedItems: allItems,
            newFeedItems: unseen
        )
    }

    // MARK: Scheduling

    static func scheduleNext(now: Date = .now, zone: TimeZone = .current) {
        let tomorrow = Day(now, zone).plus(days: 1)
        let minute = 7 * 60 + Int.random(in: 0..<180)
        let req = BGAppRefreshTaskRequest(identifier: wakeId)
        req.earliestBeginDate = Moment(tomorrow, minute).date(zone)
        try? BGTaskScheduler.shared.submit(req)
        if let at = req.earliestBeginDate { RunLog.shared.ask(.watching, at: at, now: now) }
    }

    static func cancelScheduled(now: Date = .now) {
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: wakeId)
        RunLog.shared.forget(.watching, now: now)
    }

    // MARK: Robots 24h cache (shared with ShopCheck format)

    private func robotsStatus(scheme: String, host: String, path: String, now: Date, zone: TimeZone) async -> Robots.Answer {
        let today = Day(now, zone).iso
        let key = "shop.robots.\(host)"
        if let data = defaults.data(forKey: key),
           let cached = try? JSONDecoder().decode(RobotsCache.self, from: data),
           cached.day == today {
            return Robots.allows(body: cached.body, status: cached.status, path: path)
        }
        guard let robotsUrl = URL(string: "\(scheme)://\(host)/robots.txt") else { return .notnow }
        var req = URLRequest(url: robotsUrl)
        req.timeoutInterval = Self.requestTimeout
        req.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
        let fetched = await transport(req)
        let status = fetched.httpCode
        let body = status > 0 ? String(decoding: fetched.body.prefix(200_000), as: UTF8.self) : ""
        if status != 0 && !(500..<600).contains(status) {
            if let encoded = try? JSONEncoder().encode(RobotsCache(day: today, status: status, body: body)) {
                defaults.set(encoded, forKey: key)
            }
        }
        return Robots.allows(body: body, status: status, path: path)
    }

    // MARK: Default URLSession transport

    nonisolated private static func perform(_ request: URLRequest, session: URLSession) async -> FetchOutcome {
        let state = Mutex((hops: 0, blockedPrivate: false, tooMany: false))
        let rule: Hops.Rule = { was, new, _ in
            guard let to = new.url, let scheme = to.scheme?.lowercased(), scheme == "http" || scheme == "https" else {
                state.withLock { $0.blockedPrivate = true }
                return nil
            }
            guard PageReading.isPublic(to.absoluteString) else {
                state.withLock { $0.blockedPrivate = true }
                return nil
            }
            let allowed = state.withLock { s -> Bool in
                if s.hops >= WatchCheck.maxRedirects { s.tooMany = true; return false }
                s.hops += 1
                return true
            }
            guard allowed else { return nil }
            var next = URLRequest(url: to)
            next.timeoutInterval = requestTimeout
            next.setValue(Web.appAgent, forHTTPHeaderField: "User-Agent")
            if let accept = was.value(forHTTPHeaderField: "Accept") { next.setValue(accept, forHTTPHeaderField: "Accept") }
            if was.url?.host?.lowercased() == to.host?.lowercased() {
                if let etag = was.value(forHTTPHeaderField: "If-None-Match") { next.setValue(etag, forHTTPHeaderField: "If-None-Match") }
                if let mod = was.value(forHTTPHeaderField: "If-Modified-Since") { next.setValue(mod, forHTTPHeaderField: "If-Modified-Since") }
            }
            return next
        }

        do {
            let (data, resp) = try await session.data(for: request, hops: rule)
            let flags = state.withLock { $0 }
            if flags.blockedPrivate { return FetchOutcome(status: .privateUrl, finalUrl: request.url?.absoluteString ?? "") }
            if flags.tooMany { return FetchOutcome(status: .failed, finalUrl: request.url?.absoluteString ?? "") }
            guard let http = resp as? HTTPURLResponse else {
                return FetchOutcome(status: .failed, finalUrl: request.url?.absoluteString ?? "")
            }
            let finalUrl = http.url?.absoluteString ?? request.url?.absoluteString ?? ""
            let code = http.statusCode
            let etag = http.value(forHTTPHeaderField: "ETag") ?? ""
            let modified = http.value(forHTTPHeaderField: "Last-Modified") ?? ""
            let ct = http.mimeType ?? http.value(forHTTPHeaderField: "Content-Type") ?? ""
            if code == 304 {
                return FetchOutcome(status: .notModified, httpCode: 304, finalUrl: finalUrl, contentType: ct, etag: etag, modified: modified)
            }
            if code == 401 || code == 402 || code == 403 {
                return FetchOutcome(status: .blocked, httpCode: code, finalUrl: finalUrl, contentType: ct, etag: etag, modified: modified)
            }
            if code == 404 || code == 410 {
                return FetchOutcome(status: .gone, httpCode: code, finalUrl: finalUrl, contentType: ct, etag: etag, modified: modified)
            }
            guard (200..<300).contains(code) else {
                return FetchOutcome(status: .failed, httpCode: code, finalUrl: finalUrl, contentType: ct, etag: etag, modified: modified)
            }
            return FetchOutcome(status: .ok, httpCode: code, finalUrl: finalUrl, body: Data(data.prefix(maxBodyBytes)), contentType: ct, etag: etag, modified: modified, encodingName: http.textEncodingName)
        } catch {
            let flags = state.withLock { $0 }
            if flags.blockedPrivate { return FetchOutcome(status: .privateUrl, finalUrl: request.url?.absoluteString ?? "") }
            return FetchOutcome(status: .failed, finalUrl: request.url?.absoluteString ?? "")
        }
    }

    nonisolated private static func requestPath(_ url: URL) -> String {
        let p = url.path.isEmpty ? "/" : url.path
        if let q = url.query, !q.isEmpty { return "\(p)?\(q)" }
        return p
    }
}
