package app.caboose.automation

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

enum class AppMode(val label: String) { Ask("Ask first"), Allowed("Allowed"), Off("Off") }

/** One row of the allow-list. [trusted] means submit, buy, post, send and delete no longer ask in this app. */
@Serializable
data class AppRule(val pkg: String, val label: String, val mode: AppMode = AppMode.Ask, val trusted: Boolean = false)

/** [chats] are the saved chats that started while the service was on, so their tool block never changes. */
@Serializable
data class ScreenData(
    val consented: Boolean = false, val apps: List<AppRule> = emptyList(), val chats: List<String> = emptyList(),
    val pillLeft: Boolean = false, val pillY: Int = 24,
)

/** Changes to the screen lane's settings, apart from where they are kept. */
object ScreenRules {
    private const val MAX_CHATS = 500
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(raw: String): ScreenData = runCatching { json.decodeFromString<ScreenData>(raw) }.getOrDefault(ScreenData())
    fun encode(d: ScreenData): String = json.encodeToString(d)

    fun rule(d: ScreenData, pkg: String) = d.apps.firstOrNull { it.pkg == pkg }

    /** A new app starts as Ask first. An app already on the list keeps its row. */
    fun add(d: ScreenData, pkg: String, label: String) =
        if (rule(d, pkg) != null) d else d.copy(apps = (d.apps + AppRule(pkg, label)).sortedBy { it.label.lowercase() })
    fun put(d: ScreenData, r: AppRule) = d.copy(apps = (d.apps.filterNot { it.pkg == r.pkg } + r).sortedBy { it.label.lowercase() })
    fun remove(d: ScreenData, pkg: String) = d.copy(apps = d.apps.filterNot { it.pkg == pkg })
    fun mode(d: ScreenData, pkg: String, m: AppMode) = d.copy(apps = d.apps.map { if (it.pkg == pkg) it.copy(mode = m) else it })
    fun trust(d: ScreenData, pkg: String, on: Boolean) = d.copy(apps = d.apps.map { if (it.pkg == pkg) it.copy(trusted = on) else it })

    fun remember(d: ScreenData, chat: String) = if (chat in d.chats) d else d.copy(chats = (d.chats + chat).takeLast(MAX_CHATS))

    /** Decided when the chat starts and then kept: a service switched on or off later does not change a chat's tools. */
    fun offers(known: Boolean, first: Boolean, on: Boolean) = known || (first && on)

    /** The installed app a name means: exact first, then the only one that contains it. */
    fun match(apps: List<Pair<String, String>>, name: String): Pair<String, String>? {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return null
        apps.firstOrNull { it.first == n || it.second.lowercase() == n }?.let { return it }
        val want = n.split(' ').filter { it != "app" && it.isNotEmpty() }
        if (want.isEmpty()) return null
        // "the chrome app" and "google chrome" both mean Chrome; two apps that fit equally well mean none.
        return apps.filter { it.second.lowercase() in want }.singleOrNull()
            ?: apps.filter { it.second.lowercase().split(' ').containsAll(want) }.singleOrNull()
            ?: apps.filter { it.second.lowercase().startsWith(n) }.singleOrNull()
    }
}

/** What the engine needs from the allow-list. */
interface AppBook {
    val data: StateFlow<ScreenData>
    fun update(f: (ScreenData) -> ScreenData)
}

/** Kept in a file that Android never backs up: consent to drive an app belongs to this phone. */
class ScreenStore private constructor(ctx: Context) : AppBook {
    private val file = File(ctx.applicationContext.noBackupFilesDir, "screen_lane.json")
    private val _data = MutableStateFlow(if (file.exists()) ScreenRules.decode(runCatching { file.readText() }.getOrDefault("")) else ScreenData())
    override val data: StateFlow<ScreenData> get() = _data

    /** Temporary chats leave nothing on disk, so their decision lives here. */
    private val tempChats = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    @Synchronized override fun update(f: (ScreenData) -> ScreenData) {
        val n = f(_data.value)
        if (n == _data.value) return
        _data.value = n
        val tmp = File(file.path + ".tmp")
        runCatching { tmp.writeText(ScreenRules.encode(n)); tmp.renameTo(file) }
    }

    fun offers(chat: String, first: Boolean, temporary: Boolean, on: Boolean): Boolean {
        val ok = ScreenRules.offers(if (temporary) chat in tempChats else chat in _data.value.chats, first, on)
        if (ok) { if (temporary) tempChats += chat else update { ScreenRules.remember(it, chat) } }
        return ok
    }

    companion object {
        @Volatile private var inst: ScreenStore? = null
        fun get(ctx: Context): ScreenStore = inst ?: synchronized(this) { inst ?: ScreenStore(ctx).also { inst = it } }
    }
}
