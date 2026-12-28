package app.caboose.turns

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.caboose.R
import app.caboose.surfaces.Shade
import app.caboose.surfaces.Pile
import app.caboose.agent.AgentEvent
import app.caboose.agent.Answer
import app.caboose.agent.ContextEngine
import app.caboose.agent.Part
import app.caboose.agent.PartWords
import app.caboose.browser.BrowserNotice
import app.caboose.browser.Mode
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.folders.HealthChats
import app.caboose.folders.HealthWords
import app.caboose.surfaces.Approvals
import app.caboose.surfaces.Links
import app.caboose.ui.LiveTurn
import app.caboose.work.Notif
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/** The words of the notices. The name of a chat is the start of its first message, so a locked screen does not get it. */
internal data class Note(val title: String, val text: String, val locked: String)

internal object Notes {
    fun ended(end: End, chat: String?, locked: Boolean = false): Note {
        if (locked) {
            val title = if (end == End.Ready) HealthWords.ANSWER_READY else "Answer cut off"
            return Note(title, "", title)
        }
        val title = if (end == End.Ready) "Answer ready" else "Answer cut off"
        return Note(title, chat.orEmpty(), title)
    }
    fun working(chats: Int, waits: Boolean) = when {
        waits -> "Waiting for your OK"
        chats > 1 -> "Writing $chats answers"
        else -> "Writing your answer"
    }
    /** How many parts of a job are at work for an answer. */
    fun working(t: LiveTurn?): Int = t?.steps?.lastOrNull { it.status == "running" }?.parts?.count { it.state == Part.WORKING } ?: 0
    /** Nothing goes on in the browser of an answer until a person or another task does something. A part without a page still thinks or reads. */
    fun still(browser: List<Mode>, working: Int): Boolean = browser.isNotEmpty() && browser.all { it.needsYou || it == Mode.Queued } && working <= browser.size
    /** How far the one answer is. With several there is no line, because it would not say which. */
    fun parts(turns: List<LiveTurn?>): String? = turns.singleOrNull()?.takeIf { it.gate == null }?.let { PartWords.quiet(it.steps) }
}

/**
 * What the app does for answers nobody is looking at: it keeps the process alive until the last one has ended, passes on questions,
 * and says when an answer is there. With the app in front and the chat on screen it does nothing.
 */
object Away {
    private const val CH_READY = "answers"
    private const val CH_WORK = "answers_work"
    // A scheduled run posts under 7n+1, so these are outside its series.
    const val ID_WORK = 7821
    private const val ID_READY = 7823
    private const val ID_ASK = 7824
    private const val TEMP = "temporary"
    /** How long a question waits for somebody who is away. The card in the chat waits with it. */
    const val ASK_MS = 60L * 60 * 1000

    private lateinit var ctx: Context
    lateinit var journal: Journal; private set
    /** True while Caboose itself is on the screen. */
    val front = MutableStateFlow(false)
    /** The notice about answers on the way is up, with its Stop. */
    val held = MutableStateFlow(false)
    /** The user left during an answer and Caboose may not tell them how it ends. Offered in the chat, once ever. */
    val offer = MutableStateFlow(false)

    /** The chats whose answer was cut off because the last process was killed. */
    val lost = CompletableDeferred<List<String>>()

    fun attach(app: Context) {
        ctx = app; journal = Journal(File(app.noBackupFilesDir, "answers"))
        ContextEngine.scope.launch { lost.complete(runCatching { Journal.recover(journal, AppDb.get(app)).map { it.chat } }.getOrDefault(emptyList())) }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { front.value = true }
            override fun onStop(owner: LifecycleOwner) { front.value = false; left() }
        })
        ContextEngine.scope.launch { Turns.seen.collect { t -> t?.let { tag(it).let { tag -> Shade.cancel(app, answer(tag), ID_READY, tag) } } } }
    }

    /** Only now is the service needed. Android lets an app that was on the screen a moment ago start one. */
    private fun left() {
        if (Turns.running.value.isEmpty()) return
        if (mayOffer()) offer.value = true
        try { ContextCompat.startForegroundService(ctx, Intent(ctx, AnswerService::class.java)) } catch (_: IllegalStateException) { /* refused: the answer goes on for as long as Android lets it */ }
    }

    private fun tag(t: Turn) = if (t.temporary) TEMP else t.chat.orEmpty()

    private fun channels() = ctx.getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
        NotificationChannel(CH_READY, "Answers", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Says that an answer is ready after you left the chat" },
        NotificationChannel(CH_WORK, "Answers on the way", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while Caboose finishes an answer after you left" }))

    private suspend fun title(chat: String?): String? = chat?.let { AppDb.get(ctx).dao().conversation(it)?.title }

    /** Folded together, two answers would lead to neither chat. */
    private fun answer(tag: String) = Pile.alone("answer:$tag")

    suspend fun ended(t: Turn) {
        val end = t.end ?: return
        if (!t.onScreen && Turns.away(t).first()) say(end, t.chat.takeIf { !t.temporary }, tag(t))
    }

    /** Null as [chat] for a temporary one: its name stays in it, and a tap opens the app as it was left. */
    suspend fun say(end: End, chat: String?, tag: String = chat.orEmpty()) {
        if (!Notif.canPost(ctx)) return
        channels()
        val locked = underLock(ctx, chat)
        val w = Notes.ended(end, if (locked) null else title(chat), locked)
        val b = { title: String -> NotificationCompat.Builder(ctx, CH_READY).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(title) }
        Shade.post(ctx, answer(tag), ID_READY, tag = tag, b = b(w.title).setContentText(w.text.ifBlank { null }).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(b(w.locked).build())
            .setContentIntent(if (chat != null) Links.chat(ctx, ID_READY, chat) else Links.app(ctx, ID_READY)).setAutoCancel(true))
    }

    /** Says which answers ended with the last process. With the app on the screen their chats say it. */
    suspend fun sayLost() { if (!front.value) lost.await().forEach { say(End.Cut, it) } }

    /** [browser]: what the browser does for these answers. */
    fun working(turns: List<Turn>, browser: List<Mode> = emptyList()): Notification {
        channels()
        val stop = PendingIntent.getService(ctx, ID_WORK, Intent(ctx, AnswerService::class.java).setAction(AnswerService.ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val waits = browser.any { it.needsYou } || turns.any { it.live.value?.gate != null }
        val only = turns.singleOrNull()?.takeIf { !it.temporary }?.chat
        val parts = Notes.parts(turns.map { it.live.value })
        // Android gives the place of the text to the bar while the notice is folded, so it is one or the other.
        return NotificationCompat.Builder(ctx, CH_WORK).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle(Notes.working(turns.size, waits)).setContentText(parts ?: browser.filter { !it.needsYou }.takeIf { it.isNotEmpty() && turns.size > 1 }?.let(BrowserNotice::line))
            .setContentIntent(if (only != null) Links.chat(ctx, ID_WORK, only) else Links.app(ctx, ID_WORK)).setOngoing(true).setOnlyAlertOnce(true).setGroup(CH_WORK)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS).setProgress(0, 0, !waits && parts == null).addAction(0, "Stop", stop).build()
    }

    // ----- a tool that needs an OK -----

    /** Puts the question of [g] in a notification for as long as [away] says that its card is out of sight. Call it in the turn's own scope: it ends with the turn. [live]: the question is on the screen of a talk, and its chat does not have it. */
    suspend fun ask(g: AgentEvent.Gate, away: Flow<Boolean>, chat: String?, temporary: Boolean, live: Boolean = false) {
        val w = CoroutineScope(currentCoroutineContext()).launch {
            // A card that was changed is asked anew, so nobody says yes to the words from before.
            combine(away, g.call?.state?.map { it.summary } ?: g.card?.let { c -> c.state.map { c.summary() } } ?: flowOf(g.summary), ::Pair).distinctUntilChanged().collectLatest { (gone, summary) ->
                if (!gone) return@collectLatest
                val open = g.takeIf { it.onCard }?.let { chat?.let { c -> Links.chat(ctx, ID_ASK, c) } ?: Links.app(ctx, ID_ASK) }
                val a = if (temporary) quiet() else if (underLock(ctx, chat)) quiet(chat, live) else Approvals.ask(ctx, title(chat) ?: "Caboose", summary, ASK_MS, g.yes, open)
                // Nobody could be told, so nobody has answered: the card waits in the chat.
                val end = if (a == Answer.Unseen) { delay(ASK_MS); Answer.Late } else a
                if (!g.decide.isCompleted) { g.answer = end; g.decide.complete(end == Answer.Yes) }
            }
        }
        g.decide.invokeOnCompletion { w.cancel() }
    }

    /** The chat is on a health folder, and those are under the lock: a notice gives neither its name nor what it is about. */
    internal suspend fun underLock(ctx: Context, chat: String?): Boolean = chat != null && AppLock.applies(ctx) && HealthChats.healthFolder(ctx, chat) != null

    /** For a temporary chat, and for [chat] under the lock: that there is a question, not what it is. It is answered in the chat. */
    private suspend fun quiet(chat: String? = null, live: Boolean = false): Answer {
        if (!Notif.canPost(ctx)) return Answer.Unseen
        val tag = chat ?: TEMP
        Shade.post(ctx, Pile.alone(Notif.CH_APPROVAL), ID_ASK, tag = tag, b = NotificationCompat.Builder(ctx, Notif.CH_APPROVAL).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Caboose needs your OK")
            .setContentText("Open the chat to answer.").setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER).setContentIntent(if (chat != null && !live) Links.chat(ctx, ID_ASK, chat) else Links.app(ctx, ID_ASK)))
        try { delay(ASK_MS); return Answer.Late } finally { Shade.cancel(ctx, Pile.alone(Notif.CH_APPROVAL), ID_ASK, tag) }
    }

    // ----- may Caboose tell -----

    /** Only where Android has a question to ask. Somebody who switched notifications off in its settings has answered. The ledger decides whether it is offered. */
    private fun mayOffer() = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
}
