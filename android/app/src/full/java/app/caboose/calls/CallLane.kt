package app.caboose.calls

import android.app.Notification
import android.app.Person
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.util.Log
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.caboose.BuildConfig
import app.caboose.messages.Apps
import app.caboose.messages.listenerGranted
import app.caboose.ui.C
import app.caboose.ui.Lamp
import app.caboose.ui.T

/** The package of the default phone app, or null when the phone has none. */
internal fun dialerOf(ctx: Context): String? = ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage

/** Missed-call follow-up, in the full flavor only. It hears of notifications from the message listener, behind its own switch. */
object CallLane {
    const val available = true
    private const val TAG = "CabooseCall"
    private val oddKeys = HashSet<String>()

    /** Called for every notification, before Reply help looks at it. A fault here must not stop Reply help. */
    fun posted(svc: NotificationListenerService, sbn: StatusBarNotification) = guarded { onPosted(svc, sbn) }

    fun removed(svc: NotificationListenerService, sbn: StatusBarNotification) = guarded { FollowUps.originalGone(svc, sbn.key) }

    private fun guarded(f: () -> Unit) = try { f() } catch (e: Exception) {
        // The message may quote the notification, so only the type is logged.
        if (BuildConfig.DEBUG) Log.d(TAG, "fault ${e.javaClass.simpleName}")
        Unit
    }

    private fun onPosted(ctx: NotificationListenerService, sbn: StatusBarNotification) {
        val store = CallStore.get(ctx)
        val st = store.state()
        if (!st.on || !st.consented || sbn.packageName == ctx.packageName) return
        val now = System.currentTimeMillis()
        val dialer = dialerOf(ctx)
        val rec = MissedCalls(dialer)
        val n = sbn.notification
        val app = rec.source(sbn.packageName)
        val s = signals(sbn)
        val kind = rec.classify(s)
        if (kind != CallKind.Missed && Apps.of(sbn.packageName) != null) wrote(ctx, sbn)
        if (app == null) return
        val who = if (kind == CallKind.Missed) who(n) else null
        if (BuildConfig.DEBUG) Log.d(TAG, MissedCalls.line(s, kind, who?.let { rec.place(it, st.people) } ?: "unread"))
        when (kind) {
            CallKind.Ignore -> return
            CallKind.Unrecognised -> {
                if (st.phoneSeen(dialer) != null || !oddKeys.add(sbn.key)) return
                val odd = OddNotice(s.pkg, MissedCalls.safeId(s.category), MissedCalls.safeId(s.channelId))
                store.update { x -> x.copy(odd = (x.oddOf(dialer) + odd).takeLast(CallsLabel.FAULT_AFTER)) }
            }
            CallKind.Missed -> {
                store.update { it.copy(recognised = it.recognised + (s.pkg to now)) }
                val isNew = FollowUps.sightings.isNew(sbn.key, n.`when`, now)
                val p = rec.match(who ?: return, st.people) ?: return
                store.update { it.copy(matchedAt = now) }
                if (isNew && st.pausedUntil <= now) FollowUps.missed(ctx, p, app, sbn.key, n.contentIntent, now)
            }
        }
    }

    /** A message from someone whose missed call is on hold. Only the sender's name and the time are read, never the text. */
    private fun wrote(ctx: Context, sbn: StatusBarNotification) {
        if (!FollowUps.holding()) return
        val n = sbn.notification
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        if (style == null && n.category != Notification.CATEGORY_MESSAGE || style?.isGroupConversation == true) return
        val last = style?.messages?.lastOrNull()
        val name = last?.person?.name?.toString() ?: n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        FollowUps.wrote(ctx, name, last?.timestamp ?: sbn.postTime)
    }

    private fun signals(sbn: StatusBarNotification): CallSignals {
        val n = sbn.notification
        val people = people(n)
        return CallSignals(
            pkg = sbn.packageName, category = n.category, channelId = n.channelId,
            callType = if (n.extras.containsKey(EXTRA_CALL_TYPE)) n.extras.getInt(EXTRA_CALL_TYPE) else null,
            flags = n.flags, ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0, groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            hasPerson = people.isNotEmpty(), hasTel = people.any { it.uri?.startsWith("tel:") == true },
        )
    }

    private fun who(n: Notification): CallWho {
        val people = people(n)
        fun text(key: String) = n.extras.getCharSequence(key)?.toString().orEmpty()
        return CallWho(text(Notification.EXTRA_TITLE), text(Notification.EXTRA_TEXT), people.mapNotNull { it.name?.toString() }, people.firstNotNullOfOrNull { p -> p.uri?.takeIf { it.startsWith("tel:") } })
    }

    @Suppress("DEPRECATION")
    private fun people(n: Notification): List<Person> =
        n.extras.getParcelableArrayList<Person>(Notification.EXTRA_PEOPLE_LIST).orEmpty().filterNotNull() + listOfNotNull(n.extras.getParcelable(EXTRA_CALL_PERSON) as? Person)

    /** `Notification.EXTRA_CALL_TYPE` and `EXTRA_CALL_PERSON`, which exist from Android 12. */
    private const val EXTRA_CALL_TYPE = "android.callType"
    private const val EXTRA_CALL_PERSON = "android.callPerson"

    private fun label(ctx: Context) = CallStore.get(ctx).state().label(listenerGranted(ctx), dialerOf(ctx), System.currentTimeMillis())
    /** The state in words, for the Settings list. */
    fun state(ctx: Context): String = label(ctx).word.lowercase().replaceFirstChar { it.uppercase() }
    fun open(ctx: Context) = ctx.startActivity(Intent(ctx, CallsActivity::class.java))

    @Composable
    fun SettingsRow() {
        val ctx = LocalContext.current
        fun read() = label(ctx)
        var label by remember { mutableStateOf(read()) }
        // Read again after coming back from the Calls screen or Android's settings.
        LifecycleResumeEffect(Unit) { label = read(); onPauseOrDispose { } }
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open(ctx) }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp(lamp(label))
            Text("Calls", style = T.body, color = C.text, modifier = Modifier.weight(1f))
            Text(label.word, style = T.monoB, color = C.text2)
        }
    }
}
