package app.caboose.messages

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
import app.caboose.BuildConfig
import app.caboose.R
import app.caboose.net.Json
import app.caboose.net.Rh
import app.caboose.net.collect
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Shade
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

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

/** A draft that the user asked for and has not sent yet. */
class Pending(
    val id: Int, val contact: Contact, val app: MsgApp, val key: String,
    var reply: Notification.Action?, val open: PendingIntent?, val incoming: String,
    var draft: String, val verdict: Verdict?, val createdAt: Long,
)

object Drafts {
    private val map = java.util.concurrent.ConcurrentHashMap<Int, Pending>()
    private val seen = object : LinkedHashMap<String, Long>() { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Long>?) = size > 64 }
    // A notice from before a restart keeps its id, so a new process must not hand the same one to another person.
    private var next = 1_000_000 + ((System.currentTimeMillis() / 1000) % 10_000_000).toInt()
    @Synchronized fun nextId() = ++next
    fun put(p: Pending) { map[p.id] = p }
    fun get(id: Int): Pending? = map[id]
    fun drop(id: Int) { map.remove(id) }
    fun all(): Collection<Pending> = map.values
    /** Drafts that can still be sent from here, newest first. */
    fun waiting(): List<Pending> = map.values.filter { it.draft.isNotBlank() && it.reply != null && it.verdict?.sensitive != true }.sortedByDescending { it.createdAt }
    fun byKey(key: String) = map.values.filter { it.key == key }
    /** What Caboose sent, as hashes, so that its line in the chat is not taken for an answer the user typed there. */
    private val ours = HashSet<String>()
    @Synchronized fun sending(key: String, text: String) { ours.add(key + Redact.hash(text)) }
    @Synchronized fun wasOurs(key: String, text: String) = key + Redact.hash(text) in ours
    /** True the first time a notification text is seen, so an updated re-post is not counted twice. */
    @Synchronized fun firstSight(tag: String, now: Long): Boolean = if (seen.containsKey(tag)) false else { seen[tag] = now; true }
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
    /** One gateway call for an on-demand draft from saved context and the person's words. Any failure returns an un-ok verdict. Text is hashed in debug logs only. */
    suspend fun askChat(s: app.caboose.data.Settings, contact: Contact, app: MsgApp, group: Boolean, lines: List<String>, instruction: String = ""): Verdict = try {
        val sb = StringBuilder()
        withTimeout(45_000) {
            Rh(s).let { rh -> rh.chat(s.chatModel, Prompt.chatMessages(contact.name, app, group, lines, instruction, contact.style), null, "messages", intent = "background", maxTokens = rh.roomy(s.chatModel, 400)) { sb.collect(it) } }
        }
        if (BuildConfig.DEBUG) android.util.Log.d("CabooseMsg", "draft lines=${lines.size} out=${Redact.tag(sb.toString())}")
        val incoming = lines.joinToString("\n")
        Prompt.parse(sb.toString()).let { if (Echo.of(incoming, it.draft)) it.copy(sensitive = true, draft = "") else it }
    } catch (e: CancellationException) { throw e } catch (e: Exception) {
        if (BuildConfig.DEBUG) android.util.Log.d("CabooseMsg", "draft failed " + Redact.throwable(e, lines + contact.name))
        Verdict(false)
    }

    /** One gateway call for an on-demand draft. Any failure returns an un-ok verdict. Text is hashed in debug logs only. */
    suspend fun ask(s: app.caboose.data.Settings, p: Pending): Verdict = try {
        val sb = StringBuilder()
        withTimeout(45_000) {
            Rh(s).let { rh -> rh.chat(s.chatModel, Prompt.messages(p.contact.name, p.app, p.incoming, p.contact.style), null, "messages", intent = "background", maxTokens = rh.roomy(s.chatModel, 400)) { sb.collect(it) } }
        }
        if (BuildConfig.DEBUG) android.util.Log.d("CabooseMsg", "draft in=${Redact.tag(p.incoming)} out=${Redact.tag(sb.toString())}")
        Prompt.parse(sb.toString()).let { if (Echo.of(p.incoming, it.draft)) it.copy(sensitive = true, draft = "") else it }
    } catch (e: CancellationException) { throw e } catch (e: Exception) {
        if (BuildConfig.DEBUG) android.util.Log.d("CabooseMsg", "draft failed ${Redact.throwable(e, listOf(p.incoming, p.contact.name))}")
        Verdict(false)
    }
}

object MsgNotif {
    const val CH_DRAFT = "msg_drafts"
    const val CH_NEEDS = "msg_needs"
    const val A_SEND = "app.caboose.msg.SEND"
    const val A_DISMISS = "app.caboose.msg.DISMISS"
    const val A_EDIT = "app.caboose.msg.EDIT"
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
    }

    private fun act(ctx: Context, action: String, p: Pending, mutable: Boolean = false): PendingIntent =
        PendingIntent.getBroadcast(ctx, p.id * 10 + action.hashCode().and(7), Intent(ctx, MessageActionReceiver::class.java).setAction(action).putExtra(X_ID, p.id).putExtra(X_KEPT, Kept.of(p).encode()),
            FLAGS or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)

    /** The log, where everything that happened is listed. */
    fun log(ctx: Context, id: Int): PendingIntent = PendingIntent.getActivity(ctx, id, Intent(ctx, MessagesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), FLAGS or PendingIntent.FLAG_IMMUTABLE)

    private fun base(ctx: Context, ch: String, title: String, text: String, publicText: String, p: Pending): NotificationCompat.Builder {
        val pub = NotificationCompat.Builder(ctx, ch).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Caboose").setContentText(publicText).build()
        return NotificationCompat.Builder(ctx, ch).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title).setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(pub)
            // The body opens the log, never sends.
            .setContentIntent(log(ctx, p.id)).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_MESSAGE)
    }

    private fun post(ctx: Context, p: Pending, b: NotificationCompat.Builder) = Shade.post(ctx, Pile.Replies, p.id, b, Shade.Spot(p.key))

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
        val b = NotificationCompat.Builder(ctx, CH_NEEDS).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Add ${w.name} to Reply help?").setContentText("${Say.app(w.app)}${if (w.group) " group" else ""}. Caboose stays quiet when they write.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(pub).setContentIntent(log(ctx, id)).setTimeoutAfter(EXPIRE_MS)
            // Adding someone lets their messages be read, so a locked phone asks for the owner first.
            .addAction(NotificationCompat.Action.Builder(0, "Add", pi(A_ALLOW)).setAuthenticationRequired(true).build()).addAction(0, "Not now", pi(A_NOT_THEM))
        Shade.post(ctx, Pile.Replies, id, b, Shade.Spot(w.key))
    }

    fun added(ctx: Context, id: Int, c: Contact) {
        val b = NotificationCompat.Builder(ctx, CH_NEEDS).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("${c.name} is added").setContentText("Caboose stays quiet when they write.").setContentIntent(log(ctx, id)).setOnlyAlertOnce(true).setTimeoutAfter(5_000)
        Shade.post(ctx, Pile.Replies, id, b, Shade.Spot(c.id))
    }

    fun cancel(ctx: Context, id: Int) = Shade.cancel(ctx, Pile.Replies, id)
}

data class Incoming(
    val app: MsgApp, val name: String, val convId: String, val text: String, val group: Boolean, val key: String, val at: Long,
    val notes: List<NoteLine> = emptyList(), val said: Int = 0,
)

interface ArrivalHooks {
    fun log(entry: LogEntry)
    fun bind(contactId: String, app: MsgApp, convId: String)
    fun countIgnored(now: Long)
    fun countHidden(now: Long)
    fun offer(w: Writer)
    fun postNotification(contact: Contact, app: MsgApp, text: String) {}
    suspend fun callServer(contact: Contact, app: MsgApp, text: String) {}
    fun keep(contact: Contact, app: MsgApp, convId: String, group: Boolean, notes: List<NoteLine>, said: Int, now: Long) {}
    fun hidden(contact: Contact, app: MsgApp, convId: String, at: Long, now: Long) {}
}

/** Handles incoming messages quietly: records allowed chats, posts no notification and makes no server call. */
object Arrival {
    fun onMessage(
        st: MsgState, msg: Incoming, now: Long,
        firstSight: (String) -> Boolean, offerOnce: (String) -> Boolean, hooks: ArrivalHooks,
    ) {
        if (!st.on || !st.consented) return
        val c = Matcher.find(st.contacts, msg.app, msg.name, msg.convId)
        if (c == null) {
            hooks.countIgnored(now)
            if (st.askUntil > now && offerOnce(Redact.hash(Names.plain(msg.name) + msg.app))) {
                hooks.offer(Writer(msg.name, msg.app, msg.group, msg.convId, msg.key, msg.at))
            }
            return
        }
        if (!firstSight(msg.key + Redact.hash(msg.text)) || st.pausedUntil > now) return
        if (c.conv(msg.app).isBlank() && msg.convId.isNotBlank()) hooks.bind(c.id, msg.app, msg.convId)
        val notes = msg.notes.ifEmpty { listOf(NoteLine(msg.name, false, msg.at, msg.text)) }
        hooks.keep(c, msg.app, msg.convId, msg.group, notes, msg.said, now)
        hooks.log(LogEntry(now, c.name, msg.app, Event.Read))
    }

    fun onHidden(
        st: MsgState, app: MsgApp, convId: String, whenMs: Long, key: String, now: Long,
        firstSight: (String) -> Boolean, hooks: ArrivalHooks,
    ) {
        if (!st.on || !st.consented) return
        if (!Hidden.fresh(whenMs, now) || !firstSight(key + "hidden" + whenMs)) return
        val c = Matcher.byConversation(st.contacts, app, convId) ?: run { hooks.countHidden(now); return }
        if (st.pausedUntil > now) return
        hooks.hidden(c, app, convId, whenMs, now)
        hooks.log(LogEntry(now, c.name, app, Event.Read, note = "hidden by Android"))
    }
}

/** Reads allowed notifications quietly. Everything else is dropped in memory. Message text is never logged or stored. */
class MessageListener : NotificationListenerService() {
    private val store by lazy { MsgStore.get(this) }

    override fun onListenerConnected() {
        connected.value = this
        val now = System.currentTimeMillis()
        store.prune(now)
        ChatStore.get(this).update { d, at -> ChatKeep.stopListening(d, at) }
    }
    override fun onListenerDisconnected() {
        connected.value = null
        ChatStore.get(this).update { d, at -> ChatKeep.startListening(d, at) }
    }
    override fun onDestroy() { connected.value = null; super.onDestroy() }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // A mail app posted: wake one mail sync. Only the package name is read here.
        app.caboose.mail.MailWatch.wake(this, sbn.packageName)
        app.caboose.calls.CallLane.posted(this, sbn)
        take(sbn)
    }

    private fun hooks() = object : ArrivalHooks {
        override fun log(entry: LogEntry) = store.add(entry)
        override fun bind(contactId: String, app: MsgApp, convId: String) =
            store.update { s -> s.copy(contacts = s.contacts.map { if (it.id == contactId) it.bind(app, convId) else it }) }
        override fun countIgnored(now: Long) = store.countIgnored(now)
        override fun countHidden(now: Long) = store.countHidden(now)
        override fun offer(w: Writer) { MsgNotif.channels(this@MessageListener); MsgNotif.offer(this@MessageListener, w, Drafts.nextId()) }
        override fun keep(contact: Contact, app: MsgApp, convId: String, group: Boolean, notes: List<NoteLine>, said: Int, now: Long) {
            ChatStore.get(this@MessageListener).update { d, t -> ChatKeep.record(d, contact, app, convId, group, notes, said, t) }
        }
        override fun hidden(contact: Contact, app: MsgApp, convId: String, at: Long, now: Long) {
            ChatStore.get(this@MessageListener).update { d, t -> ChatKeep.addGap(d, contact.id, app, convId, Gap(app, convId, GapKind.Hidden, at = at), t) }
        }
    }

    private fun take(sbn: StatusBarNotification) {
        val st = store.state()
        if (!st.on || !st.consented || sbn.packageName == packageName) return
        val now = System.currentTimeMillis()
        val app = Apps.of(sbn.packageName) ?: return
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (Hidden.of(this, sbn)) {
            if (BuildConfig.DEBUG) android.util.Log.d("CabooseMsg", "hidden by the system, app=$app id=${n.shortcutId != null} open=${n.contentIntent != null}")
            Arrival.onHidden(st, app, n.shortcutId.orEmpty(), n.`when`, sbn.key, now, { Drafts.firstSight(it, now) }, hooks())
            return
        }
        val parsed = parse(n, now) ?: return
        val at = n.`when`.takeIf { it > 0 } ?: sbn.postTime
        val msg = Incoming(app, parsed.name, parsed.conv, parsed.text, parsed.group, sbn.key, at, parsed.notes, parsed.said)
        Arrival.onMessage(st, msg, now, { Drafts.firstSight(it, now) }, { asked.add(it) }, hooks())
        if (parsed.own) {
            if (!Drafts.wasOurs(sbn.key, parsed.text)) answered(sbn.key)
            // The owner answered in the app: requested drafts for that chat leave Your turn.
            ChatStore.get(this).update { d, _ -> d.copy(drafts = d.drafts.filterNot { it.app == app && it.convId == parsed.conv }) }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rank: RankingMap?, reason: Int) {
        app.caboose.calls.CallLane.removed(this, sbn)
        if (sbn.packageName == packageName) {
            val p = Drafts.get(sbn.id) ?: return
            if (reason == REASON_TIMEOUT) { store.add(LogEntry(System.currentTimeMillis(), p.contact.name, p.app, Event.Expired)); Drafts.drop(p.id) }
            return
        }
        Drafts.byKey(sbn.key).forEach { p -> p.reply = null }
        // Only the app taking its own notification away, as when the chat is opened, is a read. A swipe is not.
        if (reason == REASON_APP_CANCEL) {
            val app = Apps.of(sbn.packageName)
            val conv = sbn.notification.shortcutId.orEmpty()
            if (app != null && conv.isNotBlank()) ChatStore.get(this).update { d, at -> ChatKeep.markRead(d, app, conv, at) }
        }
    }

    /** The user replied in the app, so any waiting draft for that conversation has nothing left to answer. */
    private fun answered(key: String) = Drafts.byKey(key).forEach { p ->
        MsgNotif.cancel(this, p.id); Drafts.drop(p.id)
        store.add(LogEntry(System.currentTimeMillis(), p.contact.name, p.app, Event.Cancelled, note = "answered in the app"))
    }

    private fun writer(sbn: StatusBarNotification, app: MsgApp, p: Parsed) = Writer(p.name, app, p.group, p.conv, sbn.key, sbn.notification.`when`.takeIf { it > 0 } ?: sbn.postTime)

    private fun inShade(): List<Writer> = activeNotifications.orEmpty().mapNotNull { sbn ->
        val app = Apps.of(sbn.packageName) ?: return@mapNotNull null
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 || Hidden.of(this, sbn)) null else parse(sbn.notification, System.currentTimeMillis())?.let { writer(sbn, app, it) }
    }

    private class Parsed(
        val name: String, val conv: String, val text: String, val group: Boolean, val own: Boolean,
        val notes: List<NoteLine> = emptyList(), val said: Int = 0,
    )

    /** Reads the MessagingStyle list Android documents, with the newest line as fallback. What is missing becomes a gap on the chat. */
    private fun parse(n: Notification, now: Long): Parsed? {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val last = style?.messages?.lastOrNull()
        val fallback = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val whenAt = n.`when`.takeIf { it > 0 } ?: now
        val group = style?.isGroupConversation == true
        val user = style?.user
        val raw = style?.messages.orEmpty().mapNotNull { m ->
            val t = m.text?.toString().orEmpty()
            val mime = m.dataMimeType.orEmpty()
            val photo = mime.startsWith("image/")
            val voice = mime.startsWith("audio/")
            val text = if (t.isNotBlank()) t else if (photo) "Photo" else if (voice) "Voice note" else ""
            if (text.isBlank()) return@mapNotNull null
            val own = Names.own(m.person?.name?.toString(), m.person?.key, user?.name?.toString(), user?.key)
            val sender = if (own) "" else m.person?.name?.toString()?.trim().orEmpty()
            NoteLine(sender, own, m.timestamp.takeIf { it > 0 } ?: whenAt, text, photo, voice)
        }
        val notes = if (raw.isNotEmpty()) raw else {
            if (fallback.isBlank()) return null
            val sender = if (group) "" else title
            listOf(NoteLine(sender, false, whenAt, fallback))
        }
        val own = last != null && Names.own(last.person?.name?.toString(), last.person?.key, user?.name?.toString(), user?.key)
        val name = (if (group) style.conversationTitle?.toString() else last?.person?.name?.toString()?.takeIf { !own })
            ?: title.ifBlank { if (group) "Group" else "Chat" }
        val text = notes.lastOrNull()?.let { it.text.ifBlank { if (it.photo) "Photo" else if (it.voice) "Voice note" else "" } } ?: fallback
        return Parsed(name, n.shortcutId.orEmpty(), text, group, own, notes, n.number.takeIf { it > 0 } ?: 0)
    }

    companion object {
        private val connected = MutableStateFlow<MessageListener?>(null)
        /** Who was offered already, as hashes and only while the process lives. */
        private val asked = java.util.Collections.synchronizedSet(HashSet<String>())

        /** Who has a message in the shade now. Null when the system has not connected Caboose. */
        suspend fun writers(): List<Writer>? = try { withTimeoutOrNull(5_000) { connected.filterNotNull().first() }?.inShade() } catch (_: SecurityException) { null }

        /** The reply action of the chat's notification while it is still posted, else null. */
        suspend fun replyFor(app: MsgApp, convId: String): Notification.Action? = try {
            val l = withTimeoutOrNull(3_000) { connected.filterNotNull().first() } ?: return null
            val pkgs = if (app == MsgApp.Sms) SmsApps.packages else setOf("com.whatsapp", "com.whatsapp.w4b")
            if (convId.isBlank()) null else l.activeNotifications.orEmpty()
                .firstOrNull { it.packageName in pkgs && it.notification.shortcutId == convId }?.notification?.let(::replyOf)
        } catch (_: SecurityException) { null }

        /** The notification a draft answers. In a new process the system takes a moment to connect the listener again. */
        suspend fun look(key: String): Look = try {
            val l = withTimeoutOrNull(5_000) { connected.filterNotNull().first() }
            val n = l?.getActiveNotifications(arrayOf(key))
            if (n == null) Look.Unsure else n.firstOrNull()?.notification?.let { Look.Found(Original(replyOf(it), l.parse(it, System.currentTimeMillis())?.text.orEmpty())) } ?: Look.Gone
        } catch (_: SecurityException) { Look.Unsure }

        private fun replyOf(n: Notification) = n.actions?.firstOrNull { a -> a.remoteInputs?.isNotEmpty() == true }
    }
}

/** Handles the buttons on Caboose's own notifications. Each send here is backed by [Consent.UserTap]. */
class MessageActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.getIntExtra(MsgNotif.X_ID, -1)
        if (i.action == MsgNotif.A_NOT_THEM) { MsgNotif.cancel(ctx, id); return }
        if (i.action == MsgNotif.A_ALLOW) { allow(ctx, i, id); return }
        val live = Drafts.get(id)
        if (live != null) { act(ctx, i, live); return }
        // No draft in memory: the process ended since it was made. A tap still counts, so the button brings what it needs.
        val kept = Kept.decode(i.getStringExtra(MsgNotif.X_KEPT)) ?: run { MsgNotif.cancel(ctx, id); return }
        val pr = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val look = if (i.action == MsgNotif.A_DISMISS) Look.Unsure else MessageListener.look(kept.key)
                val p = kept.pending(id, MsgStore.get(ctx).state().contacts.firstOrNull { it.id == kept.contactId }, (look as? Look.Found)?.original, System.currentTimeMillis())
                act(ctx, i, p)
            } finally { pr.finish() }
        }
    }

    private fun allow(ctx: Context, i: Intent, id: Int) {
        val c = i.getStringExtra(MsgNotif.X_CONTACT)?.let { runCatching { Json.decodeFromString<Contact>(it) }.getOrNull() } ?: run { MsgNotif.cancel(ctx, id); return }
        MsgStore.get(ctx).update { it.copy(contacts = Writers.add(it.contacts, c), askUntil = 0) }
        MsgNotif.added(ctx, id, c)
    }

    private fun act(ctx: Context, i: Intent, p: Pending) {
        val store = MsgStore.get(ctx)
        val now = System.currentTimeMillis()
        val out = Outbox { text -> Drafts.sending(p.key, text); p.reply?.let { Replier.fire(it, text, ctx) } ?: false }
        fun sent(text: String) {
            if (out.send(text, Consent.UserTap)) { store.add(LogEntry(now, p.contact.name, p.app, Event.SentByYou)); MsgNotif.receipt(ctx, p, "Sent to ${p.contact.name}", "Sent."); Drafts.drop(p.id) }
            else { Replier.copy(ctx, text); store.add(LogEntry(now, p.contact.name, p.app, Event.Expired, note = "reply gone, draft copied")); MsgNotif.notSent(ctx, p, Restart.notSent(p.contact.name, if (p.app == MsgApp.Sms) "your messages app" else Say.app(p.app), text)) }
        }
        when (i.action) {
            MsgNotif.A_SEND -> sent(p.draft)
            MsgNotif.A_EDIT -> {
                val typed = RemoteInput.getResultsFromIntent(i)?.getCharSequence(MsgNotif.K_EDIT)?.toString().orEmpty()
                if (typed.isNotBlank()) sent(typed)
            }
            MsgNotif.A_DISMISS -> { store.add(LogEntry(now, p.contact.name, p.app, Event.Dismissed)); MsgNotif.cancel(ctx, p.id); Drafts.drop(p.id) }
        }
    }
}
