package app.caboose.messages

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.caboose.MainActivity
import app.caboose.R
import app.caboose.agent.Caps
import app.caboose.agent.Catalog
import app.caboose.data.Prefs
import app.caboose.BuildConfig
import app.caboose.net.ChatEvent
import app.caboose.net.Json
import app.caboose.net.Rh
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.time.Instant
import java.time.ZoneId

/** The system apps whose notifications are looked at. Every other package is dropped on arrival. */
object Apps {
    private val whatsapp = setOf("com.whatsapp", "com.whatsapp.w4b")
    /** False in a flavor that names no SMS apps. The screens then leave SMS out. */
    val readsSms: Boolean get() = SmsApps.packages.isNotEmpty()
    fun of(pkg: String): MsgApp? = when (pkg) { in whatsapp -> MsgApp.WhatsApp; in SmsApps.packages -> MsgApp.Sms; else -> null }

    /** The senders this flavor can read, with only the apps it can read. One stored by the other flavor stays stored and is not listed. */
    fun readable(contacts: List<Contact>): List<Contact> =
        if (readsSms) contacts else contacts.mapNotNull { c -> (c.apps - MsgApp.Sms).takeIf { it.isNotEmpty() }?.let { c.copy(apps = it) } }
}

/** A draft that is waiting for the user, for 30 minutes at most. The incoming text ends with the process; the draft itself is also in its buttons, see [Kept]. */
class Pending(
    val id: Int, val contact: Contact, val app: MsgApp, val key: String,
    var reply: Notification.Action?, val open: PendingIntent?, val incoming: String,
    var draft: String, val verdict: Verdict?, val createdAt: Long,
    /** A decision model found the message fit for a reply. Without that a draft waits for the user. */
    val judged: Boolean = false,
) {
    var window: UndoWindow? = null
    var undoSecs = 0
}

object Drafts {
    private val map = java.util.concurrent.ConcurrentHashMap<Int, Pending>()
    private val seen = object : LinkedHashMap<String, Long>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Long>?) = size > 64 }
    private val arrivals = HashMap<String, ArrayDeque<Long>>()
    // A notice from before a restart keeps its id, so a new process must not hand the same one to another person.
    private var next = 1_000_000 + ((System.currentTimeMillis() / 1000) % 10_000_000).toInt()
    @Synchronized fun nextId() = ++next
    fun put(p: Pending) { map[p.id] = p }
    fun get(id: Int): Pending? = map[id]
    fun drop(id: Int) { map.remove(id) }
    fun all(): Collection<Pending> = map.values
    /** Drafts that can still be sent from here, newest first. One that is counting down has its own notification. */
    fun waiting(): List<Pending> = map.values.filter { it.draft.isNotBlank() && it.reply != null && it.window == null && it.verdict?.sensitive != true }.sortedByDescending { it.createdAt }
    fun byKey(key: String) = map.values.filter { it.key == key }
    /** True the first time a notification text is seen, so an updated re-post does not draft twice. */
    /** What Caboose sent, as hashes, so that its line in the chat is not taken for an answer the user typed there. */
    private val ours = HashSet<String>()
    @Synchronized fun sending(key: String, text: String) { ours.add(key + Redact.hash(text)) }
    @Synchronized fun wasOurs(key: String, text: String) = key + Redact.hash(text) in ours
    @Synchronized fun firstSight(tag: String, now: Long): Boolean = if (seen.containsKey(tag)) false else { seen[tag] = now; true }
    @Synchronized fun arrived(contactId: String, now: Long): List<Long> = arrivals.getOrPut(contactId) { ArrayDeque() }.also { it.addLast(now); while (it.size > 5) it.removeFirst() }.toList()
}

object Replier {
    /** Fires the reply action of the original notification. This is the only send path: no SmsManager, no accessibility. */
    fun fire(a: Notification.Action, text: String, ctx: Context): Boolean {
        val ri = a.remoteInputs?.firstOrNull() ?: return false
        return try {
            val i = Intent(); val b = Bundle(); b.putCharSequence(ri.resultKey, text)
            RemoteInput.addResultsToIntent(a.remoteInputs, i, b)
            a.actionIntent.send(ctx, 0, i); true
        } catch (_: PendingIntent.CanceledException) { false }
    }
    fun copy(ctx: Context, text: String) {
        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("draft", text))
    }
}

object Drafter {
    /** One gateway call. Any failure is a not-ok verdict, which the gate turns into a plain ask. Text is hashed in debug logs only. */
    suspend fun ask(s: app.caboose.data.Settings, p: Pending): Verdict = try {
        val sb = StringBuilder()
        withTimeout(45_000) {
            Rh(s).chat(s.chatModel, Prompt.messages(p.contact.name, p.app, p.contact.auto.instruction.takeIf { p.contact.auto.on }.orEmpty(), p.incoming, p.contact.style), null, "messages", intent = "background", maxTokens = 400) { if (it is ChatEvent.Delta) sb.append(it.text) }
        }
        if (app.caboose.BuildConfig.DEBUG) android.util.Log.d("CabooseMsg", "draft in=${Redact.tag(p.incoming)} out=${Redact.tag(sb.toString())}")
        Prompt.parse(sb.toString()).let { if (Echo.of(p.incoming, it.draft)) it.copy(sensitive = true, draft = "") else it }
    } catch (e: CancellationException) { throw e } catch (e: Exception) {
        if (app.caboose.BuildConfig.DEBUG) android.util.Log.d("CabooseMsg", "draft failed ${Redact.throwable(e, listOf(p.incoming, p.contact.name))}")
        Verdict(false)
    }
}

object MsgNotif {
    const val CH_DRAFT = "msg_drafts"
    const val CH_NEEDS = "msg_needs"
    const val CH_SUMMARY = "msg_summaries"
    const val A_SEND = "app.caboose.msg.SEND"
    const val A_DISMISS = "app.caboose.msg.DISMISS"
    const val A_EDIT = "app.caboose.msg.EDIT"
    const val A_UNDO = "app.caboose.msg.UNDO"
    const val A_NOW = "app.caboose.msg.NOW"
    const val A_ANYWAY = "app.caboose.msg.ANYWAY"
    const val A_FIRE = "app.caboose.msg.FIRE"
    const val A_ALLOW = "app.caboose.msg.ALLOW"
    const val A_NOT_THEM = "app.caboose.msg.NOT_THEM"
    const val X_ID = "id"
    const val X_KEPT = "kept"
    const val X_CONTACT = "contact"
    const val X_KEY = "key"
    const val K_EDIT = "edit"
    const val EXPIRE_MS = 30 * 60_000L
    private val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_DRAFT, "Reply drafts", NotificationManager.IMPORTANCE_DEFAULT).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
        nm.createNotificationChannel(NotificationChannel(CH_NEEDS, "Needs you", NotificationManager.IMPORTANCE_HIGH).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
        nm.createNotificationChannel(NotificationChannel(CH_SUMMARY, "Summaries", NotificationManager.IMPORTANCE_LOW).apply { lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
    }

    private fun act(ctx: Context, action: String, p: Pending, mutable: Boolean = false): PendingIntent =
        PendingIntent.getBroadcast(ctx, p.id * 10 + action.hashCode().and(7), Intent(ctx, MessageActionReceiver::class.java).setAction(action).putExtra(X_ID, p.id).putExtra(X_KEPT, Kept.of(p).encode()),
            FLAGS or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)

    private fun openLog(ctx: Context, id: Int) = PendingIntent.getActivity(ctx, id, Intent(ctx, MessagesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS or PendingIntent.FLAG_IMMUTABLE)

    private fun base(ctx: Context, ch: String, title: String, text: String, publicText: String, p: Pending): NotificationCompat.Builder {
        val pub = NotificationCompat.Builder(ctx, ch).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Caboose").setContentText(publicText).build()
        return NotificationCompat.Builder(ctx, ch).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title).setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(pub)
            // The body opens the log, never sends.
            .setContentIntent(openLog(ctx, p.id)).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_MESSAGE)
    }

    private fun post(ctx: Context, p: Pending, b: NotificationCompat.Builder) {
        if (!app.caboose.work.Notif.canPost(ctx)) return
        try { NotificationManagerCompat.from(ctx).notify(p.id, b.build()) } catch (_: SecurityException) { }
    }

    fun draft(ctx: Context, p: Pending, note: String = "") {
        val name = p.contact.name
        val text = (if (note.isBlank()) "" else note + "\n") + (if (p.incoming.isBlank()) "" else "$name: ${p.incoming.take(300)}\n") + "Draft: ${p.draft}\n${Say.app(p.app)}. Not sent until you press Send."
        val edit = NotificationCompat.Action.Builder(0, "Edit", act(ctx, A_EDIT, p, mutable = true))
            .addRemoteInput(androidx.core.app.RemoteInput.Builder(K_EDIT).setLabel("Edit and send").build()).setAllowGeneratedReplies(false).build()
        val b = base(ctx, CH_DRAFT, "Reply to $name", text, "Draft ready", p)
            .addAction(0, "Send", act(ctx, A_SEND, p)).addAction(edit).addAction(0, "Dismiss", act(ctx, A_DISMISS, p))
            .setTimeoutAfter(EXPIRE_MS)
        post(ctx, p, b)
    }

    fun needsYou(ctx: Context, p: Pending, why: String, anyway: Boolean = true) {
        val b = base(ctx, CH_NEEDS, "Needs you: ${p.contact.name}", why, "Needs you", p)
            .addAction(0, "Open chat", OpenChatActivity.pending(ctx, p.id * 10 + 9, p.app, p.open)).apply { if (anyway) addAction(0, "Draft anyway", act(ctx, A_ANYWAY, p)) }.addAction(0, "Dismiss", act(ctx, A_DISMISS, p))
            .setTimeoutAfter(EXPIRE_MS)
        post(ctx, p, b)
    }

    fun tellMe(ctx: Context, p: Pending) {
        post(ctx, p, base(ctx, CH_SUMMARY, "${p.contact.name} wrote", "They wrote in ${Say.app(p.app)}.", "New message", p)
            .addAction(0, "Dismiss", act(ctx, A_DISMISS, p)).setTimeoutAfter(EXPIRE_MS))
    }

    fun undo(ctx: Context, p: Pending, secs: Long) {
        val b = base(ctx, CH_DRAFT, "Sending to ${p.contact.name} in $secs s", "Sending: ${p.draft}\nIn reply to: ${p.incoming.take(200)}", "About to send", p)
            .setProgress(p.undoSecs, (p.undoSecs - secs.toInt()).coerceIn(0, p.undoSecs), false)
            .addAction(0, "Undo", act(ctx, A_UNDO, p)).addAction(0, "Send now", act(ctx, A_NOW, p))
            .addAction(NotificationCompat.Action.Builder(0, "Edit", act(ctx, A_EDIT, p, mutable = true)).addRemoteInput(androidx.core.app.RemoteInput.Builder(K_EDIT).setLabel("Edit and send").build()).build())
        post(ctx, p, b)
    }

    fun receipt(ctx: Context, p: Pending, title: String, text: String) {
        post(ctx, p, base(ctx, CH_DRAFT, title, text, title, p).setTimeoutAfter(5_000))
    }

    /** A send that did not happen. It stays up as long as a draft does, and holds the words. */
    fun notSent(ctx: Context, p: Pending, why: String) = post(ctx, p, base(ctx, CH_DRAFT, "Not sent to ${p.contact.name}", why, "Not sent", p).setTimeoutAfter(EXPIRE_MS))

    /** The same as the button in the notification. [text] is what the user typed, for [A_EDIT]. */
    fun press(ctx: Context, p: Pending, action: String, text: String = "") {
        val i = Intent(ctx, MessageActionReceiver::class.java).setAction(action).putExtra(X_ID, p.id)
        if (action == A_EDIT) RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder(K_EDIT).build()), i, Bundle().apply { putCharSequence(K_EDIT, text) })
        ctx.sendBroadcast(i)
    }

    /** Asked for by the user on the Add page: the next person who writes can be added from here. The message itself is not shown or kept. */
    fun offer(ctx: Context, w: Writer, id: Int) {
        if (!app.caboose.work.Notif.canPost(ctx)) return
        val c = Json.encodeToString(w.contact())
        fun pi(action: String) = PendingIntent.getBroadcast(ctx, id * 10 + action.hashCode().and(7), Intent(ctx, MessageActionReceiver::class.java).setAction(action).putExtra(X_ID, id).putExtra(X_CONTACT, c).putExtra(X_KEY, w.key), FLAGS or PendingIntent.FLAG_IMMUTABLE)
        val pub = NotificationCompat.Builder(ctx, CH_NEEDS).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Caboose").setContentText("Someone new wrote").build()
        val b = NotificationCompat.Builder(ctx, CH_NEEDS).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Add ${w.name} to Reply help?").setContentText("${Say.app(w.app)}${if (w.group) " group. Groups get no drafts." else ". Caboose then drafts replies. You send them."}")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(pub).setContentIntent(openLog(ctx, id)).setTimeoutAfter(EXPIRE_MS)
            // Adding someone lets their messages be read, so a locked phone asks for the owner first.
            .addAction(NotificationCompat.Action.Builder(0, "Add", pi(A_ALLOW)).setAuthenticationRequired(true).build()).addAction(0, "Not now", pi(A_NOT_THEM))
        try { NotificationManagerCompat.from(ctx).notify(id, b.build()) } catch (_: SecurityException) { }
    }

    fun added(ctx: Context, id: Int, c: Contact) {
        val b = NotificationCompat.Builder(ctx, CH_NEEDS).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("${c.name} is added").setContentText("Caboose reads their messages from now on.").setContentIntent(openLog(ctx, id)).setOnlyAlertOnce(true).setTimeoutAfter(5_000)
        if (app.caboose.work.Notif.canPost(ctx)) try { NotificationManagerCompat.from(ctx).notify(id, b.build()) } catch (_: SecurityException) { }
    }

    fun cancel(ctx: Context, id: Int) = NotificationManagerCompat.from(ctx).cancel(id)

    fun alarm(ctx: Context, p: Pending, at: Long): Boolean {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) return false
        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, act(ctx, A_FIRE, p))
        return true
    }
    fun unalarm(ctx: Context, p: Pending) = ctx.getSystemService(AlarmManager::class.java).cancel(act(ctx, A_FIRE, p))
}

private fun hourNow(now: Long) = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).hour

/** Reads allowed notifications. Everything else is dropped in memory. Message text is never logged or stored. */
class MessageListener : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val limiter = RateLimit()
    private val checks = RateLimit(Limits.CHECKS_PER_MINUTE)
    private val store by lazy { MsgStore.get(this) }

    override fun onListenerConnected() { connected.value = this; store.prune(System.currentTimeMillis()) }
    override fun onListenerDisconnected() { connected.value = null }
    override fun onDestroy() { connected.value = null; scope.cancel(); super.onDestroy() }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // A mail app posted: wake one mail sync. Only the package name is read here.
        app.caboose.mail.MailWatch.wake(this, sbn.packageName)
        app.caboose.calls.CallLane.posted(this, sbn)
        take(sbn)
    }

    private fun take(sbn: StatusBarNotification) {
        val st = store.state()
        if (!st.on || !st.consented || sbn.packageName == packageName) return
        val now = System.currentTimeMillis()
        val app = Apps.of(sbn.packageName) ?: return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (Hidden.of(this, sbn)) { hidden(sbn, app, st, now); return }
        val parsed = parse(n) ?: return
        if (parsed.own) { if (!Drafts.wasOurs(sbn.key, parsed.text)) answered(sbn.key); return }
        val c = Matcher.find(st.contacts, app, parsed.name, parsed.conv)
        if (c == null) {
            store.countIgnored(now)
            if (st.askUntil > now && asked.add(Redact.hash(Names.plain(parsed.name) + app))) { MsgNotif.channels(this); MsgNotif.offer(this, writer(sbn, app, parsed), Drafts.nextId()) }
            return
        }
        if (!Drafts.firstSight(sbn.key + Redact.hash(parsed.text), now)) return
        if (st.pausedUntil > now) return
        if (c.conv(app).isBlank() && parsed.conv.isNotBlank()) store.update { s -> s.copy(contacts = s.contacts.map { if (it.id == c.id) it.bind(app, parsed.conv) else it }) }
        MsgNotif.channels(this)
        store.add(LogEntry(now, c.name, app, Event.Read))
        val reply = replyOf(n)
        val p = Pending(Drafts.nextId(), c, app, sbn.key, reply, n.contentIntent, parsed.text, "", null, now)
        Drafts.put(p)
        val action = if (parsed.group) null else Rules.action(c, st.rules, parsed.text)
        scope.launch { arrived(p, action) }
    }

    /** Android kept the name and the text back. The conversation id says who it was, if that person wrote before. */
    private fun hidden(sbn: StatusBarNotification, app: MsgApp, st: MsgState, now: Long) {
        val n = sbn.notification
        if (BuildConfig.DEBUG) android.util.Log.d("CabooseMsg", "hidden by the system, app=$app id=${n.shortcutId != null} open=${n.contentIntent != null}")
        if (!Hidden.fresh(n.`when`, now) || !Drafts.firstSight(sbn.key + "hidden" + n.`when`, now)) return
        val c = Matcher.byConversation(st.contacts, app, n.shortcutId.orEmpty()) ?: run { store.countHidden(now); return }
        if (st.pausedUntil > now) return
        MsgNotif.channels(this)
        val p = Pending(Drafts.nextId(), c, app, sbn.key, null, n.contentIntent, "", "", null, now)
        Drafts.put(p)
        MsgNotif.needsYou(this, p, "They wrote in ${Say.app(app)}. Android hides this message from other apps, as it does with codes. Open the chat to read it.", anyway = false)
        store.add(LogEntry(now, c.name, app, Event.NeedsYou, note = "hidden by Android"))
    }

    /** The model is asked before anything is drafted. Where nothing would be drafted, only a clear yes is worth telling the user. */
    private suspend fun arrived(p: Pending, action: RuleAction?) {
        val now = System.currentTimeMillis(); val s = Prefs.get(this).value
        Catalog.load(s)
        val j = if (checks.allow(now)) PrivacyCheck.judge(s, p.incoming) else PrivacyCheck.words(p.incoming)
        val by = if (j.by == By.Words) "code" else "gateway"
        when {
            j.private == Private.Yes -> needs(p, if (j.by == By.Words && Sniff.injection(p.incoming)) "Tries to give orders. Caboose will not draft this." else "Looks sensitive. Caboose will not draft this.", by)
            action == null -> Drafts.drop(p.id)
            action == RuleAction.TellMe -> { MsgNotif.tellMe(this, p); store.add(LogEntry(now, p.contact.name, p.app, Event.NeedsYou, note = "your rule")) }
            j.private == Private.Unsure -> needs(p, "May be sensitive. Caboose will not draft this.", by)
            else -> work(p, j.mayAutoSend)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rank: RankingMap?, reason: Int) {
        app.caboose.calls.CallLane.removed(this, sbn)
        if (sbn.packageName == packageName) {
            val p = Drafts.get(sbn.id) ?: return
            if (reason == REASON_TIMEOUT) { store.add(LogEntry(System.currentTimeMillis(), p.contact.name, p.app, Event.Expired)); Drafts.drop(p.id) }
            return
        }
        // The original is gone: the reply path is gone with it, and a waiting auto-send is cancelled because the user answered there.
        Drafts.byKey(sbn.key).forEach { p ->
            p.reply = null
            if (p.window != null) {
                p.window?.cancel(); MsgNotif.unalarm(this, p); MsgNotif.cancel(this, p.id)
                store.add(LogEntry(System.currentTimeMillis(), p.contact.name, p.app, Event.Cancelled, note = "answered in the app"))
            }
        }
    }

    /** The user replied in the app, so a draft for that conversation has nothing left to answer. */
    private fun answered(key: String) = Drafts.byKey(key).forEach { p ->
        p.window?.cancel(); MsgNotif.unalarm(this, p); MsgNotif.cancel(this, p.id); Drafts.drop(p.id)
        store.add(LogEntry(System.currentTimeMillis(), p.contact.name, p.app, Event.Cancelled, note = "answered in the app"))
    }

    private fun writer(sbn: StatusBarNotification, app: MsgApp, p: Parsed) = Writer(p.name, app, p.group, p.conv, sbn.key, sbn.notification.`when`.takeIf { it > 0 } ?: sbn.postTime)

    private fun inShade(): List<Writer> = activeNotifications.orEmpty().mapNotNull { sbn ->
        val app = Apps.of(sbn.packageName) ?: return@mapNotNull null
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 || Hidden.of(this, sbn)) null else parse(sbn.notification)?.let { writer(sbn, app, it) }
    }

    private class Parsed(val name: String, val conv: String, val text: String, val group: Boolean, val own: Boolean)

    private fun parse(n: Notification): Parsed? {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val last = style?.messages?.lastOrNull()
        val text = (last?.text ?: n.extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (text.isBlank()) return null
        val group = style?.isGroupConversation == true
        // After a reply the app posts the notification again with the user's own line at its end.
        val own = last != null && Names.own(last.person?.name?.toString(), last.person?.key, style.user.name?.toString(), style.user.key)
        val name = (if (group) style?.conversationTitle?.toString() else last?.person?.name?.toString()?.takeIf { !own })
            ?: n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return null
        return Parsed(name, n.shortcutId.orEmpty(), text, group, own)
    }

    private fun needs(p: Pending, why: String, layer: String) {
        MsgNotif.needsYou(this, p, why)
        store.add(LogEntry(System.currentTimeMillis(), p.contact.name, p.app, Event.NeedsYou, layer = layer))
    }

    private suspend fun work(p: Pending, judged: Boolean) {
        val now = System.currentTimeMillis()
        val s = Prefs.get(this).value
        val models = Catalog.models
        if (models.isNotEmpty() && !Caps.of(models, s).drafting) return
        val verdict = if (!limiter.allow(now) || s.url.isBlank()) null else Drafter.ask(s, p)
        val c = store.state().contacts.firstOrNull { it.id == p.contact.id } ?: p.contact
        val recent = Drafts.arrived(c.id, now)
        val ctr = store.counters(c.id, now, recent, replied = false)
        val d = Gate.decide(c, p.app, verdict, ctr, now, hourNow(now), store.today(now), judged = judged, replyAvailable = p.reply != null)
        val shown = Pending(p.id, c, p.app, p.key, p.reply, p.open, p.incoming, verdict?.draft.orEmpty(), verdict, p.createdAt, judged)
        Drafts.put(shown)
        when {
            d == Decision.SendAfterUndo && Cover.judge(s, c.auto.instruction, p.incoming) && startUndo(shown, now) -> {}
            verdict?.ok != true -> { store.add(LogEntry(now, c.name, p.app, Event.Fault, note = "no draft")); MsgNotif.needsYou(this, shown, "Could not draft this one. Open the chat.") }
            verdict.sensitive -> needs(shown, "Looks sensitive. Caboose will not draft this.", "gateway")
            d == Decision.Notify || shown.draft.isBlank() -> { MsgNotif.tellMe(this, shown); store.add(LogEntry(now, c.name, p.app, Event.Read, note = "no reply needed", layer = "gateway")) }
            else -> { MsgNotif.draft(this, shown); store.add(LogEntry(now, c.name, p.app, Event.Drafted, layer = "gateway", note = s.chatModel)) }
        }
    }

    private fun startUndo(p: Pending, now: Long): Boolean {
        val secs = p.contact.auto.undoSecs.coerceIn(10, 600)
        p.undoSecs = secs; p.window = UndoWindow(now, secs * 1000L)
        if (!MsgNotif.alarm(this, p, now + secs * 1000L)) { p.window = null; return false }
        store.add(LogEntry(now, p.contact.name, p.app, Event.Drafted, layer = "gateway", note = "auto-send, undo ${secs}s", undoSecs = secs))
        scope.launch {
            while (true) {
                val w = p.window ?: break
                if (w.tick(System.currentTimeMillis()) != UndoWindow.Tick.Wait) break
                MsgNotif.undo(this@MessageListener, p, w.remainingSecs(System.currentTimeMillis())); delay(1000)
            }
        }
        return true
    }

    companion object {
        private val connected = MutableStateFlow<MessageListener?>(null)
        /** Who was offered already, as hashes and only while the process lives. */
        private val asked = java.util.Collections.synchronizedSet(HashSet<String>())

        /** Who has a message in the shade now. Null when the system has not connected Caboose. */
        suspend fun writers(): List<Writer>? = try { withTimeoutOrNull(5_000) { connected.filterNotNull().first() }?.inShade() } catch (_: SecurityException) { null }

        /** Takes a message that is still in the shade as if it had just come, for a person added a moment ago. */
        suspend fun again(key: String): Boolean = try {
            withTimeoutOrNull(5_000) { connected.filterNotNull().first() }?.let { l -> l.getActiveNotifications(arrayOf(key))?.firstOrNull()?.let { l.take(it); true } } ?: false
        } catch (_: SecurityException) { false }

        /** The notification a draft answers. In a new process the system takes a moment to connect the listener again. */
        suspend fun look(key: String): Look = try {
            val l = withTimeoutOrNull(5_000) { connected.filterNotNull().first() }
            val n = l?.getActiveNotifications(arrayOf(key))
            if (n == null) Look.Unsure else n.firstOrNull()?.notification?.let { Look.Found(Original(replyOf(it), l.parse(it)?.text.orEmpty())) } ?: Look.Gone
        } catch (_: SecurityException) { Look.Unsure }

        private fun replyOf(n: Notification) = n.actions?.firstOrNull { a -> a.remoteInputs?.isNotEmpty() == true }
    }
}

/** Handles the buttons on Caboose's own notifications. Each send here is backed by a [Consent]. */
class MessageActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.getIntExtra(MsgNotif.X_ID, -1)
        if (i.action == MsgNotif.A_NOT_THEM) { MsgNotif.cancel(ctx, id); return }
        if (i.action == MsgNotif.A_ALLOW) { allow(ctx, i, id); return }
        val live = Drafts.get(id)
        if (live != null && i.action != MsgNotif.A_ANYWAY) { act(ctx, i, live); return }
        // No draft in memory: the process ended since it was made. A tap still counts, so the button brings what it needs.
        val kept = if (live == null) Kept.decode(i.getStringExtra(MsgNotif.X_KEPT)) ?: run { MsgNotif.cancel(ctx, id); return } else null
        val pr = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val look = if (kept == null || i.action == MsgNotif.A_DISMISS || i.action == MsgNotif.A_UNDO) Look.Unsure else MessageListener.look(kept.key)
                val p = live ?: kept!!.pending(id, MsgStore.get(ctx).state().contacts.firstOrNull { it.id == kept.contactId }, (look as? Look.Found)?.original, System.currentTimeMillis())
                when {
                    i.action == MsgNotif.A_ANYWAY -> redraft(ctx, p)
                    i.action == MsgNotif.A_FIRE -> hold(ctx, p, look)
                    else -> act(ctx, i, p)
                }
            } finally { pr.finish() }
        }
    }

    private fun allow(ctx: Context, i: Intent, id: Int) {
        val c = i.getStringExtra(MsgNotif.X_CONTACT)?.let { runCatching { Json.decodeFromString<Contact>(it) }.getOrNull() } ?: run { MsgNotif.cancel(ctx, id); return }
        MsgStore.get(ctx).update { it.copy(contacts = Writers.add(it.contacts, c), askUntil = 0) }
        MsgNotif.added(ctx, id, c)
        val pr = goAsync()
        CoroutineScope(Dispatchers.Default).launch { try { MessageListener.again(i.getStringExtra(MsgNotif.X_KEY).orEmpty()) } finally { pr.finish() } }
    }

    /** "Draft anyway". Drafts only. It never sends. */
    private suspend fun redraft(ctx: Context, p: Pending) {
        val v = if (p.incoming.isBlank()) null else Drafter.ask(Prefs.get(ctx).value, p)
        if (v?.ok == true && v.draft.isNotBlank()) {
            p.draft = v.draft; Drafts.put(p); MsgNotif.draft(ctx, p)
            MsgStore.get(ctx).add(LogEntry(System.currentTimeMillis(), p.contact.name, p.app, Event.Drafted, note = "asked by you", layer = "gateway"))
        } else MsgNotif.receipt(ctx, p, "No draft", "Could not draft this one. Open the chat.")
    }

    /** The undo window ran out, but the checks that allowed the send ended with the old process. The draft goes back to the user. */
    private fun hold(ctx: Context, p: Pending, look: Look) {
        MsgStore.get(ctx).add(LogEntry(System.currentTimeMillis(), p.contact.name, p.app, Event.Cancelled, note = "Caboose restarted, not sent"))
        if (Restart.offersAgain(look)) { Drafts.put(p); MsgNotif.draft(ctx, p, Restart.HELD) } else MsgNotif.cancel(ctx, p.id)
    }

    private fun act(ctx: Context, i: Intent, p: Pending) {
        val store = MsgStore.get(ctx)
        val now = System.currentTimeMillis()
        val out = Outbox { text -> Drafts.sending(p.key, text); p.reply?.let { Replier.fire(it, text, ctx) } ?: false }
        fun sent(text: String, by: Event) {
            if (out.send(text, Consent.UserTap, now)) { store.add(LogEntry(now, p.contact.name, p.app, by)); MsgNotif.receipt(ctx, p, "Sent to ${p.contact.name}", "Sent."); Drafts.drop(p.id) }
            else { Replier.copy(ctx, text); store.add(LogEntry(now, p.contact.name, p.app, Event.Expired, note = "reply gone, draft copied")); MsgNotif.notSent(ctx, p, Restart.notSent(p.contact.name, if (p.app == MsgApp.Sms) "your messages app" else Say.app(p.app), text)) }
        }
        when (i.action) {
            MsgNotif.A_SEND -> sent(p.draft, Event.SentByYou)
            MsgNotif.A_EDIT -> {
                val typed = RemoteInput.getResultsFromIntent(i)?.getCharSequence(MsgNotif.K_EDIT)?.toString().orEmpty()
                p.window?.cancel(); MsgNotif.unalarm(ctx, p)
                if (typed.isNotBlank()) sent(typed, Event.SentByYou)
            }
            MsgNotif.A_DISMISS -> { store.add(LogEntry(now, p.contact.name, p.app, Event.Dismissed)); MsgNotif.cancel(ctx, p.id); Drafts.drop(p.id) }
            MsgNotif.A_UNDO -> {
                p.window?.cancel(); MsgNotif.unalarm(ctx, p)
                val (streak, pause) = Gate.afterUndo(store.state().undoStreak[p.contact.id] ?: 0)
                store.update { s ->
                    s.copy(undoStreak = s.undoStreak + (p.contact.id to streak), contacts = if (pause) s.contacts.map { if (it.id == p.contact.id) it.copy(auto = it.auto.copy(pausedDay = store.today(now))) else it } else s.contacts)
                }
                store.add(LogEntry(now, p.contact.name, p.app, Event.Cancelled, note = if (pause) "Auto-send paused for ${p.contact.name} until tomorrow." else "Cancelled by you"))
                MsgNotif.cancel(ctx, p.id); Drafts.drop(p.id)
            }
            MsgNotif.A_NOW -> { p.window?.cancel(); MsgNotif.unalarm(ctx, p); sent(p.draft, Event.SentByYou) }
            MsgNotif.A_FIRE -> {
                val w = p.window ?: return
                val st = store.state()
                val c = st.contacts.firstOrNull { it.id == p.contact.id } ?: return
                // Re-run the gate at fire time: a switch turned off or a cap hit since the countdown began stops the send.
                val d = Gate.decide(c, p.app, p.verdict, store.counters(c.id, now, emptyList(), false), now, hourNow(now), store.today(now), judged = p.judged, replyAvailable = p.reply != null, paused = st.pausedUntil > now)
                if (out.send(p.draft, Consent.UndoElapsed(w, d), now)) {
                    store.countAuto(c.id, now); store.update { it.copy(undoStreak = it.undoStreak - c.id) }
                    store.add(LogEntry(now, c.name, p.app, Event.SentByCaboose, note = c.auto.instruction.take(80), layer = "gateway", undoSecs = p.undoSecs))
                    MsgNotif.receipt(ctx, p, "Sent to ${c.name}", "Sent. Caboose cannot take it back."); Drafts.drop(p.id)
                } else {
                    store.add(LogEntry(now, c.name, p.app, Event.Cancelled, note = "not sent"))
                    MsgNotif.notSent(ctx, p, "Something changed since the countdown began, so Caboose did not send this. It is copied.\n\n${p.draft}"); Replier.copy(ctx, p.draft); Drafts.drop(p.id)
                }
            }
        }
    }

    private fun hourNow(now: Long) = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).hour
}
