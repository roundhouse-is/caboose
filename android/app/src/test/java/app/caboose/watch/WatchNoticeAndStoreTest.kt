package app.caboose.watch

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.actions.ActionsStore
import app.caboose.actions.MorningAlarm
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.work.Notif
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import java.util.TimeZone

/** Verifies watch notification filtering, MorningAlarm markNotified, empty-due delivery, and updateSettings clamping. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WatchNoticeAndStoreTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val db by lazy { AppDb.get(ctx) }
    private val dao by lazy { db.watches() }
    private val folders by lazy { FolderDesk.dao(ctx) }
    private val nm by lazy { ctx.getSystemService(NotificationManager::class.java) }
    private var prevZone = TimeZone.getDefault()
    private var prevLocale = Locale.getDefault()

    @Before fun up() {
        val offset = 12 - ZonedDateTime.now(ZoneOffset.UTC).hour
        prevZone = TimeZone.getDefault()
        prevLocale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.ofOffset("UTC", ZoneOffset.ofHours(offset))))
        Locale.setDefault(Locale.ENGLISH)
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        nm.cancelAll()
        Notif.channels(ctx)
        ctx.getSharedPreferences("morning_said", Context.MODE_PRIVATE).edit().clear().commit()
        Prefs.get(ctx).update { it.copy(watchAllPaused = false, watchEventDayChecks = false, watchDigestDay = "") }
        runBlocking {
            dao.clearEvents()
            dao.clearSources()
            dao.clearWatches()
            folders.clear()
        }
    }

    @After fun down() {
        nm.cancelAll()
        ctx.getSharedPreferences("morning_said", Context.MODE_PRIVATE).edit().clear().commit()
        Prefs.get(ctx).update { it.copy(watchAllPaused = false, watchEventDayChecks = false, watchDigestDay = "") }
        TimeZone.setDefault(prevZone)
        Locale.setDefault(prevLocale)
        runBlocking {
            dao.clearEvents()
            dao.clearSources()
            dao.clearWatches()
            folders.clear()
        }
    }

    @Test fun shouldDeliverFiltersDoneAndInactiveWatchStatesExceptEnded() {
        val active = WatchRow(id = 1L, title = "Kestrel", goal = "Delays", state = WatchState.ON, createdAt = 1L, updatedAt = 1L)
        val openCheckIn = WatchEventRow(id = 10L, watchId = 1L, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Still watching Kestrel?", checkedAt = 2L)
        val doneCheckIn = openCheckIn.copy(doneAt = 3L)
        val notifiedCheckIn = openCheckIn.copy(notifiedAt = 3L)
        val baseline = openCheckIn.copy(kind = WatchEventKind.BASELINE)
        val endedEvent = openCheckIn.copy(kind = WatchEventKind.ENDED)

        assertTrue(WatchNotifier.shouldDeliver(openCheckIn, active))
        assertFalse(WatchNotifier.shouldDeliver(doneCheckIn, active))
        assertFalse(WatchNotifier.shouldDeliver(notifiedCheckIn, active))
        assertFalse(WatchNotifier.shouldDeliver(baseline, active))

        for (st in listOf(WatchState.BLOCKED, WatchState.FAILED, WatchState.NEW, WatchState.NEEDS_YOU, WatchState.ON_OPEN)) {
            assertTrue(st, WatchNotifier.shouldDeliver(openCheckIn, active.copy(state = st)))
        }
        for (st in listOf(WatchState.DRAFT, WatchState.PAUSED, WatchState.SNOOZED, WatchState.ENDED, WatchState.ARCHIVED)) {
            assertFalse(st, WatchNotifier.shouldDeliver(openCheckIn, active.copy(state = st)))
            assertFalse(st, WatchNotifier.shouldDeliver(openCheckIn.copy(kind = WatchEventKind.ACTION), active.copy(state = st)))
        }
        assertTrue(WatchNotifier.shouldDeliver(endedEvent, active.copy(state = WatchState.ENDED)))
    }

    @Test fun morningCandidatesExcludeDoneEventsAndSnoozedOrDraftWatches() = runBlocking {
        val now = ZonedDateTime.now().withHour(12).withMinute(0).withSecond(0).withNano(0)
        val ms = now.toInstant().toEpochMilli()

        val activeId = dao.insertWatch(WatchRow(title = "Active", goal = "News", state = WatchState.ON, createdAt = ms - 86_400_000L, updatedAt = ms))
        val snoozedId = dao.insertWatch(WatchRow(title = "Snoozed", goal = "News", state = WatchState.SNOOZED, snoozeUntil = ms + 86_400_000L, createdAt = ms - 86_400_000L, updatedAt = ms))
        val pausedId = dao.insertWatch(WatchRow(title = "Paused", goal = "News", state = WatchState.PAUSED, createdAt = ms - 86_400_000L, updatedAt = ms))
        val draftId = dao.insertWatch(WatchRow(title = "Draft", goal = "News", state = WatchState.DRAFT, createdAt = ms - 86_400_000L, updatedAt = ms))

        val openKey = WatchNoticePolicy.morningKey(activeId, "still:open")
        val doneKey = WatchNoticePolicy.morningKey(activeId, "still:done")
        val doneActionKey = WatchNoticePolicy.morningKey(activeId, "action:done")
        val snoozedKey = WatchNoticePolicy.morningKey(snoozedId, "still:snoozed")
        val pausedKey = WatchNoticePolicy.morningKey(pausedId, "still:paused")
        val draftKey = WatchNoticePolicy.morningKey(draftId, "still:draft")

        dao.insertEvent(WatchEventRow(watchId = activeId, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Still watching Active?", checkedAt = ms, morningKey = openKey))
        dao.insertEvent(WatchEventRow(watchId = activeId, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Answered check-in", checkedAt = ms, morningKey = doneKey, doneAt = ms))
        dao.insertEvent(WatchEventRow(watchId = activeId, kind = WatchEventKind.ACTION, sourceKind = WatchSourceKind.OFFICIAL, title = "Done action", checkedAt = ms, morningKey = doneActionKey, doneAt = ms))
        dao.insertEvent(WatchEventRow(watchId = snoozedId, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Still watching Snoozed?", checkedAt = ms, morningKey = snoozedKey))
        dao.insertEvent(WatchEventRow(watchId = pausedId, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Still watching Paused?", checkedAt = ms, morningKey = pausedKey))
        dao.insertEvent(WatchEventRow(watchId = draftId, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Still watching Draft?", checkedAt = ms, morningKey = draftKey))

        val ids = ActionsStore.morningCandidates(ctx, db, now, mailAccounts = emptyList()).map { it.id }.toSet()
        assertTrue(openKey in ids)
        assertFalse(doneKey in ids)
        assertFalse(doneActionKey in ids)
        assertFalse(snoozedKey in ids)
        assertFalse(pausedKey in ids)
        assertFalse(draftKey in ids)
    }

    @Test fun morningAlarmMarksSpokenWatchEventsNotifiedSoNextDaySkipsThem() = runBlocking {
        val now = ZonedDateTime.now().withHour(12).withMinute(0).withSecond(0).withNano(0)
        val ms = now.toInstant().toEpochMilli()
        val wid = dao.insertWatch(WatchRow(title = "Kestrel", goal = "Delays", state = WatchState.ON, createdAt = ms - 86_400_000L, updatedAt = ms))
        val explicitKey = WatchNoticePolicy.morningKey(wid, "still:explicit")
        val fallbackDedup = "still:fallback"
        val fallbackKey = WatchNoticePolicy.morningKey(wid, fallbackDedup)
        val untouchedKey = WatchNoticePolicy.morningKey(wid, "still:untouched")

        val explicitId = dao.insertEvent(WatchEventRow(watchId = wid, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Still watching Kestrel?", checkedAt = ms, morningKey = explicitKey))
        val fallbackId = dao.insertEvent(WatchEventRow(watchId = wid, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Still watching Kestrel fallback?", checkedAt = ms, dedupKey = fallbackDedup, morningKey = ""))
        val untouchedId = dao.insertEvent(WatchEventRow(watchId = wid, kind = WatchEventKind.CHECK_IN, sourceKind = WatchSourceKind.OFFICIAL, title = "Unspoken check-in", checkedAt = ms, morningKey = untouchedKey))

        val marked = MorningAlarm.markWatchEventsNotified(db, setOf(explicitKey, fallbackKey, "letter:1:0"), ms)
        assertEquals(setOf(explicitId, fallbackId), marked.toSet())
        val byId = dao.eventsOf(wid).associateBy { it.id }
        assertEquals(ms, byId.getValue(explicitId).notifiedAt)
        assertEquals(ms, byId.getValue(fallbackId).notifiedAt)
        assertEquals(0L, byId.getValue(untouchedId).notifiedAt)

        val nextDayIds = ActionsStore.morningCandidates(ctx, db, now.plusDays(1), mailAccounts = emptyList()).map { it.id }.toSet()
        assertFalse(explicitKey in nextDayIds)
        assertFalse(fallbackKey in nextDayIds)
        assertTrue(untouchedKey in nextDayIds)
    }

    @Test fun watchSchedulerDeliversUnnotifiedEventsEvenWhenDueIsEmpty() = runBlocking {
        val now = ZonedDateTime.now().withHour(12).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
        val wid = dao.insertWatch(WatchRow(title = "Kestrel", goal = "Delays", state = WatchState.ON, createdAt = now - 86_400_000L, updatedAt = now, lastAttemptedAt = now))
        val evId = dao.insertEvent(
            WatchEventRow(
                watchId = wid,
                kind = WatchEventKind.CHECK_IN,
                sourceKind = WatchSourceKind.OFFICIAL,
                title = "Still watching Kestrel?",
                checkedAt = now - 3_600_000L,
                dedupKey = "still:$wid:nodeal:2027-01-01",
                morningKey = WatchNoticePolicy.morningKey(wid, "still:$wid:nodeal:2027-01-01"),
            )
        )

        val outcomes = WatchScheduler.runDue(ctx, open = false, now = now)
        assertTrue(outcomes.isEmpty())
        val stored = dao.eventsOf(wid).single { it.id == evId }
        assertEquals(now, stored.notifiedAt)
        assertTrue(nm.activeNotifications.isNotEmpty())
    }

    /** Proves updateSettings routes through WatchFollowUpRules clamping (individual branches covered in WatchRulesTest; Robolectric has no default network). */
    @Test fun updateSettingsClampsFollowUpModeAtStoreBoundary() = runBlocking {
        val now = System.currentTimeMillis()
        val healthId = folders.insert(Folder(name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = now, checkedAt = now, seenAt = now))
        val healthWatchId = dao.insertWatch(WatchRow(title = "Clinic", goal = "Hours", folderId = healthId, state = WatchState.ON, followUpMode = WatchFollowUpMode.REPORT_DEEP, createdAt = now, updatedAt = now))
        dao.insertSource(WatchSourceRow(watchId = healthWatchId, slot = WatchSourceSlot.OFFICIAL, url = "https://clinic.example/hours"))

        WatchDesk.updateSettings(
            ctx = ctx,
            id = healthWatchId,
            title = "Clinic",
            goal = "Hours",
            officialUrl = "https://clinic.example/hours",
            externalEnabled = false,
            query = "",
            notifyPolicy = WatchNotifyPolicy.ESSENTIAL,
            followUpMode = WatchFollowUpMode.REPORT_DEEP,
            eventDayChecks = false,
            now = now + 1000L,
        )
        assertEquals(WatchFollowUpMode.REPORT, dao.watch(healthWatchId)!!.followUpMode)

        val localWatchId = dao.insertWatch(WatchRow(title = "Router", goal = "Status", state = WatchState.ON, followUpMode = WatchFollowUpMode.REPORT_DEEP, createdAt = now, updatedAt = now))
        dao.insertSource(WatchSourceRow(watchId = localWatchId, slot = WatchSourceSlot.OFFICIAL, url = "https://public.example/status"))
        WatchDesk.updateSettings(
            ctx = ctx,
            id = localWatchId,
            title = "Router",
            goal = "Status",
            officialUrl = "http://127.0.0.1:8080/status",
            externalEnabled = false,
            query = "",
            notifyPolicy = WatchNotifyPolicy.ESSENTIAL,
            followUpMode = WatchFollowUpMode.REPORT_DEEP,
            eventDayChecks = false,
            now = now + 1000L,
        )
        assertEquals(WatchFollowUpMode.REPORT, dao.watch(localWatchId)!!.followUpMode)
    }
}
