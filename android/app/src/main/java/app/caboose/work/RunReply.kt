package app.caboose.work

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.room.withTransaction
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.QueuedMessage
import app.caboose.data.RunHistory
import app.caboose.surfaces.Links
import app.caboose.surfaces.Pile
import app.caboose.surfaces.Place
import app.caboose.surfaces.Shade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * **Reply** on the notice of a scheduled run. What is typed goes on in the chat of the run, as a message that waits to be sent, and the app
 * opens at that chat. There it is sent like any other, so a tool asks first as it always does. A run that got no chat, or whose chat was
 * deleted, gets one that holds its result.
 */
object RunReply {
    const val ACTION = "app.caboose.RUN_REPLY"
    const val LABEL = "Reply"
    internal const val KEY = "reply"
    internal const val EXTRA_AT = "at"
    internal const val EXTRA_TITLE = "title"
    internal const val EXTRA_TEXT = "text"

    /** The run a notice is about: when it began, its name and what it said. */
    data class About(val automation: Long, val at: Long, val title: String, val result: String)

    /**
     * It leads to the app rather than to a receiver, because the answer may need an approval, which is given in the chat. On the way is a
     * screen of our own that no other app can start, since what it is given is sent.
     */
    fun action(ctx: Context, notif: Int, a: About): NotificationCompat.Action {
        val i = Intent(ctx, RunReplyActivity::class.java).setAction(ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(Scheduler.EXTRA_AUTO, a.automation).putExtra(Scheduler.EXTRA_NOTIF, notif).putExtra(EXTRA_AT, a.at)
            .putExtra(EXTRA_TITLE, a.title).putExtra(EXTRA_TEXT, a.result.take(RunHistory.MAX_TEXT))
        // Mutable, because Android writes what was typed into it.
        val p = PendingIntent.getActivity(ctx, notif + 3, i, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Action.Builder(0, LABEL, p).addRemoteInput(RemoteInput.Builder(KEY).setLabel(LABEL).build())
            .setAllowGeneratedReplies(false).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).build()
    }

    /** The chat of the run, made when there is none, with [typed] waiting in it. */
    internal suspend fun chat(db: AppDb, a: About, typed: String, now: Long): String {
        val id = RunHistory.chatId(a.automation, a.at)
        val dao = db.dao()
        db.withTransaction {
            val was = dao.conversation(id)
            val prompt = dao.automation(a.automation)?.prompt
            val title = a.title.ifBlank { "Timetable" }
            dao.upsert(was?.copy(updatedAt = now) ?: Conversation(id, title, a.at, now))
            for (m in holding(id, was == null, dao.messagesOnce(id), prompt ?: title, a.result, a.at)) dao.insert(m)
            if (typed.isNotEmpty()) db.queue().insert(QueuedMessage(conversationId = id, content = typed, typedAt = now))
        }
        return id
    }

    /**
     * What a chat needs to hold the result of its run before a reply goes in: the question and the answer when it has none. A chat starts with a
     * question, because some models take nothing else.
     */
    internal fun holding(chat: String, new: Boolean, has: List<Message>, prompt: String, result: String, at: Long): List<Message> {
        if (has.any { it.role == "assistant" } || result.isBlank()) return emptyList()
        val ask = if (new || has.none { it.role == "user" }) listOf(Message(conversationId = chat, role = "user", content = prompt, createdAt = at)) else emptyList()
        return ask + Message(conversationId = chat, role = "assistant", content = result, createdAt = at + 1)
    }
}

/** Writes the reply, then opens its chat. Seen for no longer than the write takes. */
class RunReplyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = intent
        val auto = i.getLongExtra(Scheduler.EXTRA_AUTO, -1); val at = i.getLongExtra(RunReply.EXTRA_AT, -1)
        if (savedInstanceState != null || i.action != RunReply.ACTION || auto < 0 || at < 0) return finish()
        val typed = RemoteInput.getResultsFromIntent(i)?.getCharSequence(RunReply.KEY)?.toString()?.trim().orEmpty()
        // Android shows the notice as busy until it is taken back.
        Shade.cancel(this, Pile.Timetable, i.getIntExtra(Scheduler.EXTRA_NOTIF, 0))
        val about = RunReply.About(auto, at, i.getStringExtra(RunReply.EXTRA_TITLE).orEmpty(), i.getStringExtra(RunReply.EXTRA_TEXT).orEmpty())
        lifecycleScope.launch {
            // What was typed is kept also when this screen goes first.
            val chat = withContext(NonCancellable + Dispatchers.IO) { RunReply.chat(AppDb.get(applicationContext), about, typed, System.currentTimeMillis()) }
            startActivity(Links.open(this@RunReplyActivity, Links.of(Place.Chat(chat))))
            finish()
        }
    }
}
