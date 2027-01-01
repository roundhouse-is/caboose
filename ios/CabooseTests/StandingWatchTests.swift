import Foundation
import SwiftData
import Testing
@testable import Caboose

/// Standing-watch contract tests consuming shared `watch-rules.json` vectors (owned by Android)
/// plus engine, feed discovery, backup round-trip, partial failure, post-restore, privacy, and round-robin tests.
/// Uses invented data only and never touches the network.
@MainActor @Suite struct StandingWatchTests {
    private func makeApp() throws -> (AppModel, UserDefaults) {
        let store = try Store.temporary()
        let defaults = UserDefaults(suiteName: "standing-watch-\(UUID().uuidString)")!
        let app = AppModel(store: store, defaults: defaults, secrets: Secrets(saved: false))
        return (app, defaults)
    }

    private func comment(_ c: JSON) -> Comment { "\(c["name"]?.text ?? c.encoded)" }

    private func parseLocalMoment(_ raw: String) throws -> (day: Day, hour: Int) {
        let parts = raw.split(separator: "T")
        let day = try #require(Day(String(parts[0])))
        let hm = parts.count > 1 ? parts[1].split(separator: ":") : []
        let hour = hm.first.flatMap { Int($0) } ?? 0
        return (day, hour)
    }

    // MARK: Shared watch-rules.json contract vectors

    @Test func limitsMatchSharedVector() throws {
        let limits = try #require(vectors("watch-rules")["limits"])
        #expect(limits["maxActiveNonPrice"]?.count == StandingWatchRules.maxActiveWatches)
        #expect(limits["maxDiffBytes"]?.count == StandingWatchRules.maxDiffBytes)
        #expect(limits["maxSnapshotBytes"]?.count == StandingWatchRules.maxSnapshotBytes)
        #expect(limits["maxNewPagesPerSearch"]?.count == StandingWatchRules.maxNewPagesPerSearchCheck)
        #expect(limits["maxToldSummaries"]?.count == StandingWatchRules.maxToldSummaries)
        #expect(limits["thinTextChars"]?.count == StandingWatchRules.thinTextChars)
        #expect(limits["maxTransientFailures"]?.count == StandingWatchRules.failureCountThreshold)
        #expect(limits["failedAfterHours"]?.count == Int(StandingWatchRules.failureDurationSeconds / 3600))
        #expect(limits["quietStartHour"]?.count == StandingWatchRules.quietStartHour)
        #expect(limits["quietEndHour"]?.count == StandingWatchRules.quietEndHour)
        #expect(limits["semanticGoalThreshold"]?.double == StandingWatchRules.decisionThreshold)
        #expect(limits["sameEventThreshold"]?.double == StandingWatchRules.sameEventThreshold)
        #expect(limits["fingerprintHammingLimit"]?.count == StandingWatchRules.fingerprintHammingLimit)
        #expect(limits["iosRoundRobinMin"]?.count == StandingWatchRules.minBackgroundBatchSize)
        #expect(limits["iosRoundRobinMax"]?.count == StandingWatchRules.maxBackgroundBatchSize)
        #expect(limits["iosPlannedNoticesCeiling"]?.count == StandingWatchRules.iosPlannedNoticesCeiling)
        #expect(limits["eventEndGraceHours"]?.count == StandingWatchRules.eventAutoEndHoursAfter)
        #expect(limits["lockedTitle"]?.text == StandingWatchRules.lockedNoticeTitle)
        #expect(limits["lockedText"]?.text == StandingWatchRules.lockedNoticeBody)
        #expect(limits["runTimesKind"]?.text == RunTimes.Kind.watching.rawValue)
    }

    @Test func startConsentAndSlotsMatchSharedVectors() throws {
        let cases = try #require(vectors("watch-rules")["start"]?.items)
        #expect(!cases.isEmpty)
        for c in cases {
            let origin = StandingWatchRules.StartOrigin(rawValue: c["origin"]?.text ?? "chat") ?? .chat
            let tracker = c["existingFolderTracker"]?.text ?? ""
            let plan = StandingWatchRules.planStart(StandingWatchRules.StartRequest(
                title: c["title"]?.text ?? "",
                goal: c["goal"]?.text ?? "",
                url: c["url"]?.text ?? "",
                query: c["query"]?.text ?? "",
                isEntity: c["isEntity"]?.flag ?? false,
                includeExternalNews: c["includeExternalNews"]?.flag ?? false,
                origin: origin,
                autoMode: c["autoMode"]?.flag ?? false,
                toolAlways: c["toolAlways"]?.flag ?? false,
                temporaryChat: c["temporaryChat"]?.flag ?? false,
                activeNonPriceCount: c["activeNonPriceCount"]?.count ?? 0,
                capsAllowsWeb: c["capsAllowsWeb"]?.flag ?? true,
                modelsLoaded: c["modelsLoaded"]?.flag ?? true,
                existingFolderTracker: tracker.isEmpty ? nil : tracker
            ))
            switch c["expectOutcome"]?.text {
            case "ready":
                guard case .ready(let kind, let consent, let badge, let ext, let sources, let pollNow) = plan else {
                    Issue.record("expected ready for \(comment(c)), got \(plan)")
                    continue
                }
                #expect(kind.rawValue == c["expectKind"]?.text, comment(c))
                #expect(consent.rawValue == c["expectConsent"]?.text, comment(c))
                #expect(badge == c["expectAutoModeBadge"]?.flag, comment(c))
                #expect(pollNow == c["expectStartPolling"]?.flag, comment(c))
                #expect(ext == c["expectExternalEnabled"]?.flag, comment(c))
                #expect(sources.map(\.slot.rawValue) == (c["expectSlots"]?.items?.compactMap(\.text) ?? []), comment(c))
            case "cap_reached":
                if case .capReached(let limit) = plan {
                    #expect(limit == StandingWatchRules.maxActiveWatches, comment(c))
                } else {
                    Issue.record("expected capReached for \(comment(c)), got \(plan)")
                }
            case "temp_chat_prose":
                if case .tempChatProse(let msg) = plan {
                    #expect(!msg.isEmpty, comment(c))
                } else {
                    Issue.record("expected tempChatProse for \(comment(c)), got \(plan)")
                }
            case "link_existing_tracker":
                if case .linkExistingTracker(let name, _) = plan {
                    #expect(name == tracker, comment(c))
                } else {
                    Issue.record("expected linkExistingTracker for \(comment(c)), got \(plan)")
                }
            case "blocked_by_capability":
                if case .blockedByCapability(let blocker) = plan {
                    #expect(!blocker.isEmpty, comment(c))
                } else {
                    Issue.record("expected blockedByCapability for \(comment(c)), got \(plan)")
                }
            default:
                Issue.record("unknown expectOutcome for \(comment(c))")
            }
        }
    }

    @Test func feedDiscoveryAndParsersMatchSharedVectors() throws {
        let feeds = try #require(vectors("watch-rules")["feeds"])

        for c in try #require(feeds["autodiscovery"]?.items) {
            let base = try #require(URL(string: c["baseUrl"]?.text ?? ""))
            let got = WatchFeeds.discoverFeeds(html: c["html"]?.text ?? "", baseUrl: base).map(\.absoluteString)
            #expect(got == (c["expectUrls"]?.items?.compactMap(\.text) ?? []), comment(c))
        }

        for c in try #require(feeds["parentIndex"]?.items) {
            let url = try #require(URL(string: c["url"]?.text ?? ""))
            let got = WatchFeeds.parentIndexURLs(for: url).first?.absoluteString
            #expect(got == c["expect"]?.text, comment(c))
        }

        for c in try #require(feeds["indexPosts"]?.items) {
            let indexUrl = try #require(URL(string: c["indexUrl"]?.text ?? ""))
            let origUrl = try #require(URL(string: c["originalPostUrl"]?.text ?? ""))
            let got = WatchFeeds.extractBlogIndexLinks(html: c["html"]?.text ?? "", indexUrl: indexUrl, originalUrl: origUrl).map(\.url)
            #expect(got == (c["expectUrls"]?.items?.compactMap(\.text) ?? []), comment(c))
        }

        for c in try #require(feeds["parsers"]?.items) {
            let base = try #require(URL(string: c["baseUrl"]?.text ?? ""))
            let body = Data((c["body"]?.text ?? "").utf8)
            let parsed = try #require(WatchFeeds.parse(data: body, baseUrl: base), comment(c))
            #expect(parsed.format.rawValue == c["expectFormat"]?.text, comment(c))
            #expect(parsed.items.count == c["expectCount"]?.count, comment(c))
            #expect(parsed.items.first?.id == c["expectFirstId"]?.text, comment(c))
            #expect(parsed.items.first?.url == c["expectFirstUrl"]?.text, comment(c))
            #expect(parsed.items.first?.title == c["expectFirstTitle"]?.text, comment(c))
        }
    }

    @Test func relativeTimeAndCounterNormalizationMatchesSharedVectors() throws {
        let cases = try #require(vectors("watch-rules")["normalize"]?.items)
        for c in cases {
            let before = StandingWatchRules.sha256Hex(StandingWatchRules.canonicalForHash(StandingWatchRules.normalizeForHash(c["before"]?.text ?? "")))
            let after = StandingWatchRules.sha256Hex(StandingWatchRules.canonicalForHash(StandingWatchRules.normalizeForHash(c["after"]?.text ?? "")))
            #expect((before == after) == (c["expectSameHash"]?.flag ?? false), comment(c))
        }
    }

    @Test func groundingGateMatchesSharedVectors() throws {
        let cases = try #require(vectors("watch-rules")["grounding"]?.items)
        for c in cases {
            let today = try #require(Day(c["today"]?.text ?? ""))
            let watchType = StandingWatchType(rawValue: c["watchType"]?.text ?? "page") ?? .page
            let cand = try #require(c["candidate"])
            let decision = StandingWatchRules.gate(
                candidate: StandingWatchRules.CandidateUpdate(
                    summary: cand["summary"]?.text ?? "",
                    goalChance: cand["goalChance"]?.double,
                    actionChance: cand["actionChance"]?.double,
                    changeQuote: cand["changeQuote"]?.text ?? "",
                    actionQuote: cand["actionQuote"]?.text ?? "",
                    candidateUrl: cand["candidateUrl"]?.text ?? "",
                    pageDate: cand["pageDate"]?.text ?? "",
                    sameEventScore: cand["sameEventScore"]?.double,
                    terminalClaim: cand["terminalClaim"]?.text ?? ""
                ),
                fetchedText: c["fetchedText"]?.text ?? "",
                verifiedNewUrls: Set(c["verifiedNewUrls"]?.items?.compactMap(\.text) ?? []),
                knownUrlsBefore: Set(c["knownUrlsBefore"]?.items?.compactMap(\.text) ?? []),
                today: today,
                watchType: watchType
            )
            switch c["expectDecision"]?.text {
            case "publish":
                guard case .publish(let kind, _, _, _, let dueDay, let terminal, let downgraded) = decision else {
                    Issue.record("expected publish for \(comment(c)), got \(decision)")
                    continue
                }
                #expect(kind.rawValue == c["expectKind"]?.text, comment(c))
                #expect(dueDay == (c["expectDueDay"]?.text ?? ""), comment(c))
                #expect(downgraded == (c["expectDowngraded"]?.flag ?? false), comment(c))
                if let wantTerm = c["expectTerminal"]?.text {
                    #expect(terminal?.rawValue == wantTerm, comment(c))
                }
            case "drop":
                guard case .drop(let reason) = decision else {
                    Issue.record("expected drop for \(comment(c)), got \(decision)")
                    continue
                }
                #expect(reason == c["expectReason"]?.text, comment(c))
            default:
                Issue.record("unknown expectDecision for \(comment(c))")
            }
        }
    }

    @Test func dedupNoticesAndCeilingMatchSharedVectors() throws {
        let block = try #require(vectors("watch-rules")["dedupAndNotices"])

        for c in try #require(block["canonicalUrls"]?.items) {
            let same = StandingWatchRules.canonicalUrl(c["a"]?.text ?? "") == StandingWatchRules.canonicalUrl(c["b"]?.text ?? "")
            #expect(same == (c["expectSame"]?.flag ?? false), comment(c))
        }

        for c in try #require(block["duplicates"]?.items) {
            let got = StandingWatchRules.isDuplicate(
                candidateUrl: c["candidateUrl"]?.text ?? "",
                candidateTitle: c["candidateTitle"]?.text ?? "",
                candidateSummary: c["candidateSummary"]?.text ?? "",
                sameEventScore: c["sameEventScore"]?.double,
                seenUrls: Set(c["seenUrls"]?.items?.compactMap(\.text) ?? []),
                seenFingerprints: Set(c["seenFingerprints"]?.items?.compactMap(\.text) ?? []),
                toldSummaries: c["toldSummaries"]?.items?.compactMap(\.text) ?? []
            )
            #expect(got == (c["expectDuplicate"]?.flag ?? false), comment(c))
        }

        for c in try #require(block["notices"]?.items) {
            let (today, hour) = try parseLocalMoment(c["nowLocal"]?.text ?? "")
            let events = (c["events"]?.items ?? []).map { e in
                let rawId = e["id"]?.count ?? 0
                let rawWid = e["watchId"]?.count ?? 0
                return StandingWatchRules.PendingNotice(
                    id: UUID(uuidString: String(format: "00000000-0000-0000-0000-%012d", rawId))!,
                    watchId: UUID(uuidString: String(format: "00000000-0000-0000-0001-%012d", rawWid))!,
                    level: WatchEventLevel(rawValue: e["kind"]?.text ?? "fyi") ?? .fyi,
                    title: e["title"]?.text ?? "",
                    morningKey: e["morningKey"]?.text ?? "",
                    policy: WatchNotifyMode(rawValue: e["policy"]?.text ?? "essential") ?? .essential,
                    eventDayBypass: e["eventDayBypass"]?.flag ?? false
                )
            }
            func tailId(_ id: UUID) -> Int { Int(id.uuidString.suffix(12)) ?? -1 }
            let plan = StandingWatchRules.planNotifications(
                events: events,
                today: today,
                hour: hour,
                alreadySaidKeys: Set(c["alreadySaidKeys"]?.items?.compactMap(\.text) ?? []),
                digestDay: c["digestDay"]?.text ?? ""
            )
            #expect(plan.immediate.map { tailId($0.id) } == (c["expectImmediateIds"]?.items?.compactMap(\.count) ?? []), comment(c))
            #expect(plan.digest.map { tailId($0.id) } == (c["expectDigestIds"]?.items?.compactMap(\.count) ?? []), comment(c))
            #expect(plan.heldForMorning.map { tailId($0.id) } == (c["expectHeldIds"]?.items?.compactMap(\.count) ?? []), comment(c))
            #expect(plan.digestDayToSave == c["expectDigestDay"]?.text, comment(c))
        }

        for c in try #require(block["iosCeiling"]?.items) {
            let got = StandingWatchRules.availableNoticeSlots(
                alreadyScheduled: c["alreadyScheduled"]?.count ?? 0,
                requested: c["requested"]?.count ?? 0
            )
            #expect(got == c["expect"]?.count, comment(c))
        }
    }

    @Test func failuresCompoundPartialAndPostRestoreMatchSharedVectors() throws {
        let block = try #require(vectors("watch-rules")["failuresAndRestore"])

        for c in try #require(block["http"]?.items) {
            let got = StandingWatchRules.classifyHttp(
                status: c["status"]?.count ?? 0,
                isThin: c["isThin"]?.flag ?? false,
                hasFeed: c["hasFeed"]?.flag ?? false,
                robotsStatus: c["robotsStatus"]?.text ?? "allowed",
                isClosedHost: c["isClosedHost"]?.flag ?? false
            )
            #expect(got.rawValue == c["expect"]?.text, comment(c))
        }

        for c in try #require(block["transient"]?.items) {
            let consecutive = (c["consecutive"]?.count ?? 0) + 1
            let firstMs = c["firstFailureAt"]?.count ?? 0
            let nowMs = c["now"]?.count ?? 0
            let firstDate: Date? = firstMs > 0 ? Date(milliseconds: firstMs) : (consecutive > 1 ? Date(milliseconds: 0) : nil)
            let flagged = StandingWatchRules.shouldFlagFailed(
                consecutiveFailures: consecutive,
                firstFailureAt: firstDate,
                now: Date(milliseconds: nowMs)
            )
            #expect((flagged ? "failed" : "on") == c["expectState"]?.text, comment(c))
        }

        for c in try #require(block["gone"]?.items) {
            let since = c["goneSinceDay"]?.text ?? ""
            let today = try #require(Day(c["today"]?.text ?? ""))
            let ended = since.isEmpty ? false : StandingWatchRules.shouldEndGone(goneSinceDay: since, today: today)
            #expect(ended == (c["expectEnded"]?.flag ?? false), comment(c))
        }

        let partial = try #require(block["compoundPartial"])
        let sources = (partial["sources"]?.items ?? []).map { s in
            StandingWatchRules.SourceSnapshot(
                slot: WatchSourceSlot(rawValue: s["slot"]?.text ?? "official") ?? .official,
                state: WatchSourceState(rawValue: s["state"]?.text ?? "on") ?? .on
            )
        }
        let agg = StandingWatchRules.aggregateState(
            watchType: .compound,
            current: .on,
            snoozedUntilDay: "",
            today: Day("2027-01-01")!,
            sources: sources,
            hasUnreadAction: false,
            hasUnreadFyi: false,
            terminalReason: nil,
            eventEndAt: nil,
            now: Date(milliseconds: 1_000)
        )
        #expect(agg.state.rawValue == partial["expectState"]?.text)
        #expect(agg.partialSourceFailure == (partial["expectPartialFailure"]?.flag ?? false))
        #expect(agg.ended == (partial["expectEnded"]?.flag ?? false))

        let postRestore = try #require(block["postRestore"])
        let diff = StandingWatchRules.compareSnapshot(
            oldHash: postRestore["oldHash"]?.text ?? "",
            oldSectionHashes: [:],
            oldSnapshot: postRestore["oldSnapshot"]?.text ?? "",
            newNormalized: StandingWatchRules.normalizeForHash(postRestore["newText"]?.text ?? "")
        )
        #expect(diff.isPostRestoreRebaseline == (postRestore["expectPostRestoreRebaseline"]?.flag ?? false))
        #expect(diff.isInitialBaseline == (postRestore["expectInitialBaseline"]?.flag ?? false))
    }

    @Test func privacySnoozeAutoEndAndRoundRobinMatchSharedVectors() throws {
        let block = try #require(vectors("watch-rules")["privacyAndLifecycle"])

        for c in try #require(block["healthLock"]?.items) {
            let folderId = c["folderId"]?.count ?? 0
            let isHealth = folderId > 0 && (c["isHealthFolder"]?.flag ?? false)
            #expect(isHealth == (c["expectLocked"]?.flag ?? false), comment(c))
            #expect(StandingWatchRules.maySearchPublicly(inheritsHealthLock: isHealth) == (c["expectMaySearch"]?.flag ?? false), comment(c))
        }

        for c in try #require(block["privateUrlSearch"]?.items) {
            let got = StandingWatchRules.maySearchPublicly(inheritsHealthLock: false, url: c["url"]?.text ?? "")
            #expect(got == (c["expectMaySearch"]?.flag ?? false), comment(c))
        }

        for c in try #require(block["snoozeAndAutoEnd"]?.items) {
            let state = StandingWatchState(rawValue: c["state"]?.text ?? "on") ?? .on
            let watchType = StandingWatchType(rawValue: c["watchType"]?.text ?? "page") ?? .page
            let snoozeMs = c["snoozeUntil"]?.count ?? 0
            let nowMs = c["now"]?.count ?? 0
            let endMs = c["eventEndAt"]?.count ?? 0
            let terminal = (c["terminalState"]?.text ?? "").isEmpty ? nil : WatchTerminalReason(rawValue: c["terminalState"]!.text!)
            let now = Date(milliseconds: nowMs)
            let snoozeDate: Date? = snoozeMs > 0 ? Date(milliseconds: snoozeMs) : nil
            let endDate: Date? = endMs > 0 ? Date(milliseconds: endMs) : nil
            let due = StandingWatchRules.dueWatchesForBackground(
                [StandingWatchRules.DueInput(
                    id: UUID(uuidString: "00000000-0000-0000-0000-000000000001")!,
                    state: state,
                    snoozedUntilDay: "",
                    snoozedUntil: snoozeDate,
                    hasBackgroundSource: true,
                    hasOnOpenSource: false,
                    lastAttemptedAt: nil,
                    lastCheckedAt: nil,
                    createdAt: Date(milliseconds: 1)
                )],
                now: now,
                today: Day(now, TimeZone(identifier: "UTC")!)
            )
            let agg = StandingWatchRules.aggregateState(
                watchType: watchType,
                current: state,
                snoozedUntilDay: "",
                snoozedUntil: snoozeDate,
                today: Day(now, TimeZone(identifier: "UTC")!),
                sources: [StandingWatchRules.SourceSnapshot(slot: .official, state: .on)],
                hasUnreadAction: false,
                hasUnreadFyi: false,
                terminalReason: terminal,
                eventEndAt: endDate,
                now: now
            )
            let wantDue = c["expectDue"]?.flag ?? false
            #expect((!due.isEmpty && !agg.ended) == wantDue, comment(c))
            #expect(agg.state.rawValue == c["expectState"]?.text, comment(c))
        }

        let rr = try #require(block["roundRobin"])
        let now = Date(milliseconds: rr["now"]?.count ?? 0)
        let limit = rr["batchLimit"]?.count ?? 3
        let items = (rr["watches"]?.items ?? []).map { w in
            let id = w["id"]?.count ?? 0
            let lastMs = w["lastAttemptedAt"]?.count ?? 0
            return StandingWatchRules.DueInput(
                id: UUID(uuidString: String(format: "00000000-0000-0000-0000-%012d", id))!,
                state: StandingWatchState(rawValue: w["state"]?.text ?? "on") ?? .on,
                snoozedUntilDay: "",
                hasBackgroundSource: true,
                hasOnOpenSource: false,
                lastAttemptedAt: lastMs > 0 ? Date(milliseconds: lastMs) : nil,
                lastCheckedAt: nil,
                createdAt: Date(milliseconds: w["createdAt"]?.count ?? 0)
            )
        }
        let picked = StandingWatchRules.dueWatchesForBackground(items, now: now, today: Day(now, TimeZone(identifier: "UTC")!), batchSize: limit)
            .map { Int($0.uuidString.suffix(12)) ?? -1 }
        #expect(picked == (rr["expectIds"]?.items?.compactMap(\.count) ?? []))
    }

    // MARK: Engine, feed-rot, backup, partial failure & wake-id integration

    @Test func backgroundTaskIdentifierIsPermitted() {
        let ids = (Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String]) ?? []
        #expect(ids.contains(WatchCheck.wakeId))
        #expect(WatchCheck.wakeId.hasSuffix(".watching"))
    }

    @Test func unchanged304MakesZeroModelCallsAndFeedDiscoversNewPost() async throws {
        let (app, defaults) = try makeApp()
        let postUrl = "https://kestrel.example/log/winter-build-log"
        let feedUrl = "https://kestrel.example/log/rss.xml"
        let initialHtml = """
        <html><head>
        <title>Kestrel Winter Build Log</title>
        <link rel="alternate" type="application/rss+xml" href="\(feedUrl)">
        </head><body><main><h1>Winter Log</h1><p>Posted 2 days ago. 14 comments. Batch 2 ships on schedule.</p></main></body></html>
        """
        let feedV1 = """
        <?xml version="1.0"?><rss version="2.0"><channel><title>Kestrel Log</title><item><guid>p1</guid><title>Winter log</title><link>\(postUrl)</link></item></channel></rss>
        """
        let feedV2 = """
        <?xml version="1.0"?><rss version="2.0"><channel><title>Kestrel Log</title>
        <item><guid>p2</guid><title>December update</title><link>https://kestrel.example/log/december-log</link><description>Confirm your shipping address by 18 Jan to keep your Batch 2 slot.</description></item>
        <item><guid>p1</guid><title>Winter log</title><link>\(postUrl)</link></item></channel></rss>
        """

        let feedState = LockBox(feedV1)
        let page304 = LockBox(false)
        let checker = WatchCheck(defaults: defaults) { req in
            let u = req.url?.absoluteString ?? ""
            if u.hasSuffix("/robots.txt") {
                return WatchCheck.FetchOutcome(status: .ok, httpCode: 200, finalUrl: u, body: Data("User-agent: *\nAllow: /\n".utf8))
            }
            if u == feedUrl {
                return WatchCheck.FetchOutcome(status: .ok, httpCode: 200, finalUrl: u, body: Data(feedState.value.utf8), contentType: "application/rss+xml", etag: "\"f\"")
            }
            if u == postUrl {
                if page304.value {
                    return WatchCheck.FetchOutcome(status: .notModified, httpCode: 304, finalUrl: u, etag: "\"p1\"")
                }
                return WatchCheck.FetchOutcome(status: .ok, httpCode: 200, finalUrl: u, body: Data(initialHtml.utf8), contentType: "text/html", etag: "\"p1\"")
            }
            return WatchCheck.FetchOutcome(status: .gone, httpCode: 404, finalUrl: u)
        }

        let desk = WatchDesk(app, checker: checker)
        desk.evaluateHook = { req in
            #expect(req.untrustedDiff.contains("<web_text trust=\"untrusted\">"))
            return WatchEvalAnswer(
                summary: "Batch 2 address needed",
                title: "December update",
                changeQuote: "December update",
                actionQuote: "Confirm your shipping address by 18 Jan to keep your Batch 2 slot.",
                candidateUrl: "https://kestrel.example/log/december-log",
                goalChance: 0.9,
                actionChance: 0.95
            )
        }

        guard case .created(let id, .draftAskFirst) = desk.createWatch(title: "Kestrel Log", goal: "Delays or actions", url: postUrl) else {
            Issue.record("expected draft watch")
            return
        }
        let t0 = Date(milliseconds: 1_798_786_800_000) // 2027-01-01
        await desk.startWatching(id, now: t0, zone: TimeZone(identifier: "UTC")!)
        #expect(desk.modelCallCount == 0, "baseline makes zero model calls")
        #expect(desk.sources(of: id).contains { $0.kind == .feed && $0.url == feedUrl })

        // Original page returns 304 and feed has no new posts -> 0 model calls.
        page304.value = true
        await desk.checkWatch(id, now: t0.addingTimeInterval(86_400), zone: TimeZone(identifier: "UTC")!)
        #expect(desk.modelCallCount == 0, "304 + unchanged feed makes zero model calls")

        // Original page stays 304, but feed gains December post -> discovers and gates ACTION with dueDay.
        feedState.value = feedV2
        await desk.checkWatch(id, now: t0.addingTimeInterval(2 * 86_400), zone: TimeZone(identifier: "UTC")!)
        #expect(desk.modelCallCount == 1)
        let actionEvent = try #require(desk.events(of: id).first { $0.level == .action })
        #expect(actionEvent.dueDay == "2027-01-18")
        #expect(actionEvent.morningKey.hasPrefix("watch:"))
        #expect(desk.watch(id)?.state == .needsYou)
    }

    @Test func backupCopyOmitsRawSnapshotAndFlagsPostRestoreBaseline() throws {
        let (app, _) = try makeApp()
        let rawHtml = "<html><body><main>Secret raw snapshot body that must never enter backups.</main></body></html>"
        guard case .created(let id, _) = app.watching.createWatch(title: "Müller Café Straße 東京", goal: "Hours", url: "https://bramwell.example/hours", origin: .hubAdd) else {
            Issue.record("expected created watch")
            return
        }
        let src = try #require(app.watching.sources(of: id).first)
        src.contentHash = StandingWatchRules.sha256Hex("hours")
        src.localSections = ["__all__": rawHtml]
        try app.store.context.save()

        let copy = try #require(WatchCopy.of(app.store))
        let encoded = String(decoding: try JSONEncoder().encode(copy), as: UTF8.self)
        #expect(!encoded.contains("Secret raw snapshot body"), "backup must not hold raw HTML or local snapshot")
        #expect(copy.sources.first?.baselineSnapshot == "")

        copy.restore(into: app.store, folders: [], chats: [:])
        let restoredSrc = try #require(app.store.allWatchSources.first)
        #expect(restoredSrc.baselineEmpty == true)
        #expect(restoredSrc.localSnapshotData.isEmpty)
    }

    @Test func snoozeStopsPollingAndStopReturnsUndo() async throws {
        let (app, defaults) = try makeApp()
        let hits = LockBox(0)
        let checker = WatchCheck(defaults: defaults) { req in
            hits.value += 1
            return WatchCheck.FetchOutcome(status: .ok, httpCode: 200, finalUrl: req.url?.absoluteString ?? "", body: Data("<p>ok</p>".utf8))
        }
        let desk = WatchDesk(app, checker: checker)
        guard case .created(let id, _) = desk.createWatch(title: "Northline", url: "https://northline.example/status", origin: .hubAdd) else {
            Issue.record("expected created watch")
            return
        }
        let today = Day("2027-01-01")!
        let now = Moment(today, 9 * 60).date(TimeZone(identifier: "UTC")!)
        desk.snooze(id, until: Day("2027-01-08")!, now: now)
        await desk.checkWatch(id, now: now, zone: TimeZone(identifier: "UTC")!)
        #expect(hits.value == 0, "snoozed watch performs zero HTTP requests")

        let undo = desk.stop(id, now: now)
        #expect(desk.watch(id)?.state == .ended)
        undo()
        #expect(desk.watch(id)?.state == .snoozed)
    }

    @Test func compoundOfficialBlockedKeepsExternalAliveAndFabricatedPageQuoteDrops() async throws {
        let (app, defaults) = try makeApp()
        let checker = WatchCheck(defaults: defaults) { req in
            let u = req.url?.absoluteString ?? ""
            if u.hasSuffix("/robots.txt") {
                return WatchCheck.FetchOutcome(status: .ok, httpCode: 200, finalUrl: u, body: Data("User-agent: *\nAllow: /\n".utf8))
            }
            if u == "https://kestrel.example/log/post" {
                return WatchCheck.FetchOutcome(status: .blocked, httpCode: 403, finalUrl: u)
            }
            return WatchCheck.FetchOutcome(status: .ok, httpCode: 200, finalUrl: u, body: Data("<main><p>Nothing about delays here.</p></main>".utf8), contentType: "text/html")
        }
        let desk = WatchDesk(app, checker: checker)
        desk.searchHook = { _ in
            WatchSearchOutcome(hits: [WebHit(title: "Kestrel update", url: "https://news.example/kestrel-1", snippet: "No confirmed delay yet.")])
        }
        desk.evaluateHook = { _ in
            WatchEvalAnswer(
                summary: "Fabricated claim",
                title: "Fake delay",
                changeQuote: "This sentence is not in the fetched page.",
                actionQuote: "",
                candidateUrl: "https://kestrel.example/log/post",
                goalChance: 0.9,
                actionChance: 0.1
            )
        }
        guard case .created(let id, _) = desk.createWatch(
            title: "Kestrel Compound",
            goal: "Delays",
            url: "https://kestrel.example/log/post",
            query: "Kestrel delay news",
            includeExternalNews: true,
            origin: .hubAdd
        ) else {
            Issue.record("expected compound watch")
            return
        }
        await desk.checkWatch(id, now: Date(milliseconds: 1_798_786_800_000), zone: TimeZone(identifier: "UTC")!)
        #expect(desk.lastPartialSourceFailure[id] == true)
        #expect(desk.sources(of: id).first { $0.slot == .official }?.state == .blocked)
        #expect(desk.sources(of: id).first { $0.slot == .external }?.state == .on)
        #expect(desk.events(of: id).isEmpty, "ungrounded quote must be dropped silently")
    }
}

nonisolated private final class LockBox<T>: @unchecked Sendable {
    private let lock = NSLock()
    private var storage: T
    init(_ value: T) { storage = value }
    var value: T {
        get { lock.withLock { storage } }
        set { lock.withLock { storage = newValue } }
    }
}
