package app.caboose.watch

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Shared standing-watch contract tests driven by `/watch-rules.json` (mirrored on iPhone). */
class WatchRulesTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/watch-rules.json")!!.readText()).jsonObject

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = this[k]?.jsonPrimitive?.boolean ?: false
    private fun JsonObject.i(k: String, d: Int = 0) = this[k]?.jsonPrimitive?.int ?: d
    private fun JsonObject.l(k: String, d: Long = 0L) = this[k]?.jsonPrimitive?.long ?: d
    private fun JsonObject.d(k: String) = this[k]?.jsonPrimitive?.doubleOrNull
    private fun JsonObject.sl(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun JsonObject.il(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.long }

    @Test
    fun limitsMatchSharedContract() {
        val limits = doc.getValue("limits").jsonObject
        assertEquals(limits.i("maxActiveNonPrice"), WatchLimits.MAX_ACTIVE_NON_PRICE)
        assertEquals(limits.i("maxDiffBytes"), WatchLimits.MAX_DIFF_BYTES)
        assertEquals(limits.i("maxSnapshotBytes"), WatchLimits.MAX_SNAPSHOT_BYTES)
        assertEquals(limits.i("maxNewPagesPerSearch"), WatchLimits.MAX_NEW_PAGES_PER_SEARCH)
        assertEquals(limits.i("maxToldSummaries"), WatchLimits.MAX_TOLD_SUMMARIES)
        assertEquals(limits.i("thinTextChars"), WatchLimits.THIN_TEXT_CHARS)
        assertEquals(limits.i("maxTransientFailures"), WatchLimits.MAX_TRANSIENT_FAILURES)
        assertEquals(limits.l("failedAfterHours") * 3_600_000L, WatchLimits.FAILED_AFTER_MS)
        assertEquals(limits.i("goneConsecutiveDays"), WatchLimits.GONE_CONSECUTIVE_DAYS)
        assertEquals(limits.i("quietStartHour"), WatchLimits.QUIET_START_HOUR)
        assertEquals(limits.i("quietEndHour"), WatchLimits.QUIET_END_HOUR)
        assertEquals(limits.d("semanticGoalThreshold"), WatchLimits.SEMANTIC_GOAL_THRESHOLD)
        assertEquals(limits.d("sameEventThreshold"), WatchLimits.SAME_EVENT_THRESHOLD)
        assertEquals(limits.i("fingerprintHammingLimit"), WatchLimits.FINGERPRINT_HAMMING_LIMIT)
        assertEquals(limits.i("iosRoundRobinMin"), WatchLimits.IOS_ROUND_ROBIN_MIN)
        assertEquals(limits.i("iosRoundRobinMax"), WatchLimits.IOS_ROUND_ROBIN_MAX)
        assertEquals(limits.i("iosPlannedNoticesCeiling"), WatchLimits.IOS_PLANNED_NOTICES_CEILING)
        assertEquals(limits.s("lockedTitle") to limits.s("lockedText"), WatchNoticePolicy.lockedNotice())
        assertEquals(limits.s("runTimesKind"), WatchRunTimes.KIND_WATCHING)
    }

    @Test
    fun startPlanningFollowsAdr0003AndPrivacyDefaults() {
        for (el in doc.getValue("start").jsonArray) {
            val c = el.jsonObject
            val origin = when (c.s("origin")) {
                "share_chip" -> WatchStart.Origin.SHARE_CHIP
                "hub_add" -> WatchStart.Origin.HUB_ADD
                else -> WatchStart.Origin.CHAT
            }
            val got = WatchStart.plan(
                WatchStart.Request(
                    title = c.s("title"),
                    goal = c.s("goal"),
                    url = c.s("url"),
                    query = c.s("query"),
                    isEntity = c.b("isEntity"),
                    includeExternalNews = c.b("includeExternalNews"),
                    origin = origin,
                    autoMode = c.b("autoMode"),
                    toolAlways = c.b("toolAlways"),
                    temporaryChat = c.b("temporaryChat"),
                    activeNonPriceCount = c.i("activeNonPriceCount"),
                    capsAllowsWeb = c.b("capsAllowsWeb"),
                    modelsLoaded = c.b("modelsLoaded"),
                    existingFolderTracker = c.s("existingFolderTracker").ifBlank { null },
                )
            )
            val name = c.s("name")
            when (c.s("expectOutcome")) {
                "ready" -> {
                    val ready = got as WatchStart.Plan.Ready
                    assertEquals(name, c.s("expectKind"), ready.kind)
                    assertEquals(name, c.s("expectConsent"), ready.consent.name.lowercase())
                    assertEquals(name, c.b("expectAutoModeBadge"), ready.autoModeBadge)
                    assertEquals(name, c.b("expectStartPolling"), ready.startPollingImmediately)
                    assertEquals(name, c.sl("expectSlots"), ready.sources.map { it.slot })
                    assertEquals(name, c.b("expectExternalEnabled"), ready.externalEnabled)
                }
                "cap_reached" -> assertTrue(name, got is WatchStart.Plan.CapReached)
                "temp_chat_prose" -> assertTrue(name, got is WatchStart.Plan.TempChatProse)
                "link_existing_tracker" -> assertTrue(name, got is WatchStart.Plan.LinkExistingTracker)
                "blocked_by_capability" -> assertTrue(name, got is WatchStart.Plan.BlockedByCapability)
                else -> error("Unknown expectOutcome: ${c.s("expectOutcome")}")
            }
        }
    }

    @Test
    fun feedAutodiscoveryParentIndexAndParsers() {
        val feeds = doc.getValue("feeds").jsonObject
        for (el in feeds.getValue("autodiscovery").jsonArray) {
            val c = el.jsonObject
            val links = WatchFeeds.discoverFeedLinks(c.s("html"), c.s("baseUrl")).map { it.url }
            assertEquals(c.s("name"), c.sl("expectUrls"), links)
        }
        for (el in feeds.getValue("parentIndex").jsonArray) {
            val c = el.jsonObject
            val expected = c["expect"]?.takeIf { it is JsonPrimitive }?.jsonPrimitive?.contentOrNull
            assertEquals(c.s("name"), expected, WatchFeeds.parentIndexUrl(c.s("url")))
        }
        for (el in feeds.getValue("indexPosts").jsonArray) {
            val c = el.jsonObject
            val posts = WatchFeeds.discoverIndexPosts(c.s("html"), c.s("indexUrl"), c.s("originalPostUrl")).map { it.url }
            assertEquals(c.s("name"), c.sl("expectUrls"), posts)
        }
        for (el in feeds.getValue("parsers").jsonArray) {
            val c = el.jsonObject
            val parsed = WatchFeeds.parseFeed(c.s("body"), c.s("baseUrl"))!!
            assertEquals(c.s("name"), c.s("expectFormat"), parsed.format)
            assertEquals(c.s("name"), c.i("expectCount"), parsed.items.size)
            assertEquals(c.s("name"), c.s("expectFirstId"), parsed.items.first().id)
            assertEquals(c.s("name"), c.s("expectFirstUrl"), parsed.items.first().url)
            assertEquals(c.s("name"), c.s("expectFirstTitle"), parsed.items.first().title)
        }
    }

    @Test
    fun relativeTimeAndCounterNormalization() {
        for (el in doc.getValue("normalize").jsonArray) {
            val c = el.jsonObject
            val h1 = WatchTextNorm.sha256Hex(WatchTextNorm.canonicalForHash(WatchTextNorm.normalizeVolatile(c.s("before"))))
            val h2 = WatchTextNorm.sha256Hex(WatchTextNorm.canonicalForHash(WatchTextNorm.normalizeVolatile(c.s("after"))))
            assertEquals(c.s("name"), c.b("expectSameHash"), h1 == h2)
        }
    }

    @Test
    fun groundingGateHandlesActionDowngradeDropAndDueDay() {
        for (el in doc.getValue("grounding").jsonArray) {
            val c = el.jsonObject
            val candObj = c.getValue("candidate").jsonObject
            val candidate = WatchGate.CandidateUpdate(
                summary = candObj.s("summary"),
                goalChance = candObj.d("goalChance"),
                actionChance = candObj.d("actionChance"),
                changeQuote = candObj.s("changeQuote"),
                actionQuote = candObj.s("actionQuote"),
                candidateUrl = candObj.s("candidateUrl"),
                terminalClaim = candObj.s("terminalClaim"),
            )
            val got = WatchGate.evaluate(
                candidate = candidate,
                fetchedText = c.s("fetchedText"),
                verifiedNewUrls = c.sl("verifiedNewUrls").toSet(),
                knownUrlsBefore = c.sl("knownUrlsBefore").toSet(),
                today = LocalDate.parse(c.s("today")),
                watchType = c.s("watchType"),
            )
            val name = c.s("name")
            if (c.s("expectDecision") == "drop") {
                val drop = got as WatchGate.Decision.Drop
                assertEquals(name, c.s("expectReason"), drop.reason)
            } else {
                val pub = got as WatchGate.Decision.Publish
                assertEquals(name, c.s("expectKind"), pub.kind)
                assertEquals(name, c.s("expectDueDay"), pub.dueDay)
                assertEquals(name, c.b("expectDowngraded"), pub.downgradedFromAction)
                if (c.containsKey("expectTerminal")) {
                    assertEquals(name, c.s("expectTerminal"), pub.terminalState)
                }
            }
        }
    }

    @Test
    fun dedupQuietHoursDigestAndNoticeCeiling() {
        val sec = doc.getValue("dedupAndNotices").jsonObject
        for (el in sec.getValue("canonicalUrls").jsonArray) {
            val c = el.jsonObject
            assertEquals(c.s("name"), c.b("expectSame"), WatchDedup.canonicalKey(c.s("a")) == WatchDedup.canonicalKey(c.s("b")))
        }
        for (el in sec.getValue("duplicates").jsonArray) {
            val c = el.jsonObject
            val got = WatchDedup.isDuplicate(
                candidateUrl = c.s("candidateUrl"),
                candidateTitle = c.s("candidateTitle"),
                candidateSummary = c.s("candidateSummary"),
                candidateFingerprint = "",
                sameEventScore = c.d("sameEventScore"),
                seenUrls = c.sl("seenUrls").toSet(),
                seenFingerprints = c.sl("seenFingerprints").toSet(),
                toldSummaries = c.sl("toldSummaries"),
            )
            assertEquals(c.s("name"), c.b("expectDuplicate"), got)
        }
        for (el in sec.getValue("notices").jsonArray) {
            val c = el.jsonObject
            val events = c.getValue("events").jsonArray.map { e ->
                val o = e.jsonObject
                WatchNoticePolicy.PendingEvent(
                    id = o.l("id"),
                    watchId = o.l("watchId"),
                    kind = o.s("kind"),
                    title = o.s("title"),
                    morningKey = o.s("morningKey"),
                    policy = o.s("policy"),
                    eventDayBypass = o.b("eventDayBypass"),
                )
            }
            val plan = WatchNoticePolicy.plan(
                events = events,
                nowLocal = LocalDateTime.parse(c.s("nowLocal")),
                alreadySaidKeys = c.sl("alreadySaidKeys").toSet(),
                digestDay = c.s("digestDay"),
            )
            val name = c.s("name")
            assertEquals(name, c.il("expectImmediateIds"), plan.immediate.map { it.id })
            assertEquals(name, c.il("expectDigestIds"), plan.digest.map { it.id })
            assertEquals(name, c.il("expectHeldIds"), plan.heldForMorning.map { it.id })
            val expectDay = c["expectDigestDay"]?.takeIf { it is JsonPrimitive }?.jsonPrimitive?.contentOrNull
            assertEquals(name, expectDay, plan.digestDayToSave)
        }
        for (el in sec.getValue("iosCeiling").jsonArray) {
            val c = el.jsonObject
            assertEquals(c.s("name"), c.i("expect"), WatchNoticePolicy.availableNoticeSlots(c.i("alreadyScheduled"), c.i("requested")))
        }
    }

    @Test
    fun failuresCompoundPartialAndPostRestoreFallback() {
        val sec = doc.getValue("failuresAndRestore").jsonObject
        for (el in sec.getValue("http").jsonArray) {
            val c = el.jsonObject
            val got = WatchLifecycle.classifyHttp(
                status = c.i("status"),
                isThin = c.b("isThin"),
                hasFeed = c.b("hasFeed"),
                robotsStatus = c.s("robotsStatus"),
                isClosedHost = c.b("isClosedHost"),
            )
            val name = c.s("name")
            when (c.s("expect")) {
                "ok" -> assertEquals(name, WatchLifecycle.HttpOutcome.Ok, got)
                "not_modified" -> assertEquals(name, WatchLifecycle.HttpOutcome.NotModified, got)
                "gone" -> assertEquals(name, WatchLifecycle.HttpOutcome.Gone, got)
                "transient" -> assertEquals(name, WatchLifecycle.HttpOutcome.Transient, got)
                "on_open" -> assertEquals(name, c.s("expectFault"), (got as WatchLifecycle.HttpOutcome.OnOpen).fault)
                "blocked" -> assertEquals(name, c.s("expectFault"), (got as WatchLifecycle.HttpOutcome.Blocked).fault)
                else -> error("Unknown expect: ${c.s("expect")}")
            }
        }
        for (el in sec.getValue("transient").jsonArray) {
            val c = el.jsonObject
            val got = WatchLifecycle.applyTransientFailure(c.i("consecutive"), c.l("firstFailureAt"), c.l("now"))
            assertEquals(c.s("name"), c.s("expectState"), got.state)
            assertEquals(c.s("name"), c.b("expectFlag"), got.flagUser)
        }
        for (el in sec.getValue("gone").jsonArray) {
            val c = el.jsonObject
            val got = WatchLifecycle.applyGoneDay(c.s("goneSinceDay"), c.s("today"))
            assertEquals(c.s("name"), c.b("expectEnded"), got.ended)
            assertEquals(c.s("name"), c.s("expectSince"), got.goneSinceDay)
        }
        val cp = sec.getValue("compoundPartial").jsonObject
        val cpSources = cp.getValue("sources").jsonArray.mapIndexed { i, e ->
            val o = e.jsonObject
            WatchSourceSummary(id = i + 1L, watchId = 1L, slot = o.s("slot"), state = o.s("state"))
        }
        val agg = WatchLifecycle.aggregate(cp.s("watchType"), WatchState.ON, 0L, cpSources, false, false, "", 0L, 1000L)
        assertEquals(cp.s("expectState"), agg.state)
        assertEquals(cp.b("expectPartialFailure"), agg.partialSourceFailure)
        assertEquals(cp.b("expectEnded"), agg.ended)

        val pr = sec.getValue("postRestore").jsonObject
        val diff = WatchTextNorm.compareSnapshot(pr.s("oldHash"), emptyMap(), pr.s("oldSnapshot"), pr.s("newText"))
        assertEquals(pr.b("expectPostRestoreRebaseline"), diff.isPostRestoreRebaseline)
        assertEquals(pr.b("expectInitialBaseline"), diff.isInitialBaseline)
    }

    @Test
    fun privacyLockSnoozeAutoEndAndRoundRobin() {
        val sec = doc.getValue("privacyAndLifecycle").jsonObject
        for (el in sec.getValue("healthLock").jsonArray) {
            val c = el.jsonObject
            val locked = WatchLock.inheritsHealthLock(c.l("folderId"), c.b("isHealthFolder"))
            assertEquals(c.s("name"), c.b("expectLocked"), locked)
            assertEquals(c.s("name"), c.b("expectMaySearch"), WatchLock.maySearchPublicly(locked))
        }
        for (el in sec.getValue("privateUrlSearch").jsonArray) {
            val c = el.jsonObject
            assertEquals(c.s("name"), c.b("expectMaySearch"), WatchLock.maySearchPublicly(false, c.s("url")))
        }
        for (el in sec.getValue("snoozeAndAutoEnd").jsonArray) {
            val c = el.jsonObject
            val w = WatchSummary(
                id = 1L,
                title = "Test",
                goal = "Status",
                kind = c.s("watchType").ifBlank { WatchType.PAGE },
                state = c.s("state"),
                snoozeUntil = c.l("snoozeUntil"),
                terminalState = c.s("terminalState"),
                eventEndAt = c.l("eventEndAt"),
            )
            val now = c.l("now")
            assertEquals(c.s("name"), c.b("expectDue"), WatchSchedule.isDue(w, now, globalPaused = false, eventDaySettingEnabled = false))
            val agg = WatchLifecycle.aggregate(w.kind, w.state, w.snoozeUntil, emptyList(), false, false, w.terminalState, w.eventEndAt, now)
            assertEquals(c.s("name"), c.s("expectState"), agg.state)
        }
        val rr = sec.getValue("roundRobin").jsonObject
        val watches = rr.getValue("watches").jsonArray.map { e ->
            val o = e.jsonObject
            WatchSummary(
                id = o.l("id"),
                title = "W${o.l("id")}",
                goal = "Goal",
                kind = WatchType.PAGE,
                state = o.s("state"),
                createdAt = o.l("createdAt"),
                lastAttemptedAt = o.l("lastAttemptedAt"),
            )
        }
        val picked = WatchSchedule.selectDue(watches, now = rr.l("now"), batchLimit = rr.i("batchLimit")).map { it.id }
        assertEquals(rr.s("name"), rr.il("expectIds"), picked)
        assertTrue(WatchEntity.promiseDisclaimer(isIos = true).startsWith("No live gate or belt alerts."))
        assertTrue(WatchEntity.promiseDisclaimer(isIos = false).startsWith("No live gate or belt alerts."))
        assertTrue(WatchLock.shouldCreateAnchoredChat(null))
        assertFalse(WatchLock.shouldCreateAnchoredChat("chat-1"))
    }

    @Test
    fun followUpAvailabilityLinksAndValidationMatchSharedVectors() {
        val sec = doc.getValue("followUp").jsonObject
        assertEquals(sec.i("maxLinkedPages"), WatchFollowUpRules.MAX_LINKED_PAGES)
        assertEquals(sec.i("maxSearches"), WatchFollowUpRules.MAX_SEARCHES)
        for (el in sec.getValue("availability").jsonArray) {
            val c = el.jsonObject
            val got = WatchFollowUpRules.availability(
                isHealthLocked = c.b("isHealthLocked"),
                officialUrl = c.s("officialUrl"),
                temporaryChat = c.b("temporaryChat"),
                hasNetwork = c.b("hasNetwork"),
            )
            assertEquals(c.s("name"), c.b("expectAllowed"), got.allowed)
            assertEquals(c.s("name"), c.b("expectHide"), got.hideOption)
        }
        val lu = sec.getValue("linkedUrls").jsonObject
        assertEquals(
            lu.s("name"),
            lu.sl("expectUrls"),
            WatchFollowUpRules.extractLinkedOfficialUrls(lu.s("html"), lu.s("baseUrl")),
        )
        for (el in sec.getValue("validation").jsonArray) {
            val c = el.jsonObject
            val got = WatchFollowUpRules.parseAndValidate(
                raw = c.s("raw"),
                evidenceText = c.s("evidenceText"),
                verifiedUrls = c.sl("verifiedUrls").toSet(),
                eventDueDay = c.s("eventDueDay"),
                verifiedQuote = c.s("verifiedQuote"),
                today = LocalDate.parse(c.s("today")),
                pagesChecked = emptyList(),
                searchQuery = "",
                nowMs = 1_798_790_400_000L,
            )
            val name = c.s("name")
            assertEquals(name, c.s("expectActionUrl"), got.actionUrl)
            assertEquals(name, c.s("expectActionLabel"), got.actionUrlLabel)
            assertEquals(name, c.s("expectDueDay"), got.dueDay)
            assertEquals(name, c.s("expectMailTo"), got.mailTo)
            assertEquals(name, c.b("expectHasDraft"), got.hasMailDraft)
        }
    }

    @Test
    fun watchStillCheckInRulesAndNoticesMatchSharedVectors() {
        val sec = doc.getValue("checkIn").jsonObject
        assertEquals(sec.l("quietMonths"), WatchStillRules.QUIET_MONTHS)
        assertEquals(sec.l("ageMonths"), WatchStillRules.AGE_MONTHS)
        for (el in sec.getValue("cases").jsonArray) {
            val c = el.jsonObject
            val createdMs = LocalDate.parse(c.s("created")).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            val stillMs = c.s("stillAt").takeIf { it.isNotBlank() }?.let {
                LocalDate.parse(it).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            } ?: 0L
            val watch = WatchSummary(
                id = 1L,
                title = "Kestrel Winter Log",
                goal = "Updates",
                kind = WatchType.PAGE,
                state = c.s("state"),
                stillAt = stillMs,
                createdAt = createdMs,
            )
            val events = c.s("lastEvent").takeIf { it.isNotBlank() }?.let { day ->
                val ms = LocalDate.parse(day).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                listOf(WatchEventSummary(id = 1L, watchId = 1L, kind = WatchEventKind.FYI, sourceKind = WatchSourceKind.OFFICIAL, title = "Update", checkedAt = ms))
            }.orEmpty()
            val got = WatchStillRules.evaluate(listOf(watch), events, LocalDate.parse(c.s("today")), java.time.ZoneOffset.UTC)
            val name = c.s("name")
            if (c.b("expectRow")) {
                assertEquals(name, c.s("expectWhy"), got?.why)
                assertEquals(name, c.s("expectTitle"), got?.title)
            } else {
                assertNull(name, got)
            }
        }
        val first = WatchStillRules.CheckIn(1L, "Still watching Kestrel?", "nodeal", "still:1:nodeal:2027-01-01", "watch:1:still")
        assertTrue(WatchStillRules.shouldRecord(first, emptyList()))
        assertFalse(WatchStillRules.shouldRecord(first, listOf(
            WatchEventSummary(id = 9L, watchId = 1L, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = first.title, checkedAt = 1L, dedupKey = first.windowKey, doneAt = 0L),
        )))
        assertFalse(WatchStillRules.shouldRecord(first, listOf(
            WatchEventSummary(id = 10L, watchId = 1L, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = first.title, checkedAt = 1L, dedupKey = first.windowKey, doneAt = 2L),
        )))
        for (el in sec.getValue("notices").jsonArray) {
            val c = el.jsonObject
            val events = c.getValue("events").jsonArray.map { e ->
                val o = e.jsonObject
                WatchNoticePolicy.PendingEvent(
                    id = o.l("id"),
                    watchId = o.l("watchId"),
                    kind = o.s("kind"),
                    title = o.s("title"),
                    morningKey = o.s("morningKey"),
                    policy = o.s("policy"),
                )
            }
            val plan = WatchNoticePolicy.plan(events, LocalDateTime.parse(c.s("nowLocal")), emptySet(), "")
            assertEquals(c.s("name"), c.il("expectImmediateIds"), plan.immediate.map { it.id })
            assertEquals(c.s("name"), c.il("expectHeldIds"), plan.heldForMorning.map { it.id })
        }
    }

    @Test
    fun parseFeedRejectsHtmlWithFeedLikeTagsAndAllowsXmlProlog() {
        val htmlDoc = "<!DOCTYPE html><html><body><feedback-widget>Rate us</feedback-widget><feed-card>Post</feed-card></body></html>"
        val htmlFrag = "<div><feedback-widget></feedback-widget><code>&lt;feed&gt;</code></div>"
        val htmlChannel = "<html><body><channel><item><title>Not RSS</title></item></channel></body></html>"
        val htmlDoctypeWithFeed = "<?xml version=\"1.0\"?><!DOCTYPE html><html><feed></feed></html>"
        assertNull(WatchFeeds.parseFeed(htmlDoc, "https://kestrel.example/page"))
        assertNull(WatchFeeds.parseFeed(htmlFrag, "https://kestrel.example/page"))
        assertNull(WatchFeeds.parseFeed(htmlChannel, "https://kestrel.example/page"))
        assertNull(WatchFeeds.parseFeed(htmlDoctypeWithFeed, "https://kestrel.example/page"))

        val prologRss = "\uFEFF  <?xml version=\"1.0\" encoding=\"utf-8\"?><!-- note --><!DOCTYPE rss [<!ELEMENT rss ANY>]>" +
            "<rss version=\"2.0\"><channel><title>Kestrel</title><item><guid>r1</guid><title>Update</title>" +
            "<link>https://kestrel.example/post/1</link></item></channel></rss>"
        val parsedRss = WatchFeeds.parseFeed(prologRss, "https://kestrel.example/rss.xml")
        assertEquals(WatchFeeds.FORMAT_RSS, parsedRss?.format)
        assertEquals(1, parsedRss?.items?.size)

        val bareChannel = "<channel><title>Kestrel</title><item><guid>c1</guid><title>Bare</title>" +
            "<link>https://kestrel.example/post/2</link></item></channel>"
        val parsedBare = WatchFeeds.parseFeed(bareChannel, "https://kestrel.example/rss.xml")
        assertEquals(WatchFeeds.FORMAT_RSS, parsedBare?.format)
        assertEquals(1, parsedBare?.items?.size)
    }

    @Test
    fun actionChanceSnoozedCapAutoEndAndRawDiff() {
        val text = "Batch 2 ships next week. Read the note whenever you like."
        val explicitNoAction = WatchGate.evaluate(
            candidate = WatchGate.CandidateUpdate(
                summary = "Batch 2 note",
                goalChance = 0.9,
                actionChance = 0.0,
                changeQuote = "Batch 2 ships next week.",
                actionQuote = "Read the note whenever you like.",
                candidateUrl = "https://kestrel.example/status",
            ),
            fetchedText = text,
            verifiedNewUrls = emptySet(),
            knownUrlsBefore = emptySet(),
            today = LocalDate.parse("2027-01-01"),
        ) as WatchGate.Decision.Publish
        assertEquals(WatchEventKind.FYI, explicitNoAction.kind)
        assertFalse(explicitNoAction.downgradedFromAction)

        val nullActionChance = WatchGate.evaluate(
            candidate = WatchGate.CandidateUpdate(
                summary = "Batch 2 action",
                goalChance = 0.9,
                actionChance = null,
                changeQuote = "Batch 2 ships next week.",
                actionQuote = "Read the note whenever you like.",
                candidateUrl = "https://kestrel.example/status",
            ),
            fetchedText = text,
            verifiedNewUrls = emptySet(),
            knownUrlsBefore = emptySet(),
            today = LocalDate.parse("2027-01-01"),
        ) as WatchGate.Decision.Publish
        assertEquals(WatchEventKind.ACTION, nullActionChance.kind)

        assertTrue(WatchState.SNOOZED in WatchState.activeCapStates)

        val endAt = 100_000_000L
        assertTrue(WatchLifecycle.shouldAutoEndEntity(WatchType.ENTITY, WatchState.ON, "", endAt, endAt + WatchLimits.EVENT_END_GRACE_MS))
        assertFalse(WatchLifecycle.shouldAutoEndEntity(WatchType.ENTITY, WatchState.ON, "", endAt, endAt + WatchLimits.EVENT_END_GRACE_MS - 1L))
        assertFalse(WatchLifecycle.shouldAutoEndEntity(WatchType.ENTITY, WatchState.DRAFT, "", endAt, endAt + WatchLimits.EVENT_END_GRACE_MS))
        assertFalse(WatchLifecycle.shouldAutoEndEntity(WatchType.ENTITY, WatchState.PAUSED, "", endAt, endAt + WatchLimits.EVENT_END_GRACE_MS))
        assertFalse(WatchLifecycle.shouldAutoEndEntity(WatchType.PAGE, WatchState.ON, "", endAt, endAt + WatchLimits.EVENT_END_GRACE_MS))

        val oldSnapshot = "Title\nPosted <rel_time>\nLine to keep"
        val deletedOnly = WatchTextNorm.compareSnapshot(
            oldHash = "oldhash",
            oldSectionHashes = mapOf("intro" to "h1"),
            oldSnapshot = oldSnapshot,
            newNormalized = "Title\nPosted <rel_time>",
            newRawText = "Title\nPosted today",
        )
        assertEquals("", deletedOnly.diffText)

        val rawAdded = WatchTextNorm.diffRawBlocks(
            oldSnapshot = oldSnapshot,
            newRawText = "Title\nPosted today\nLine to keep\nPosted today: 12 comments on Batch 2 delay.",
        )
        assertEquals("Posted today: 12 comments on Batch 2 delay.", rawAdded)
    }

    @Test
    fun onOpenWatchesSkippedByDefaultAndSelectedOnOpen() {
        val now = 1_800_000_000_000L
        val onOpen = WatchSummary(id = 1L, title = "SPA", goal = "Updates", kind = WatchType.PAGE, state = WatchState.ON_OPEN)
        val blocked = WatchSummary(id = 2L, title = "Login", goal = "Updates", kind = WatchType.PAGE, state = WatchState.BLOCKED)
        val paused = WatchSummary(id = 3L, title = "Paused", goal = "Updates", kind = WatchType.PAGE, state = WatchState.PAUSED)
        val draft = WatchSummary(id = 4L, title = "Draft", goal = "Updates", kind = WatchType.PAGE, state = WatchState.DRAFT)
        val ended = WatchSummary(id = 5L, title = "Ended", goal = "Updates", kind = WatchType.PAGE, state = WatchState.ENDED)
        val archived = WatchSummary(id = 6L, title = "Past", goal = "Updates", kind = WatchType.PAGE, state = WatchState.ARCHIVED)
        val active = WatchSummary(id = 7L, title = "Active", goal = "Updates", kind = WatchType.PAGE, state = WatchState.ON)

        assertFalse(WatchSchedule.isDue(onOpen, now, globalPaused = false, eventDaySettingEnabled = false))
        assertFalse(WatchSchedule.isDue(onOpen, now, globalPaused = false, eventDaySettingEnabled = false, includeOnOpen = false))
        assertTrue(WatchSchedule.isDue(onOpen, now, globalPaused = false, eventDaySettingEnabled = false, includeOnOpen = true))
        assertFalse(WatchSchedule.isDue(onOpen, now, globalPaused = true, eventDaySettingEnabled = false, includeOnOpen = true))

        val recent = onOpen.copy(lastAttemptedAt = now - 1_000L)
        val stale = onOpen.copy(lastAttemptedAt = now - WatchLimits.DEFAULT_OPEN_REFRESH_MS)
        assertFalse(WatchSchedule.isDue(recent, now, false, false, WatchLimits.DEFAULT_OPEN_REFRESH_MS, includeOnOpen = true))
        assertTrue(WatchSchedule.isDue(stale, now, false, false, WatchLimits.DEFAULT_OPEN_REFRESH_MS, includeOnOpen = true))

        for (other in listOf(blocked, paused, draft, ended, archived)) {
            assertFalse(other.state, WatchSchedule.isDue(other, now, false, false, includeOnOpen = true))
        }

        val all = listOf(onOpen, blocked, paused, draft, ended, archived, active)
        assertEquals(listOf(7L), WatchSchedule.selectDue(all, now = now).map { it.id })
        assertEquals(
            listOf(1L, 7L),
            WatchSchedule.selectDue(all, now = now, minIntervalMs = WatchLimits.DEFAULT_OPEN_REFRESH_MS, includeOnOpen = true).map { it.id },
        )
    }

    @Test
    fun entityFactsMatchSharedVectorsAndJudgePrompt() {
        val sec = doc.getValue("entityFacts").jsonObject
        assertEquals(sec.i("maxFacts"), WatchLimits.MAX_ENTITY_FACTS)
        assertEquals(sec.i("maxLabelChars"), WatchLimits.MAX_ENTITY_FACT_LABEL_CHARS)
        assertEquals(sec.i("maxValueChars"), WatchLimits.MAX_ENTITY_FACT_VALUE_CHARS)
        for (el in sec.getValue("cases").jsonArray) {
            val c = el.jsonObject
            val facts = c.getValue("facts").jsonArray.map { fe ->
                val fo = fe.jsonObject
                WatchEntityFact(fo.s("label"), fo.s("value"))
            }
            val expect = c.getValue("expect").jsonArray.map { fe ->
                val fo = fe.jsonObject
                WatchEntityFact(fo.s("label"), fo.s("value"))
            }
            val got = WatchEntityFacts.filterGrounded(c.s("watchType"), facts, c.s("sourceText"))
            assertEquals(c.s("name"), expect, got)
        }

        // WatchGate keeps grounded entity facts, drops ungrounded/gate/belt, and ignores non-entity watches.
        val source = "Flight NV 412 landed at 17:42 at Terminal 1. Gate B14 shown online."
        val entityPub = WatchGate.evaluate(
            candidate = WatchGate.CandidateUpdate(
                summary = "Flight NV 412 arrived",
                goalChance = 0.9,
                actionChance = 0.0,
                changeQuote = "Flight NV 412 landed at 17:42 at Terminal 1.",
                terminalClaim = WatchTerminal.LANDED,
                facts = listOf(
                    WatchEntityFact("Status", "Landed"),
                    WatchEntityFact("Arrival", "17:42"),
                    WatchEntityFact("Gate", "Gate B14"),
                    WatchEntityFact("Delay", "45 min"),
                ),
            ),
            fetchedText = source,
            verifiedNewUrls = emptySet(),
            knownUrlsBefore = emptySet(),
            today = LocalDate.parse("2027-01-01"),
            watchType = WatchType.ENTITY,
        ) as WatchGate.Decision.Publish
        assertEquals(WatchTerminal.LANDED, entityPub.terminalState)
        assertEquals(listOf(WatchEntityFact("Status", "Landed"), WatchEntityFact("Arrival", "17:42")), entityPub.entityFacts)

        val pagePub = WatchGate.evaluate(
            candidate = WatchGate.CandidateUpdate(
                summary = "Page update",
                goalChance = 0.9,
                actionChance = 0.0,
                changeQuote = "Flight NV 412 landed at 17:42 at Terminal 1.",
                facts = listOf(WatchEntityFact("Status", "Landed")),
            ),
            fetchedText = source,
            verifiedNewUrls = emptySet(),
            knownUrlsBefore = emptySet(),
            today = LocalDate.parse("2027-01-01"),
            watchType = WatchType.PAGE,
        ) as WatchGate.Decision.Publish
        assertTrue(pagePub.entityFacts.isEmpty())

        // Judge prompt stays untouched for non-entity and includes optional facts schema for entity.
        assertEquals(WatchJudgeParse.SYSTEM, WatchJudgeParse.systemPrompt(WatchType.PAGE))
        assertFalse(WatchJudgeParse.SYSTEM.contains("\"facts\""))
        val entityPrompt = WatchJudgeParse.systemPrompt(WatchType.ENTITY)
        assertTrue(entityPrompt.contains("\"facts\""))
        assertTrue(entityPrompt.contains("gate or baggage-belt"))

        // Parser handles optional facts, skips malformed items, and defaults missing facts to empty.
        val parsedWithFacts = WatchJudgeParse.parse(
            """{"updates":[{"summary":"NV 412 arrived","goal_yes":0.9,"action_yes":0.0,"change_quote":"NV 412 landed at 17:42.","terminal":"landed","facts":[{"label":"Status","value":"Landed"},{"label":"","value":"skip"},"bad",{"label":"Arrival","value":"17:42"}]}]}"""
        )
        assertEquals(1, parsedWithFacts.size)
        assertEquals(listOf(WatchEntityFact("Status", "Landed"), WatchEntityFact("Arrival", "17:42")), parsedWithFacts.single().facts)
        val parsedLegacy = WatchJudgeParse.parse(
            """{"updates":[{"summary":"Legacy update","goal_yes":0.9,"action_yes":0.0,"change_quote":"Legacy quote here."}]}"""
        )
        assertTrue(parsedLegacy.single().facts.isEmpty())
    }
}
