package app.caboose.agent

import android.content.Context
import androidx.work.*
import app.caboose.data.AppDb
import app.caboose.data.MeaningDao
import app.caboose.data.MeaningIn
import app.caboose.data.ModelJob
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.data.Subject
import app.caboose.data.mediaItems
import app.caboose.docs.DocText
import app.caboose.net.Embed
import app.caboose.net.Embedded
import app.caboose.work.Reach
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/**
 * Finds past chats, documents, files and memories by what they are about, where the server of the chats lists an embedding model. Each question
 * with its answer, and the start of each other text, becomes a row of numbers in the database, and a search compares them in memory. Without
 * such a model there are no rows, and words alone decide.
 */
object Meaning {
    /** Characters of one text. Many home servers take no more than 512 tokens of it at once. */
    const val TEXT = 1_200
    private const val KIND = "embedding"
    private const val BATCH = 16
    /** Requests of one run. The rest waits for the next one. */
    private const val REQUESTS = 10
    private const val BATCH_MS = 60_000L
    /** Somebody waits for the answer, and the words work without it. A server may have to load the model first. */
    private const val ASK_MS = 10_000L

    /** The models listed for it that can read a whole text. A list of names alone does not say what they do. */
    internal fun models(list: SavedList?): List<String> = list?.takeIf { it.state == ListState.Full }?.models.orEmpty()
        .filter { it.modality == KIND && (it.ctx == 0 || it.ctx >= TEXT) }.sortedWith(compareBy({ !it.alias }, { it.id })).map { it.id }

    /** Null at a paid service: it bills each request, and nobody chose one of its models for this. */
    private fun client(s: Settings): Embed? {
        val server = s.of(ModelJob.Chat).takeIf { it.ready && it.service == null && it.computer == null } ?: return null
        val chat = server.path(ModelJob.Chat)
        return if (chat.endsWith(CHAT)) Embed(server, chat.removeSuffix(CHAT) + "/embeddings") else null
    }
    private const val CHAT = "/chat/completions"
    /** Nobody can search, so nothing is sent for it. */
    private fun off(s: Settings) = ToolLevels.level(s, PastChats.NAME) == "off"
    private fun listed(s: Settings) = models(Catalog.lists.value[s.pick(ModelJob.Chat).server])

    internal fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    internal fun bytes(v: FloatArray): ByteArray = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(v) }.array()
    /** How alike two texts are, 1 at most. Null when the numbers are not of one kind. */
    internal fun alike(a: FloatArray, b: ByteArray): Double? {
        if (b.size != a.size * 4) return null
        val f = floats(b); var sum = 0.0
        for (i in a.indices) sum += a[i] * f[i]
        return sum
    }
    private fun floats(b: ByteArray) = FloatArray(b.size / 4).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

    /** The numbers of [question] and the model that made them and the rows. */
    private suspend fun asked(dao: MeaningDao, s: Settings, question: String): Pair<String, FloatArray>? {
        val model = dao.model()?.takeIf { it in listed(s) } ?: return null
        return (client(s)?.of(model, listOf(question.take(TEXT)), ASK_MS, "interactive") as? Embedded.Of)?.let { model to it.vectors.single() }
    }

    /** What is in Library, the nearest first: chats by their id, the rest by [app.caboose.data.Subject.key]. */
    class Near(val chats: List<String>, val entries: List<String>, val memories: List<String>)

    /** Null when only words can be compared. */
    suspend fun near(dao: MeaningDao, s: Settings, words: String): Near? {
        if (off(s)) return null
        val (model, q) = asked(dao, s, words) ?: return null
        return withContext(Dispatchers.Default) { rank(q, dao.all(model)) }
    }
    /** A few words say little, and then a short text is near to all of them. So what all rows have in common is taken out first, and each kind has an order of its own. */
    internal fun rank(q: FloatArray, rows: List<MeaningIn>): Near {
        val l = rows.mapNotNull { r -> floats(r.row.vector).takeIf { it.size == q.size }?.let { r to it } }
        val mean = FloatArray(q.size).also { m -> for ((_, v) in l) for (i in m.indices) m[i] += v[i] / l.size }
        fun near(v: FloatArray): Double {
            var sum = 0.0; var a = 0.0; var b = 0.0
            for (i in v.indices) { val x = q[i] - mean[i]; val y = v[i] - mean[i]; sum += x * y; a += x * x; b += y * y }
            return if (a == 0.0 || b == 0.0) 0.0 else sum / sqrt(a * b)
        }
        val order = l.map { (r, v) -> r to near(v) }.sortedByDescending { it.second }.map { it.first }
        val (memories, rest) = order.partition { it.row.subject.memoryId != null }
        val (talks, entries) = rest.partition { it.row.subject.run { messageId != null && this == Subject.talk(messageId) } }
        return Near(talks.mapNotNull { it.chat }.distinct(), entries.map { it.row.subject.key }, memories.map { it.row.subject.key })
    }

    /** Rates the texts of one chat, given by the id of their first message, against [question]. Null when only words can be compared. */
    suspend fun of(dao: MeaningDao, s: Settings, question: String): (suspend (String, Map<Long, String>) -> Map<Long, Double>)? {
        val (model, q) = asked(dao, s, question) ?: return null
        return { chat, texts -> val rows = dao.of(chat).filter { it.model == model }.associateBy { it.subject }
            texts.mapNotNull { (id, t) -> rows[Subject.talk(id)]?.takeIf { hash(t) == it.hash }?.let { alike(q, it.vector) }?.let { id to it } }.toMap() }
    }

    /** What a run leaves to do. */
    internal enum class Left { Nothing, More, Later }

    /** Brings the rows in line with [texts], the first ones first. What is gone or has changed goes, and some of what is missing is made. */
    internal suspend fun pass(dao: MeaningDao, texts: Map<Subject, String>, models: List<String>, reach: suspend () -> Boolean, ask: suspend (String, List<String>) -> Embedded): Left {
        val want = texts.entries.associate { it.key.key to hash(it.value) }; val marks = dao.marks()
        // A model that is still listed keeps the work, because numbers of two models cannot be compared.
        val kept = marks.firstOrNull { it.model in models }?.model
        val good = marks.filter { (it.model == kept || models.isEmpty()) && want[it.key] == it.hash }.map { it.key }.toSet()
        marks.forEach { if (it.key !in good) dao.drop(it.key) }
        val due = texts.keys.filter { it.key !in good }
        if (due.isEmpty() || models.isEmpty()) return Left.Nothing
        if (!reach()) return Left.Later
        val untried = (if (kept != null) listOf(kept) else models).toMutableList(); var works = kept != null
        for (some in due.chunked(BATCH).take(REQUESTS)) while (true) {
            when (val r = ask(untried[0], some.map(texts::getValue))) {
                is Embedded.Of -> { works = true; some.zip(r.vectors) { x, v -> dao.put(x.key, x.messageId, x.documentId, x.memoryId, untried[0], want.getValue(x.key), bytes(v)) } }
                Embedded.Busy -> return Left.Later
                Embedded.Refused -> if (!works) { untried.removeAt(0); if (untried.isEmpty()) return Left.Nothing; continue }
            }
            break
        }
        return if (due.size > BATCH * REQUESTS) Left.More else Left.Nothing
    }

    internal suspend fun run(ctx: Context): Left {
        val s = Prefs.get(ctx).value; val client = client(s)?.takeUnless { off(s) } ?: return Left.Nothing
        Catalog.load(s)
        val db = AppDb.get(ctx); val dao = db.dao()
        val texts = LinkedHashMap<Subject, String>()
        if (!s.aboutOff) for (m in dao.memoriesOnce()) if (!m.never && m.source != Insights.FOUND) texts[Subject.memory(m.id)] = m.text.take(TEXT)
        for (d in db.documents().past(0, Long.MAX_VALUE)) texts[Subject.document(d.id)] = "${d.name}\n${d.words.trim()}".take(TEXT)
        for (f in mediaItems(dao.mediaMessages(), emptyList(), File(ctx.filesDir, "media").path)) if (f.isText) texts[Subject.file(f)] = "${f.name}\n${start(File(f.path))}".take(TEXT)
        for (c in dao.pastChats()) PastChats.texts(c, dao.pastLines(c.id, 0, Long.MAX_VALUE)).forEach { (id, t) -> texts[Subject.talk(id)] = t }
        return pass(db.meanings(), texts, listed(s), { Reach.gateway(s) }) { model, t -> client.of(model, t, BATCH_MS, "background") }
    }

    /** The first words of an attached file. A scan that nobody has read has none. */
    private fun start(f: File) = runCatching { f.bufferedReader().use { r -> CharArray(TEXT * 4).let { String(it, 0, maxOf(0, r.read(it))) } } }.getOrNull()
        ?.let(DocText::decode)?.pages.orEmpty().filter { it.isNotBlank() }.joinToString("\n") { it.trim() }

    /** Looks for something to do once nothing has changed for a while. Each new message, document or memory starts the wait again. */
    fun watch(ctx: Context) {
        val app = ctx.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { val db = AppDb.get(app); merge(db.dao().lastMessageId(), db.documents().items(), db.dao().memories()).collect { later(app, QUIET_MIN, ExistingWorkPolicy.REPLACE) } }
    }
    internal fun later(ctx: Context, minutes: Long, policy: ExistingWorkPolicy) {
        val s = Prefs.get(ctx).value
        if (off(s) || client(s) == null || s.pick(ModelJob.Chat).server in Catalog.lists.value && listed(s).isEmpty()) return
        WorkManager.getInstance(ctx).enqueueUniqueWork("meaning", policy, OneTimeWorkRequestBuilder<MeaningWorker>().setInitialDelay(minutes, TimeUnit.MINUTES)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED, requiresBatteryNotLow = true)).build())
    }
    private const val QUIET_MIN = 2L
    internal const val NEXT_MIN = 15L
}

class MeaningWorker(private val ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result = when (Meaning.run(ctx)) {
        Meaning.Left.Nothing -> Result.success()
        Meaning.Left.More -> { Meaning.later(ctx, Meaning.NEXT_MIN, ExistingWorkPolicy.APPEND_OR_REPLACE); Result.success() }
        // After the last try the next message starts again.
        Meaning.Left.Later -> if (runAttemptCount < Reach.TRIES) Result.retry() else Result.success()
    }
}
