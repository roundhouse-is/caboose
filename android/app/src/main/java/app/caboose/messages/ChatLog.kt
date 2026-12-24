package app.caboose.messages

import android.content.Context
import android.content.SharedPreferences
import app.caboose.data.Opened
import app.caboose.data.SecretBox
import app.caboose.data.VaultBox
import app.caboose.data.words
import app.caboose.net.Json
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class GapKind { Listening, Hidden, Count, Names }

enum class RangeKind(val key: String, val label: String) {
    SinceRead("since", "Since I last opened it"),
    Today("today", "Today"),
    TwoDays("2d", "Last 2 days"),
    SevenDays("7d", "Last 7 days");

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

/** One line as the messaging app's notification showed it. Text that looks like a code is stored masked, never in clear. */
@Serializable
data class KeptLine(
    val app: MsgApp,
    val convId: String,
    val sender: String = "",
    val own: Boolean = false,
    val at: Long,
    val text: String,
    val photo: Boolean = false,
    val voice: Boolean = false,
) {
    val shown: String get() = when { photo -> "Photo"; voice -> "Voice note"; else -> text }
}

@Serializable
data class Gap(
    val app: MsgApp,
    val convId: String,
    val kind: GapKind,
    val from: Long = 0,
    val to: Long = 0,
    val at: Long = 0,
    val said: Int = 0,
)

@Serializable
data class ChatRecord(
    val app: MsgApp,
    val convId: String,
    val contactId: String,
    val lastReadAt: Long = 0,
    val lines: List<KeptLine> = emptyList(),
    val gaps: List<Gap> = emptyList(),
)

@Serializable
data class RequestedDraft(
    val id: String,
    val contactId: String,
    val name: String,
    val app: MsgApp,
    val convId: String,
    val group: Boolean,
    val draft: String,
    val at: Long,
    val chatId: String = "",
)

@Serializable
data class ChatData(
    val chats: List<ChatRecord> = emptyList(),
    val drafts: List<RequestedDraft> = emptyList(),
    /** When the listener went away, if it is not connected now. */
    val listeningFrom: Long = 0,
    /** Why the kept messages are not in here, null when they are. What came meanwhile is. */
    @Transient val shut: Opened? = null,
) {
    val shutWords: String? get() = shut.words("messages", "New ones are kept from now on.")
    /** The same over messages that came meanwhile. */
    val olderWords: String? get() = shutWords?.let { "$it Older messages are missing here." }
}

/** One new message parsed from a notification, before it is stored. */
data class NoteLine(
    val sender: String = "",
    val own: Boolean = false,
    val at: Long,
    val text: String = "",
    val photo: Boolean = false,
    val voice: Boolean = false,
)

data class Span(val from: Long, val to: Long)

data class ChatSummary(
    val contact: Contact,
    val app: MsgApp,
    val convId: String,
    val newCount: Int,
    val keptCount: Int,
    val firstAt: Long,
    val lastAt: Long,
    val text: String,
)

data class RangeView(
    val kind: RangeKind,
    val span: Span,
    val lines: List<KeptLine>,
    val gaps: List<Gap>,
    val title: String,
    val gapLine: String,
    val emptyTitle: String,
    val emptyBody: String,
)

/** Text that looks like a code is stored as a placeholder, never its words. */
object Mask {
    private val codeWords = Regex("""(?i)\b(code|otp|pin|passcode|verification|one[- ]time|2fa|password|passwort)\b""")
    private val number = Regex("""\b\d{4,10}\b""")
    fun line(t: String): String {
        val s = t.trim()
        if (s.isEmpty()) return ""
        return if (Sniff.looksLikeCode(s) || codeWords.containsMatchIn(s) && number.containsMatchIn(s) || number.matches(s)) "a code came" else s
    }
}

/**
 * Pure rules for what is kept from WhatsApp and SMS notifications: 7 days fixed, deduplicated, sealed on the phone,
 * cleared per chat or all. Shared cases are in messages.json and both apps run them.
 */
object ChatKeep {
    const val TTL_MS = 7 * 86_400_000L
    const val DRAFT_TTL_MS = 86_400_000L

    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)
    private val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
    private val dayTime = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH)

    fun prune(data: ChatData, now: Long): ChatData {
        val old = now - TTL_MS
        val chats = data.chats.mapNotNull { c ->
            val lines = c.lines.filter { it.at in (old + 1)..now }
            val gaps = c.gaps.filter { maxOf(it.at, it.from, it.to) in (old + 1)..now }
            val read = c.lastReadAt.takeIf { it in (old + 1)..now } ?: 0
            if (lines.isEmpty() && gaps.isEmpty() && read == 0L) null else c.copy(lines = lines, gaps = gaps, lastReadAt = read)
        }
        return ChatData(chats, data.drafts.filter { it.draft.isNotBlank() && it.at in (now - DRAFT_TTL_MS + 1)..now }, data.listeningFrom.takeIf { it in (old + 1)..now } ?: 0, data.shut)
    }

    fun chat(data: ChatData, app: MsgApp, convId: String): ChatRecord? =
        data.chats.firstOrNull { it.app == app && it.convId == convId }

    fun record(
        data: ChatData, contact: Contact, app: MsgApp, convId: String, group: Boolean,
        notes: List<NoteLine>, said: Int, now: Long,
    ): ChatData {
        var d = prune(data, now)
        val was = chat(d, app, convId)
        val kept = was?.lines.orEmpty().toMutableList()
        val gaps = was?.gaps.orEmpty().toMutableList()
        val lines = notes.mapNotNull { n ->
            val text = Mask.line(n.text)
            val placeholder = n.photo || n.voice
            if (text.isEmpty() && !placeholder) return@mapNotNull null
            KeptLine(app, convId, Names.plain(n.sender).let { if (it.isBlank()) "" else n.sender.trim() }, n.own, n.at, text, n.photo, n.voice)
        }.sortedBy { it.at }
        for (l in lines) {
            if (kept.none { it.app == l.app && it.convId == l.convId && it.sender == l.sender && it.own == l.own && it.at == l.at && it.text == l.text && it.photo == l.photo && it.voice == l.voice }) kept += l
        }
        kept.sortBy { it.at }
        val added = lines.filter { l -> kept.count { x -> x.sender == l.sender && x.own == l.own && x.at == l.at && x.text == l.text } >= 1 }
        if (group && added.any { !it.own && it.sender.isBlank() }) {
            val at = added.first { !it.own && it.sender.isBlank() }.at
            if (gaps.none { it.kind == GapKind.Names && it.at == at }) gaps += Gap(app, convId, GapKind.Names, at = at)
        }
        if (said > 0) {
            val saw = lines.count { !it.own }
            if (said > saw) {
                val at = lines.maxOfOrNull { it.at } ?: now
                val old = gaps.indexOfFirst { it.kind == GapKind.Count && it.at == at }
                if (old < 0) gaps += Gap(app, convId, GapKind.Count, at = at, said = said)
                else if (gaps[old].said < said) gaps[old] = gaps[old].copy(said = said)
            }
        }
        val next = ChatRecord(app, convId, contact.id, was?.lastReadAt ?: 0, kept, gaps.sortedBy { maxOf(it.at, it.from, it.to) })
        d = d.copy(chats = d.chats.filterNot { it.app == app && it.convId == convId } + next)
        return prune(d, now)
    }

    fun addGap(data: ChatData, contactId: String, app: MsgApp, convId: String, gap: Gap, now: Long): ChatData {
        val d = prune(data, now)
        val was = chat(d, app, convId)
        val next = was?.copy(gaps = (was.gaps + gap).sortedBy { maxOf(it.at, it.from, it.to) })
            ?: ChatRecord(app, convId, contactId, gaps = listOf(gap))
        return prune(d.copy(chats = d.chats.filterNot { it.app == app && it.convId == convId } + next), now)
    }

    fun startListening(data: ChatData, now: Long): ChatData = prune(data, now).copy(listeningFrom = now)

    fun stopListening(data: ChatData, now: Long): ChatData {
        val d = prune(data, now)
        val from = d.listeningFrom
        if (from <= 0 || now <= from) return d.copy(listeningFrom = 0)
        val started = d.chats.filter { it.lines.isNotEmpty() || it.gaps.isNotEmpty() || it.lastReadAt > 0 }
        return d.copy(
            chats = started.map { c -> c.copy(gaps = (c.gaps + Gap(c.app, c.convId, GapKind.Listening, from = from, to = now, at = now)).sortedBy { maxOf(it.at, it.from, it.to) }) },
            listeningFrom = 0,
        )
    }

    fun markRead(data: ChatData, app: MsgApp, convId: String, now: Long): ChatData {
        val d = prune(data, now)
        val was = chat(d, app, convId) ?: return d
        return d.copy(chats = d.chats.map { if (it.app == app && it.convId == convId) was.copy(lastReadAt = maxOf(was.lastReadAt, now)) else it })
    }

    fun clearChat(data: ChatData, app: MsgApp, convId: String, now: Long): ChatData =
        prune(data, now).copy(chats = chat(data, app, convId)?.let { c -> data.chats.filterNot { it.app == app && it.convId == convId } } ?: data.chats, drafts = data.drafts.filterNot { it.app == app && it.convId == convId })

    fun clearAll(data: ChatData): ChatData = ChatData()

    fun addDraft(data: ChatData, draft: RequestedDraft, now: Long): ChatData =
        prune(data, now).let { d -> d.copy(drafts = d.drafts.filterNot { it.id == draft.id } + draft) }

    fun removeDraft(data: ChatData, id: String, now: Long): ChatData =
        prune(data, now).copy(drafts = data.drafts.filterNot { it.id == id })

    fun drafts(data: ChatData, now: Long): List<RequestedDraft> =
        prune(data, now).drafts.sortedByDescending { it.at }

    fun unread(c: ChatRecord): Int = c.lines.count { !it.own && (c.lastReadAt == 0L || it.at > c.lastReadAt) }

    fun summary(contact: Contact, app: MsgApp, record: ChatRecord?, now: Long, zone: ZoneId = ZoneId.systemDefault()): ChatSummary {
        val conv = contact.conv(app)
        val lines = record?.lines.orEmpty()
        val new = record?.let(::unread) ?: 0
        val read = record?.lastReadAt ?: 0
        val first = lines.firstOrNull()?.at ?: 0
        val last = lines.lastOrNull()?.at ?: 0
        val word = if (new == 1) "1 new" else "$new new"
        val text = when {
            new > 0 && read > 0 -> {
                val whenText = if (sameDay(read, now, zone)) clock(Instant.ofEpochMilli(read).atZone(zone)) else dayTime(Instant.ofEpochMilli(read).atZone(zone))
                "$word since you opened it at $whenText"
            }
            new > 0 -> word
            lines.isNotEmpty() -> "Nothing new. Kept since ${day(Instant.ofEpochMilli(first).atZone(zone))}"
            else -> "Nothing yet. Caboose keeps messages from now on."
        }
        return ChatSummary(contact, app, conv, new, lines.size, first, last, text)
    }

    fun summaries(data: ChatData, contacts: List<Contact>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<ChatSummary> {
        val d = prune(data, now)
        return contacts.flatMap { c -> c.apps.map { app -> summary(c, app, chat(d, app, c.conv(app)), now, zone).let { s -> if (s.keptCount == 0 && d.shut != null) s.copy(text = d.shutWords.orEmpty()) else s } } }
            .sortedWith(compareByDescending<ChatSummary> { it.lastAt }.thenBy { it.contact.name.lowercase() })
    }

    fun span(c: ChatRecord?, kind: RangeKind, now: Long, zone: ZoneId = ZoneId.systemDefault()): Span {
        val startDay = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val from = when (kind) {
            RangeKind.SinceRead -> c?.lastReadAt?.takeIf { it > 0 } ?: 0L
            RangeKind.Today -> startDay
            RangeKind.TwoDays -> now - 2 * 86_400_000L
            RangeKind.SevenDays -> now - 7 * 86_400_000L
        }
        return Span(from, now)
    }

    fun view(data: ChatData, contact: Contact, app: MsgApp, kind: RangeKind, now: Long, zone: ZoneId = ZoneId.systemDefault()): RangeView {
        val d = prune(data, now)
        val c = chat(d, app, contact.conv(app))
        val s = span(c, kind, now, zone)
        val inRange = c?.lines.orEmpty().filter { if (kind == RangeKind.SinceRead) it.at > s.from else it.at in s.from..s.to }.sortedBy { it.at }
        val gaps = c?.gaps.orEmpty().filter { g ->
            when (g.kind) {
                GapKind.Listening -> g.to >= s.from && g.from <= s.to
                else -> g.at in s.from..s.to || (kind == RangeKind.SinceRead && g.at > s.from && g.at <= s.to)
            }
        }
        val title = spanTitle(kind, s, inRange.size, now, zone)
        val last = c?.lines?.lastOrNull()?.at
        val emptyTitle = if (d.shut != null) "The kept messages do not open now" else when (kind) {
            RangeKind.Today -> "No messages seen today"
            RangeKind.SinceRead -> "No messages seen since you last opened it"
            RangeKind.TwoDays -> "No messages seen in the last 2 days"
            RangeKind.SevenDays -> "No messages seen in the last 7 days"
        }
        val emptyBody = if (d.shut != null) d.shutWords.orEmpty() else if (last == null) "Nothing yet. Caboose keeps messages from now on."
        else "Caboose sees only what ${Say.app(app)} shows as a notification. If this chat is muted, or you read it on a computer first, nothing reaches the phone. The last message it saw came on ${day(Instant.ofEpochMilli(last).atZone(zone))}."
        return RangeView(kind, s, inRange, gaps, title, gapLine(app, inRange, gaps, s.to, zone), emptyTitle, emptyBody)
    }

    fun spanTitle(kind: RangeKind, s: Span, count: Int, now: Long, zone: ZoneId) = when (kind) {
        RangeKind.SinceRead -> (if (s.from > 0) "Since ${stamp(s.from, now, zone)}" else "Kept") + " · $count messages"
        RangeKind.Today -> "Today · $count messages"
        RangeKind.TwoDays -> "${stamp(s.from, now, zone)} to now · $count messages"
        RangeKind.SevenDays -> "${stamp(s.from, now, zone)} to now · $count messages"
    }

    fun gapLine(app: MsgApp, lines: List<KeptLine>, gaps: List<Gap>, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (gaps.isEmpty()) return "From ${lines.size} messages Caboose saw"
        val parts = mutableListOf<String>()
        gaps.filter { it.kind == GapKind.Listening }.sortedBy { it.from }.forEach { g ->
            parts += "Caboose was not listening from ${stamp(g.from, now, zone)} to ${stamp(g.to, now, zone)}"
        }
        val count = gaps.filter { it.kind == GapKind.Count }.maxByOrNull { it.at }
        if (count != null) parts += "${Say.app(app)} said ${count.said} new where Caboose saw ${lines.size}"
        if (gaps.any { it.kind == GapKind.Hidden }) parts += "Android hid a message in this chat"
        if (gaps.any { it.kind == GapKind.Names }) parts += "Some names were missing in this group"
        return if (parts.size == 1) parts.single() + "." else parts.dropLast(1).joinToString(", ") + ", and " + parts.last() + "."
    }

    fun lineFor(l: KeptLine, zone: ZoneId): String =
        "${clock(Instant.ofEpochMilli(l.at).atZone(zone))} ${if (l.own) "You" else l.sender.ifBlank { "Someone" }}: ${l.shown}"

    fun lastLines(c: ChatRecord?, count: Int = 12): List<String> = c?.lines.orEmpty().takeLast(count).map { l -> "${if (l.own) "You" else l.sender.ifBlank { "Someone" }}: ${l.shown}" }

    private fun sameDay(a: Long, b: Long, zone: ZoneId) = Instant.ofEpochMilli(a).atZone(zone).toLocalDate() == Instant.ofEpochMilli(b).atZone(zone).toLocalDate()
    private fun clock(z: java.time.ZonedDateTime) = z.format(this.clock)
    private fun day(z: java.time.ZonedDateTime) = z.format(this.day)
    private fun dayTime(z: java.time.ZonedDateTime) = z.format(this.dayTime)
    private fun stamp(t: Long, now: Long, zone: ZoneId): String {
        val z = Instant.ofEpochMilli(t).atZone(zone)
        return if (sameDay(t, now, zone)) clock(z) else dayTime(z)
    }
}

/** Sealed storage for kept chat lines, gaps, read marks and requested drafts. Never in a backup. */
class ChatVault(private val sp: SharedPreferences, private val box: SecretBox, private val key: String = "blob") {
    private val json = Json
    /** Changes that are not on the disk yet, because the Keystore does not answer. They are made again on top of what it holds. */
    private val waiting = ArrayList<(ChatData) -> ChatData>()
    /** The latest time seen. Who took an earlier one and then waited for the Keystore must not make what came meanwhile lie in the future. */
    private var latest = 0L

    /** A text that does not open now is left as it is. One that never opens again holds nothing back. */
    @Synchronized fun load(at: Long): ChatData {
        val now = maxOf(at, latest).also { latest = it }
        val raw = sp.getString(key, null).orEmpty()
        val o = if (raw.isEmpty()) null else runCatching { box.read(raw) }.getOrDefault(Opened.NotNow)
        if (o == Opened.NotNow) return ChatKeep.prune(changed(ChatData()), now).copy(shut = o)
        val d = (o as? Opened.Text)?.let { runCatching { json.decodeFromString<ChatData>(it.plain) }.getOrNull() } ?: ChatData()
        val next = ChatKeep.prune(changed(d), now)
        if (next == d || runCatching { save(next) }.isSuccess) waiting.clear()
        return next
    }
    private fun changed(d: ChatData) = waiting.fold(d) { was, f -> f(was) }
    fun save(d: ChatData) { sp.edit().putString(key, box.seal(json.encodeToString(d))).apply() }
    /** [f] gets the one time of this change, also when it is made again later. */
    @Synchronized fun update(at: Long, f: (ChatData, Long) -> ChatData): ChatData { val now = maxOf(at, latest); waiting += { f(it, now) }; return load(now) }
    /** A deletion, for which the person was told that it is done: made and written now, or not at all and null. */
    @Synchronized fun delete(at: Long, f: (ChatData, Long) -> ChatData): ChatData? {
        val d = load(at)
        if (d.shut != null || waiting.isNotEmpty()) return null
        return ChatKeep.prune(f(d, latest), latest).takeIf { runCatching { save(it) }.isSuccess }
    }
}

class ChatStore(ctx: Context) {
    private val vault = ChatVault(ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE), VaultBox)
    fun data(now: Long = System.currentTimeMillis()): ChatData = vault.load(now)
    fun update(f: (ChatData, Long) -> ChatData): ChatData = vault.update(System.currentTimeMillis(), f)
    fun delete(f: (ChatData, Long) -> ChatData): ChatData? = vault.delete(System.currentTimeMillis(), f)
    fun prune(now: Long = System.currentTimeMillis()) { vault.load(now) }

    companion object {
        const val FILE = "messages_kept"
        @Volatile private var inst: ChatStore? = null
        fun get(ctx: Context): ChatStore = inst ?: synchronized(this) { inst ?: ChatStore(ctx).also { inst = it } }
    }
}
