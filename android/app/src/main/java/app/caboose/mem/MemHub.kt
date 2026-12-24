package app.caboose.mem

import app.caboose.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull

enum class MemStatus { NotChecked, Checking, Connected, Unreachable, KeyRefused }

/**
 * The one door to Nowledge Mem. Every call starts with [active], so with the switch off nothing here touches the network.
 * Reads return null or empty on any failure: Mem is never allowed to break a chat.
 */
object MemHub {
    private val _status = MutableStateFlow(MemStatus.NotChecked)
    val status: StateFlow<MemStatus> = _status
    private val _lastStatus = MutableStateFlow(MemStatus.NotChecked)
    val lastStatus: StateFlow<MemStatus> = _lastStatus
    private val _checkedAt = MutableStateFlow(0L)
    val checkedAt: StateFlow<Long> = _checkedAt

    /** What Mem answered at the last check, when it did answer and it was no use. Blank for [MemStatus.Unreachable] without an answer. */
    @Volatile var why = ""; private set

    internal fun seedStatus(status: MemStatus) {
        why = ""
        _status.value = status
        _lastStatus.value = status
        _checkedAt.value = System.currentTimeMillis()
    }

    private const val BUNDLE_CHARS = 1_200
    private const val WAIT_MS = 3_000L

    fun active(s: Settings) = s.memOn && s.memUrl.startsWith("http")
    fun client(s: Settings) = MemClient(s.memUrl, s.memKey, s.memSpace, shut = s.memShut)

    private val _spaces = MutableStateFlow<SpaceList>(SpaceList.Unknown)
    val spaces: StateFlow<SpaceList> = _spaces

    @Volatile private var asked = ""

    /** Keeps what [settled] finds out. Set by Prefs, because the calls here only get a copy of the settings. */
    var keep: ((Settings) -> Settings) -> Unit = {}

    /** Asks which spaces there are. If the chosen one is gone, the settings go back to the default space, and the answer already has it. */
    suspend fun settled(s: Settings): Settings {
        if (!active(s)) return s
        if (asked != s.memUrl) { asked = s.memUrl; _spaces.value = SpaceList.Unknown }
        val list = client(s).spaces()
        _spaces.value = list
        val now = MemSpaces.settle(s, list)
        if (now != s) keep { if (it.memUrl == s.memUrl && it.memSpace == s.memSpace) MemSpaces.settle(it, list) else it }
        return now
    }

    /** Runs [f]. If Mem refuses it because the chosen space is gone, it runs again in the default space. Any other refusal stands. */
    suspend fun <R> call(s: Settings, f: suspend (MemClient) -> R): R = try { f(client(s)) } catch (e: MemException) {
        if (s.memSpace.isEmpty() || e.code !in 400..499 || e.kind != MemException.Kind.Failed) throw e
        val now = settled(s)
        if (now.memSpace == s.memSpace) throw e
        f(client(now))
    }

    suspend fun check(s: Settings): MemStatus {
        if (_status.value != MemStatus.Checking && _status.value != MemStatus.NotChecked) {
            _lastStatus.value = _status.value
        }
        _status.value = MemStatus.Checking
        val r = try { call(s) { it.check() }; settled(s); why = ""; MemStatus.Connected } catch (e: MemException) {
            why = if (e.kind == MemException.Kind.Failed) e.message.orEmpty() else ""
            if (e.kind == MemException.Kind.KeyRefused) MemStatus.KeyRefused else MemStatus.Unreachable
        }
        _status.value = r
        _lastStatus.value = r
        _checkedAt.value = System.currentTimeMillis()
        return r
    }

    /** Working Memory for the frozen system prompt, read once at the first message of a chat. Null means use local memory. */
    suspend fun bundle(s: Settings): String? = read(s).text

    /** [offline] is true only when Mem is on and gave no answer. An answer with nothing in it is not offline. */
    data class Bundle(val text: String?, val offline: Boolean)

    suspend fun read(s: Settings): Bundle {
        if (!active(s)) return Bundle(null, false)
        return withTimeoutOrNull(WAIT_MS) { runCatching { Bundle(workingMemory(s)?.let(MemText::forModel)?.trim()?.take(BUNDLE_CHARS)?.ifEmpty { null }, false) }.getOrNull() } ?: Bundle(null, true)
    }

    /** A space that is gone may answer with nothing instead of a refusal. */
    private suspend fun workingMemory(s: Settings): String? = call(s) { it.workingMemory() } ?: if (s.memSpace.isEmpty()) null else settled(s).let { if (it == s) null else client(it).workingMemory() }

    /** Memories that match one message, for its tail. */
    suspend fun matches(s: Settings, text: String): List<String> {
        if (!active(s) || text.isBlank()) return emptyList()
        return withTimeoutOrNull(WAIT_MS) { runCatching { call(s) { it.search(text.take(300), 3) } }.getOrNull() }.orEmpty()
            .map { (if (it.title.isNotBlank()) it.title + ": " else "") + it.content.replace(Regex("\\s+"), " ") }
    }

    /** What the Working Memory card shows, and the whole text behind it. */
    data class Card(val lines: List<String>, val text: String)

    suspend fun card(s: Settings): Card? {
        if (!active(s) || !s.memCard) return null
        val t = withTimeoutOrNull(WAIT_MS) { runCatching { call(if (s.memSpace.isEmpty()) s else settled(s)) { it.workingMemory() } }.getOrNull() } ?: return null
        return Card(MemText.headlines(t), MemParse.untitled(MemText.clean(t))).takeIf { it.lines.isNotEmpty() }
    }

    /** One memory that the text of Mem names, or null when it cannot be read. */
    suspend fun memory(s: Settings, id: String): MemHit? = if (!active(s)) null else runCatching { client(s).memory(id) }.getOrNull()
}
