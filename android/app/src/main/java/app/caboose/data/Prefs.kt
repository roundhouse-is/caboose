package app.caboose.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.caboose.agent.Catalog
import app.caboose.net.ServerKey
import app.caboose.net.Service
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** What came of opening a sealed text. */
sealed interface Opened {
    data class Text(val plain: String) : Opened { override fun toString() = "Text(redacted)" }
    /** The Keystore did not answer. The same text may open a moment later. */
    data object NotNow : Opened
    /** Another key sealed it, or it is damaged. It never opens again. */
    data object Gone : Opened
}

/**
 * AES-256-GCM sealing of short secrets under a key from [key]. The output is base64 of IV + ciphertext + tag, so the
 * same secret seals to different text each time and a changed byte opens to "". Pure JVM, so it can be tested.
 */
class Sealer(private val key: () -> SecretKey) {
    fun seal(plain: String): String {
        if (plain.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val ct = c.doFinal(plain.toByteArray())
        return Base64.getEncoder().encodeToString(c.iv + ct)
    }
    fun open(sealed: String): String {
        if (sealed.isEmpty()) return ""
        return (read(sealed) as? Opened.Text)?.plain.orEmpty()
    }
    /** The Keystore of some phones fails once and then answers, so it is asked once more at once. */
    fun read(sealed: String): Opened = once(sealed).let { if (it == Opened.NotNow) once(sealed) else it }
    private fun once(sealed: String): Opened {
        return try {
            val raw = Base64.getDecoder().decode(sealed)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            Opened.Text(String(c.doFinal(raw.copyOfRange(12, raw.size))))
        } catch (e: Exception) {
            val never = e is javax.crypto.AEADBadTagException || e is IllegalArgumentException || e is IndexOutOfBoundsException || e is android.security.keystore.KeyPermanentlyInvalidatedException
            if (never) Opened.Gone else Opened.NotNow
        }
    }
}

/** The key that is there, or a new one. A new one replaces the old, so two callers at the same moment must not both make one. */
internal class OneKey(private val find: () -> SecretKey?, private val make: () -> SecretKey) {
    @Synchronized fun get(): SecretKey = find() ?: make()
}

/** The gateway key and the backup passphrase are sealed with a non-exportable key in the Android Keystore. Neither touches disk in clear. */
object Vault {
    private const val ALIAS = "caboose-vault"
    private fun find(): SecretKey? = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as? SecretKey
    private fun make(): SecretKey {
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return g.generateKey()
    }
    private val key = OneKey(::find, ::make)
    private val sealer = Sealer { key.get() }
    fun seal(plain: String): String = sealer.seal(plain)
    fun open(sealed: String): String = sealer.open(sealed)
    fun read(sealed: String): Opened = sealer.read(sealed)
}

data class Settings(
    val servers: List<ModelServer> = emptyList(),
    /** Who does what. Read it through [pick] and [of]: a job nobody chose for has no entry. */
    val jobs: Map<ModelJob, JobPick> = emptyMap(),
    /** The model that Ask another model asked last. Only a help to find it again, so it is not in a backup. */
    val lastAsked: JobPick = JobPick(),
    /** The answer under which a model was offered as the one for second opinions. It is offered under one answer only, so 0 is never. */
    val secondOffer: Long = 0,
    /**
     * Which servers may answer while the own computer of the chat is away, by their address: the model there for a yes, blank for a no. One
     * that is not in it was never asked about. By address, so that a yes cannot pass to another server. Not in a backup: it is a permission
     * given on this phone.
     */
    val spares: Map<String, String> = emptyMap(),
    val ttsVoice: String = "af_heart",
    /** How fast speech plays. The player does it, so it works with any server. */
    val ttsSpeed: Float = 1f,
    /** The phone reads aloud although the server has a voice too. When only one of them can, nobody is asked. */
    val phoneSpeaks: Boolean = false,
    /** The voice of the phone by language. Not in a backup: another phone has other voices. */
    val phoneVoices: Map<String, String> = emptyMap(),
    /** Live has said once that the phone speaks. */
    val phoneSpeaksTold: Boolean = false,
    /**
     * How Live talks, by the id of the server that chats run on: a [app.caboose.ui.LiveWay] key. A server that is not in it has the usual
     * way. Not in a backup: ids are of this phone.
     */
    val liveWays: Map<String, String> = emptyMap(),
    /** The phone writes down what is said although the server could too. Not in a backup: the model for it is on this phone. */
    val phoneHears: Boolean = false,
    /** Live has said once that the phone listens. */
    val phoneHearsTold: Boolean = false,
    val theme: String = "system",           // system | dark | light
    val instructions: String = "",
    /** The person's language as a code, empty for the phone's. See [PersonLanguage]. */
    val language: String = "",
    /** The language that the sentences on top of the folders were last written in. Not shown and not in a backup. */
    val saidIn: String = "",
    val speakReplies: Boolean = false,
    /** Auto mode: every approval is granted in chat. One switch for the whole app, kept until it is turned off. */
    val autoMode: Boolean = false,
    /** Ask for the screen lock before Your health opens. A phone setting, not in a backup. */
    val lockOn: Boolean = true,
    val toolOn: Map<String, Boolean> = emptyMap(),
    val toolPerm: Map<String, String> = emptyMap(),   // auto | ask | off
    /** Calendars Caboose does not read, by their id on this phone. Not in a backup: on another phone the ids mean other calendars. */
    val calendarsOff: Set<Long> = emptySet(),
    /** The calendar that new events went to last, 0 for none yet. */
    val calendarTo: Long = 0,
    /** Remote calendars (CalDAV through a mail account, Proton links) switched off for Caboose, by their key. Not in a backup. */
    val remoteCalendarsOff: Set<String> = emptySet(),
    /** The remote calendar that new events went to last, blank for none yet. */
    val remoteCalendarTo: String = "",
    val onboarded: Boolean = false,
    /** The green line in the first chat after a server was connected, gone with the first answer. */
    val connectedLine: Boolean = false,
    /** Chats came from a backup: the empty-chat starters stay away. */
    val fromBackup: Boolean = false,
    /** A backup was restored during setup. What is left to ask is only what the chats need to be answered. */
    val restored: Boolean = false,
    val backupUri: String = "",
    /** off, daily, weekly or monthly, blank for somebody who never chose. [BackupPlan.every] says what holds. */
    val backupFreq: String = "",
    val backupPass: String = "",
    /** Why the passphrase, the key for Mem or logins of search services are blank although there are some: they did not open. Not in a backup. Null with a blank secret means that there is none. */
    val passShut: Opened? = null, val memShut: Opened? = null, val searchShut: Opened? = null,
    val lastBackup: Long = 0,
    /** When the first automatic backup since the last good one failed, 0 when none did, and why the last one did. */
    val backupFailedAt: Long = 0,
    val backupFault: String = "",
    val backupWifiOnly: Boolean = true,
    val backupEncrypt: Boolean = true,
    /** Include generated images and other saved files in the backup. */
    val backupMedia: Boolean = true,
    /** The person was asked once whether the papers of a folder go to their drive too. */
    val filingAsked: Boolean = false,
    val lastBackupSize: Long = 0,
    /** "N chats, M memories, K automations" of the last backup, written when the file is saved. */
    val lastBackupCounts: String = "",
    /** Where the last backup went: blank for the folder, else the name of the place. */
    val lastBackupTo: String = "",
    /** Backups go to Google Drive and not to the folder. The sign-in is in [app.caboose.drive.DriveStore]. */
    val backupDrive: Boolean = false,
    /** Nowledge Mem: the one global switch, the address, the sealed key, and whether new chats show the Working Memory card. */
    val memOn: Boolean = false,
    val memUrl: String = "",
    val memKey: String = "",
    val memCard: Boolean = true,
    /** Id of the space in Mem, blank for the default one, its name, and the name of one that was chosen and is gone until the user has read so. */
    val memSpace: String = "",
    val memSpaceName: String = "",
    val memSpaceGone: String = "",
    /** Send finished chats to Mem as threads. Off until the user turns it on. */
    val memSync: Boolean = false,
    /** Day (yyyy-MM-dd) on which the Working Memory card was hidden. */
    val memHideDay: String = "",
    /** Id of the [app.caboose.agent.SearchKind] that answers web searches, blank for the built-in search. */
    val searchBy: String = "",
    /** By that id, so that going back to a service finds its key again. */
    val searchLogins: Map<String, SearchLogin> = emptyMap(),
    /** Free services the person chose not to use. */
    val searchOff: Set<String> = emptySet(),
    /** When the person's own service fails, the free ones answer. */
    val searchFreeFallback: Boolean = true,
    /** The address the weather tool asks, MET Norway when empty. One setting with no screen yet, so a service of one's own can come later. */
    val weatherUrl: String = "",
    /** Services that rest after a refusal or fault, by id, kept across restarts. */
    val searchRests: Map<String, SearchRest> = emptyMap(),
    /** When each service last answered, by id. */
    val searchLast: Map<String, Long> = emptyMap(),
    /** The bank app that scanned bills open in. Not in a backup: another phone has other apps. */
    val bank: app.caboose.bills.BankPick = app.caboose.bills.BankPick(),
    /** Last five run minutes per depth, server and model, for time estimates. Not in a backup. */
    val researchMinutes: Map<String, List<Int>> = emptyMap(),
    /** Whether quiet suggestion cards under answers are enabled. On by default. */
    val suggestionsOn: Boolean = true,
    /** Single ledger of every suggestion kind offered on this phone. */
    val suggestionLedger: app.caboose.suggestions.SuggestionLedger = app.caboose.suggestions.SuggestionLedger(),
    /** Android permissions that Caboose has asked for at least once. Not in a backup. */
    val askedPerms: Set<String> = emptySet(),
    /** Whether browser tasks always start in a private, empty cookie jar. */
    val privateBrowser: Boolean = false,
    /** Scan papers with Google ML Kit Document Scanner when available. Phone-local, not in backups. */
    val googleScanner: Boolean = true,
    /** Translate form labels on this phone with ML Kit Translation when available. Phone-local, default on with opt-out. */
    val formsOnDevice: Boolean = true,
    /** Per-server override (1-5) for concurrent form translation batches; absent means Auto (3 gateway / 1 local). Phone-local. */
    val formParallelism: Map<String, Int> = emptyMap(),
    /** Optional per-model override (1-5) keyed by "serverId|modelId". Phone-local. */
    val formModelParallelism: Map<String, Int> = emptyMap(),
    /** Optional explicit user model role alias map: serverId -> (roleKey -> modelId). Phone-local. */
    val formRoleOverrides: Map<String, Map<String, String>> = emptyMap(),
    /** Language pairs ("src->dst") where the one-time Get language / Not now prompt was answered. Phone-local. */
    val formPackAsked: Set<String> = emptySet(),
    /** The newest assistant message seen in each saved chat. Not in a backup. */
    val chatSeen: Map<String, Long> = emptyMap(),
    /** Every message at or below this id counts as seen, so a new install or restore starts without dots. Not in a backup. */
    val seenFloor: Long = 0,
    /** When each saved chat was last opened, for Recent chats. Not in a backup. */
    val chatUsed: Map<String, Long> = emptyMap(),
    /** The last day a deal notice went out, so there is at most one a day. */
    val shopNoticeDay: String = "",
    /** The day of the last web search for more shops, which all watches share. */
    val shopSearchDay: String = "",
    /** Birthday and end-of-year reminders in Your turn. Off until the person turns them on. */
    val shopGifts: Boolean = false,
    /** Calendars picked for birthday and Christmas steps. */
    val giftCalendars: Set<Long> = emptySet(),
    /** Phone-local Germany E-Rezept pharmacy app package and label. Not in backups. */
    val rxApp: String = "",
    val rxAppName: String = "",
    /** Server name last acknowledged in the Bring in papers notice. Phone-local, not in backups. */
    val bringServer: String = "",
    /** The last version whose news was seen, or whose line about it was closed. Empty after an update from a version that did not keep it, see [News]. Not in a backup. */
    val newsSeen: String = "",
    /** About me keeps nothing new and uses nothing. In a backup, so that a restore does not turn it on. */
    val aboutOff: Boolean = false,
    /** About me counts what repeats in trips and bills, see [app.caboose.agent.Insights]. */
    val aboutCount: Boolean = true,
    /** What was counted and deleted, with the time, so that the same tickets do not bring it back. */
    val aboutGone: Map<String, Long> = emptyMap(),
    /** Automatically look up unknown non-delicate merchants using only merchant name and country code. ON by default. */
    val resolveMerchantsAuto: Boolean = true,
    /** Remembered per-person choice for web search in new temporary chats. Phone-local, starts ON. */
    val tempWebSearch: Boolean = true,
    /** Optional user-controlled HTTP/SOCKS5 proxy URL for temporary chats. Excluded from Caboose backups. */
    val tempProxyUrl: String = "",
    /** Optional Android-only 2-4h event-day check cadence for entity/status watches. Off until opted in. Phone-local, not in backups. */
    val watchEventDayChecks: Boolean = false,
    /** Global pause switch for standing watches. Phone-local, not in backups. */
    val watchAllPaused: Boolean = false,
    /** The last day a standing-watch FYI digest went out, so there is at most one a day. */
    val watchDigestDay: String = "",
) {
    val searchKind: app.caboose.agent.SearchKind get() = app.caboose.agent.SearchKind.of(searchBy)
    fun searchLogin(k: app.caboose.agent.SearchKind): SearchLogin = searchLogins[k.id] ?: SearchLogin()
    /** Forgets the login of a search service. While the saved ones do not open, an empty one stands for the removal until they do. */
    fun withoutSearch(id: String) = if (searchShut == Opened.NotNow) copy(searchLogins = searchLogins + (id to SearchLogin())) else copy(searchLogins = searchLogins - id, searchShut = null)
    /** There is a place backups go to. */
    val backupPlace: Boolean get() = backupDrive || backupUri.isNotBlank()
    fun server(id: String): ModelServer? = servers.firstOrNull { it.id == id }
    /** The server that does every job that was not given its own. The others are there for single jobs. */
    val main: ModelServer get() = servers.firstOrNull() ?: ModelServer.None
    /** The server that does [job]. Live voice follows Chat until explicitly given a server. */
    fun of(job: ModelJob): ModelServer =
        if (job == ModelJob.Live) jobs[job]?.server?.ifEmpty { null }?.let(::server) ?: of(ModelJob.Chat)
        else jobs[job]?.let { server(it.server) } ?: main
    /** The choice for [job], with the id of the server that does it now. */
    fun pick(job: ModelJob): JobPick = JobPick(of(job).id, jobs[job]?.model.orEmpty())
    /** The servers that have a job. Only these are contacted. */
    val inUse: List<ModelServer> get() = ModelJob.entries.filter {
        when (it) {
            ModelJob.Second, ModelJob.Research -> pick(it).model.isNotEmpty()
            ModelJob.Live -> jobs[it] != null
            else -> true
        }
    }.map { of(it) }.distinctBy { it.id }.filter { it.id.isNotEmpty() }
    /** Its name once there are several servers, else blank: with one server nobody needs to be told which. */
    fun label(job: ModelJob): String = label(of(job))
    fun label(s: ModelServer): String = if (servers.size > 1) s.name else ""
    /** Said where [s] does not take its key, or has none. */
    fun keyTrouble(s: ModelServer): String =
        if (s.needsKey) label(s).ifBlank { "Your server" } + " needs its key. Enter it in Settings." else label(s).ifBlank { "The server" } + " refused this key. Check it in Settings."

    /** The model chats use now. [named] is what was chosen. */
    val chatModel: String get() = app.caboose.agent.Jobs.chat(this)
    /** The chosen model name, or the usual one when nothing was chosen. What is really used also depends on the server's list. */
    fun named(job: ModelJob): String = pick(job).model.ifBlank { job.usual }
    /** Address and key of the server chats run on. */
    val url: String get() = of(ModelJob.Chat).url
    val key: String get() = of(ModelJob.Chat).key

    /** The model for second opinions, null until a person chose one. */
    val second: JobPick? get() = pick(ModelJob.Second).takeIf { it.model.isNotEmpty() }

    fun choose(job: ModelJob, model: String, server: String = pick(job).server): Settings = when {
        (job == ModelJob.Second || job == ModelJob.Research) && model.isEmpty() -> copy(jobs = jobs - job)
        job == ModelJob.Live ->
            if (model.isEmpty() && server == of(ModelJob.Chat).id) copy(jobs = jobs - job)
            else copy(jobs = jobs + (job to JobPick(server, model)))
        else -> copy(jobs = jobs + (job to JobPick(if (server == main.id && !(job == ModelJob.Images && of(ModelJob.Chat).computer != null)) "" else server, model)))
    }
    // While a computer has the chats, a blank server for pictures is one that is asked about first, see [app.caboose.computer.PictureServer].
    fun put(s: ModelServer) = copy(servers = if (server(s.id) == null) servers + s else servers.map { if (it.id == s.id) s else it })
    /**
     * Sets the address and key of server [id], by default the main one, and makes it when there is none. What was said about its models and paths
     * belongs to the old address. No [key] takes the one away that is there, unless it only does not open now: nobody was shown that it is there.
     */
    fun at(url: String, key: String = "", id: String = main.id): Settings {
        val was = server(id) ?: return put(ModelServer(id.ifEmpty { ModelServer.FIRST }, url, key = key))
        val same = was.url == url && was.login.isEmpty()
        val keep = key.isEmpty() && was.notNow
        return put(was.copy(url = url, key = key, needsKey = keep, sealed = if (keep) was.sealed else "", name = if (was.name == Address.host(was.url)) Address.host(url) else was.name, typed = if (same) was.typed else emptyList(), paths = if (same) was.paths else emptyMap(), login = ""))
    }
    /**
     * Keeps [key] for the service at [url]. A server that is there already only gets its new key, and a new one gets no job: the person gives it some.
     * During setup it is the server for everything, with [model] for chats, and one that was signed out stays in the list without a job.
     */
    fun signedIn(url: String, key: String, name: String, newId: String, model: String = Service.at(url)?.auto.orEmpty(), /** For a server with a [ModelServer.login], which has no key here and is found by [newId]. */ login: String = ""): Settings {
        val was = if (login.isEmpty()) servers.firstOrNull { it.isAt(url) } else server(newId)
        val id = was?.id ?: if (servers.isEmpty()) ModelServer.FIRST else newId
        val free = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name $it" }.first { n -> servers.none { it.id != id && it.name.equals(n, true) } }
        val sv = was?.copy(key = key, needsKey = false, sealed = "") ?: ModelServer(id, url, free, key, login = login)
        // What came from the backup stays as it is, the choice of models too.
        if (onboarded || restored && was != null) return put(sv)
        val mine = was != null && main.id == id
        return copy(servers = listOf(sv) + servers.filter { it.id != id }, jobs = (if (mine) jobs else emptyMap()) + (ModelJob.Chat to JobPick("", model.ifEmpty { if (mine) jobs[ModelJob.Chat]?.model.orEmpty() else "" })))
    }
    /** The server setup is about: after a restore the one the chats run on. */
    val asked: ModelServer get() = if (restored) of(ModelJob.Chat) else main
    /** Setup is over. Chats whose server did not come back with a key go to [on], the one that was connected instead. */
    fun setUp(on: String = main.id): Settings {
        val to = if (restored && !asked.ready) server(on)?.takeIf { it.ready } ?: servers.firstOrNull { it.ready } else null
        return (if (to == null) this else choose(ModelJob.Chat, to.service?.auto.orEmpty().ifEmpty { pick(ModelJob.Chat).model }, to.id)).copy(onboarded = true, restored = false, connectedLine = !restored)
    }
    /** For the start of the app: a restore that finished is also the end of setup, if the chats can be answered. */
    fun goOn(): Settings = if (restored && !onboarded && asked.ready) setUp() else this
    /** Deletes the key of the only server and goes back to setup. Its address stays, to be offered there again. */
    fun signedOut() = copy(servers = servers.map { it.copy(key = "", sealed = "", needsKey = true) }, onboarded = false)
    /** The sign-in of one server ended. It stays in the list and asks for it. */
    fun signedOut(id: String) = server(id)?.let { put(it.copy(needsKey = true)) } ?: this
    /** Deletes a server with its key. Each of its jobs goes where [moves] says, or to the main server. When that is the one that goes, the next one takes its place. */
    fun remove(id: String, moves: Map<ModelJob, JobPick> = emptyMap()): Settings {
        val rest = copy(servers = servers.filter { it.id != id }, jobs = emptyMap())
        return jobs.keys.plus(moves.keys).fold(rest) { n, job ->
            val p = if (pick(job).server == id) moves[job] ?: return@fold n else pick(job)
            n.choose(job, p.model, p.server)
        }
    }

    fun recordResearchMinutes(depth: app.caboose.agent.ResearchDepth, sv: ModelServer, model: String, mins: Int): Settings {
        val k = app.caboose.agent.ResearchDepth.historyKey(depth, sv, model)
        val next = ((researchMinutes[k].orEmpty()) + mins.coerceAtLeast(1)).takeLast(5)
        return copy(researchMinutes = researchMinutes + (k to next))
    }

    /** A data class prints every field. The keys and the passphrase must never reach a log or a crash report that way. */
    override fun toString() = "Settings(servers=$servers, backupPass=${if (backupPass.isEmpty()) "" else "***"}, chatModel=${named(ModelJob.Chat)})"
}

class Prefs(private val sp: SharedPreferences, private val box: SecretBox = VaultBox, private val version: String = app.caboose.BuildConfig.VERSION_NAME) {
    constructor(ctx: Context) : this(ctx.getSharedPreferences("caboose", Context.MODE_PRIVATE))

    private val store = ServerStore(sp, box).apply { migrate() }
    private var pass = Kept.None; private var mem = Kept.None; private var logins = KeptLogins.open("", box)
    private val _s = MutableStateFlow(load())
    val flow: StateFlow<Settings> = _s
    init { follow(_s.value) }
    val value: Settings get() = _s.value

    /** The versions that ran on this phone, for the rule on What's new. Apart from `newsSeen`, which says whether the line is closed. Not in a backup. */
    var ran = News.Ran(sp.getString("newsRan", "").orEmpty(), sp.getString("newsBefore", "").orEmpty()); private set
    /** Once for each start of the app. */
    fun started() = apply { keep(News.start(ran, version, fresh = fresh())) }
    fun keep(r: News.Ran) { if (r != ran) { ran = r; sp.edit().putString("newsRan", r.last).putString("newsBefore", r.before).apply() } }
    /** Local-only expiry window for the What's new line. Apart from `Settings` and backups. */
    private val _newsWindow = MutableStateFlow(readNewsWindow())
    val newsWindowFlow: StateFlow<News.Window> = _newsWindow
    val newsWindow: News.Window get() = _newsWindow.value
    private fun readNewsWindow(): News.Window {
        val v = runCatching { sp.getString("newsVersion", "").orEmpty() }.getOrDefault("")
        val u = runCatching { sp.getLong("newsUntil", 0L) }.getOrDefault(0L)
        return News.Window(v, u).normalized()
    }
    @Synchronized fun keepNewsWindow(w: News.Window) {
        val n = w.normalized()
        val stale = n.empty && (sp.contains("newsVersion") || sp.contains("newsUntil"))
        if (n == newsWindow && !stale) return
        _newsWindow.value = n
        sp.edit().apply {
            if (n.empty) remove("newsVersion").remove("newsUntil")
            else putString("newsVersion", n.version).putLong("newsUntil", n.until)
        }.apply()
    }
    /** Ensures a 7-day window exists when the line is due for the running version, without resetting an existing one. */
    @Synchronized fun ensureNewsWindow(due: Boolean, now: Long = System.currentTimeMillis()): News.Window =
        News.startWindow(newsWindow, version, due, now).also(::keepNewsWindow)
    /** Clears any stored update-line expiry window. */
    @Synchronized fun clearNewsWindow() = keepNewsWindow(News.Window())
    /** Marks the running version's news seen and clears its expiry window (or an older version's). */
    @Synchronized fun markNewsSeen() {
        val seen = News.seen(value.newsSeen, version)
        if (value.newsSeen != seen) update { it.copy(newsSeen = seen) }
        if (!newsWindow.empty && News.order(version, newsWindow.version) >= 0) clearNewsWindow()
    }
    /** An app that was set up without keeping what was seen was updated. One without a server was just installed, and nothing in it is news. */
    private fun fresh() = !sp.contains("newsSeen") && !sp.getBoolean("onboarded", false) && store.servers().isEmpty()

    private fun follow(s: Settings) { Catalog.chat.value = s.of(ModelJob.Chat).id.ifEmpty { ModelServer.FIRST } }

    private fun open(name: String) = Kept.open(sp.getString(name, "").orEmpty(), box)

    private fun load(): Settings { pass = open("backupPass"); mem = open("memKey"); logins = KeptLogins.open(sp.getString("searchLogins", "").orEmpty(), box); return plain().secrets() }

    private fun Settings.secrets() = copy(backupPass = pass.plain, passShut = pass.shut, memKey = mem.plain, memShut = mem.shut, searchLogins = logins.logins, searchShut = logins.shut)

    /** Tries what did not open once more. For the moments at which the person or a backup needs it: nothing here runs by the clock. */
    @Synchronized fun reopen() {
        val s = _s.value
        pass = pass.again(box); mem = mem.again(box); logins = logins.again(box)
        _s.value = s.copy(servers = store.again(s.servers)).secrets()
    }

    private fun plain() = Settings(
        servers = store.servers(),
        jobs = store.jobs(),
        secondOffer = sp.getLong("secondOffer", 0),
        lastAsked = JobPick(sp.getString("askedServer", "").orEmpty(), sp.getString("askedModel", "").orEmpty()),
        spares = runCatching { Json.decodeFromString<Map<String, String>>(sp.getString("spares", "").orEmpty()) }.getOrDefault(emptyMap()),
        ttsVoice = sp.getString("ttsVoice", "af_heart") ?: "af_heart",
        ttsSpeed = sp.getFloat("ttsSpeed", 1f),
        phoneSpeaks = sp.getBoolean("phoneSpeaks", false), phoneSpeaksTold = sp.getBoolean("phoneSpeaksTold", false), phoneHears = sp.getBoolean("phoneHears", false), phoneHearsTold = sp.getBoolean("phoneHearsTold", false),
        phoneVoices = runCatching { Json.decodeFromString<Map<String, String>>(sp.getString("phoneVoices", "").orEmpty()) }.getOrDefault(emptyMap()),
        liveWays = runCatching { Json.decodeFromString<Map<String, String>>(sp.getString("liveWays", "").orEmpty()) }.getOrDefault(emptyMap()),
        theme = sp.getString("theme", "system") ?: "system",
        instructions = sp.getString("instructions", "") ?: "",
        language = sp.getString("language", "") ?: "", saidIn = sp.getString("saidIn", "") ?: "",
        speakReplies = sp.getBoolean("speakReplies", false),
        autoMode = sp.getBoolean("autoMode", false),
        lockOn = sp.getBoolean("lockOn", true),
        toolOn = parseMap(sp.getString("toolOn", "")).mapValues { it.value == "1" },
        // Without this key they were saved before Caboose wrote events itself.
        toolPerm = parseMap(sp.getString("toolPerm", "")).let { if (sp.contains("calendarTo")) it else app.caboose.calendar.CalendarAdd.askAgain(it) },
        calendarTo = sp.getLong("calendarTo", 0),
        calendarsOff = sp.getString("calendarsOff", "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }.toSet(),
        remoteCalendarsOff = sp.getStringSet("remoteCalendarsOff", emptySet()).orEmpty().toSet(),
        remoteCalendarTo = sp.getString("remoteCalendarTo", "") ?: "",
        onboarded = sp.getBoolean("onboarded", false),
        connectedLine = sp.getBoolean("connectedLine", false),
        fromBackup = sp.getBoolean("fromBackup", false),
        restored = sp.getBoolean("restored", false),
        backupUri = sp.getString("backupUri", "") ?: "",
        backupFreq = sp.getString("backupEvery", null) ?: BackupPlan.chosen(sp.getString("backupFreq", null), hadPlace = sp.getBoolean("backupDrive", false) || !sp.getString("backupUri", "").isNullOrEmpty() || sp.getLong("lastBackup", 0) > 0),
        lastBackup = sp.getLong("lastBackup", 0),
        backupFailedAt = sp.getLong("backupFailedAt", 0), backupFault = sp.getString("backupFault", "").orEmpty(),
        backupWifiOnly = sp.getBoolean("backupWifiOnly", true),
        backupEncrypt = sp.getBoolean("backupEncrypt", true),
        backupMedia = sp.getBoolean("backupMedia", true), filingAsked = sp.getBoolean("filingAsked", false),
        lastBackupSize = sp.getLong("lastBackupSize", 0),
        lastBackupCounts = sp.getString("lastBackupCounts", "") ?: "",
        lastBackupTo = sp.getString("lastBackupTo", "") ?: "",
        backupDrive = sp.getBoolean("backupDrive", false),
        memOn = sp.getBoolean("memOn", false),
        memUrl = sp.getString("memUrl", "") ?: "",
        memCard = sp.getBoolean("memCard", true),
        memSpace = sp.getString("memSpace", "") ?: "",
        memSpaceName = sp.getString("memSpaceName", "") ?: "",
        memSpaceGone = sp.getString("memSpaceGone", "") ?: "",
        memSync = sp.getBoolean("memSync", false),
        memHideDay = sp.getString("memHideDay", "") ?: "",
        searchBy = sp.getString("searchBy", "") ?: "",
        searchOff = sp.getString("searchOff", "").orEmpty().split(",").filter { it.isNotBlank() }.toSet(),
        searchFreeFallback = sp.getBoolean("searchFreeFallback", true),
        weatherUrl = sp.getString("weatherUrl", "").orEmpty(),
        searchRests = runCatching { Json.decodeFromString<Map<String, SearchRest>>(sp.getString("searchRests", "").orEmpty()) }.getOrDefault(emptyMap()),
        searchLast = runCatching { Json.decodeFromString<Map<String, Long>>(sp.getString("searchLast", "").orEmpty()) }.getOrDefault(emptyMap()),
        bank = sp.getString("bank", null)?.let { runCatching { Json.decodeFromString<app.caboose.bills.BankPick>(it) }.getOrNull() } ?: app.caboose.bills.BankPick(),
        researchMinutes = runCatching { Json.decodeFromString<Map<String, List<Int>>>(sp.getString("researchMinutes", "").orEmpty()) }.getOrDefault(emptyMap()),
        suggestionsOn = sp.getBoolean("suggestionsOn", true),
        suggestionLedger = runCatching { Json.decodeFromString<app.caboose.suggestions.SuggestionLedger>(sp.getString("suggestionLedger", "").orEmpty()) }.getOrDefault(app.caboose.suggestions.SuggestionLedger()),
        askedPerms = sp.getStringSet("askedPerms", emptySet()).orEmpty().toSet(),
        privateBrowser = sp.getBoolean("privateBrowser", false),
        googleScanner = sp.getBoolean("googleScanner", true),
        formsOnDevice = sp.getBoolean("formsOnDevice", true),
        formParallelism = runCatching { Json.decodeFromString<Map<String, Int>>(sp.getString("formParallelism", "").orEmpty()) }.getOrDefault(emptyMap()),
        formModelParallelism = runCatching { Json.decodeFromString<Map<String, Int>>(sp.getString("formModelParallelism", "").orEmpty()) }.getOrDefault(emptyMap()),
        formRoleOverrides = runCatching { Json.decodeFromString<Map<String, Map<String, String>>>(sp.getString("formRoleOverrides", "").orEmpty()) }.getOrDefault(emptyMap()),
        formPackAsked = sp.getStringSet("formPackAsked", emptySet()).orEmpty().toSet(),
        chatSeen = runCatching { Json.decodeFromString<Map<String, Long>>(sp.getString("chatSeen", "").orEmpty()) }.getOrDefault(emptyMap()),
        seenFloor = sp.getLong("seenFloor", 0),
        chatUsed = runCatching { Json.decodeFromString<Map<String, Long>>(sp.getString("chatUsed", "").orEmpty()) }.getOrDefault(emptyMap()),
        shopNoticeDay = sp.getString("shopNoticeDay", "") ?: "",
        shopSearchDay = sp.getString("shopSearchDay", "") ?: "",
        shopGifts = sp.getBoolean("shop.gifts", false),
        giftCalendars = sp.getString("shop.giftCalendars", "").orEmpty().split(",").mapNotNull { it.toLongOrNull() }.toSet(),
        rxApp = sp.getString("rxApp", "") ?: "",
        rxAppName = sp.getString("rxAppName", "") ?: "",
        bringServer = sp.getString("bringServer", "") ?: "",
        aboutOff = sp.getBoolean("aboutOff", false), aboutCount = sp.getBoolean("aboutCount", true),
        aboutGone = runCatching { Json.decodeFromString<Map<String, Long>>(sp.getString("aboutGone", "").orEmpty()) }.getOrDefault(emptyMap()),
        resolveMerchantsAuto = sp.getBoolean("resolveMerchantsAuto", true),
        tempWebSearch = sp.getBoolean("tempWebSearch", true),
        tempProxyUrl = sp.getString("tempProxyUrl", "") ?: "",
        watchEventDayChecks = sp.getBoolean("watchEventDayChecks", false),
        watchAllPaused = sp.getBoolean("watchAllPaused", false),
        watchDigestDay = sp.getString("watchDigestDay", "") ?: "",
        newsSeen = if (fresh()) version else sp.getString("newsSeen", "").orEmpty(),
    )

    /** [update] for a change of a key, a login or the passphrase. Null when it is saved, else what to say: the Keystore did not take it, and nothing was changed. */
    fun save(f: (Settings) -> Settings): String? = try { update(f); null } catch (e: NotStored) { e.message }

    /** One change at a time: workers write here too, and one that started from older settings must not undo a new key. Throws [NotStored] when [f] brings a new secret, see [save]. */
    @Synchronized fun update(f: (Settings) -> Settings) {
        reopen()
        val n = f(_s.value).let { x -> x.copy(servers = x.servers.map { it.copy(url = it.url.trim().trimEnd('/'), key = ServerKey.clean(it.key)) }, memUrl = x.memUrl.trim().trimEnd('/'), memKey = ServerKey.clean(x.memKey)) }
        val nextPass = pass.next(n.backupPass, n.passShut, box); val nextMem = mem.next(n.memKey, n.memShut, box); val nextLogins = logins.next(n.searchLogins, n.searchShut, box)
        sp.edit().also { store.write(it, n.servers, n.jobs) }
            .putLong("secondOffer", n.secondOffer).putString("askedServer", n.lastAsked.server).putString("askedModel", n.lastAsked.model)
            .putString("spares", Json.encodeToString(n.spares)).putString("bank", Json.encodeToString(n.bank)).putString("researchMinutes", Json.encodeToString(n.researchMinutes))
            .putStringSet("askedPerms", n.askedPerms)
            .putBoolean("privateBrowser", n.privateBrowser)
            .putBoolean("googleScanner", n.googleScanner)
            .putBoolean("formsOnDevice", n.formsOnDevice)
            .putString("formParallelism", Json.encodeToString(n.formParallelism))
            .putString("formModelParallelism", Json.encodeToString(n.formModelParallelism))
            .putString("formRoleOverrides", Json.encodeToString(n.formRoleOverrides))
            .putStringSet("formPackAsked", n.formPackAsked)
            .putBoolean("suggestionsOn", n.suggestionsOn).putString("suggestionLedger", Json.encodeToString(n.suggestionLedger))
            .putString("chatSeen", Json.encodeToString(n.chatSeen)).putLong("seenFloor", n.seenFloor).putString("chatUsed", Json.encodeToString(n.chatUsed)).putString("shopNoticeDay", n.shopNoticeDay).putString("shopSearchDay", n.shopSearchDay)
            .putBoolean("shop.gifts", n.shopGifts).putString("shop.giftCalendars", n.giftCalendars.joinToString(","))
            .putString("rxApp", n.rxApp).putString("rxAppName", n.rxAppName)
            .putString("bringServer", n.bringServer).putString("newsSeen", n.newsSeen).putBoolean("aboutOff", n.aboutOff).putBoolean("aboutCount", n.aboutCount).putString("aboutGone", Json.encodeToString(n.aboutGone))
            .putBoolean("resolveMerchantsAuto", n.resolveMerchantsAuto)
            .putBoolean("tempWebSearch", n.tempWebSearch)
            .putString("tempProxyUrl", n.tempProxyUrl)
            .putBoolean("watchEventDayChecks", n.watchEventDayChecks)
            .putBoolean("watchAllPaused", n.watchAllPaused)
            .putString("watchDigestDay", n.watchDigestDay)
            .putString("ttsVoice", n.ttsVoice).putFloat("ttsSpeed", n.ttsSpeed).putString("theme", n.theme)
            .putBoolean("phoneSpeaks", n.phoneSpeaks).putBoolean("phoneSpeaksTold", n.phoneSpeaksTold).putBoolean("phoneHears", n.phoneHears).putBoolean("phoneHearsTold", n.phoneHearsTold).putString("phoneVoices", Json.encodeToString(n.phoneVoices)).putString("liveWays", Json.encodeToString(n.liveWays))
            .putString("instructions", n.instructions).putString("language", n.language).putString("saidIn", n.saidIn).putBoolean("speakReplies", n.speakReplies).putBoolean("autoMode", n.autoMode)
            .putString("toolOn", n.toolOn.entries.joinToString(",") { "${it.key}=${if (it.value) 1 else 0}" })
            .putString("toolPerm", n.toolPerm.entries.joinToString(",") { "${it.key}=${it.value}" })
            .putLong("calendarTo", n.calendarTo)
            .putString("calendarsOff", n.calendarsOff.joinToString(","))
            .putStringSet("remoteCalendarsOff", n.remoteCalendarsOff)
            .putString("remoteCalendarTo", n.remoteCalendarTo)
            .putBoolean("onboarded", n.onboarded).putBoolean("connectedLine", n.connectedLine).putBoolean("fromBackup", n.fromBackup)
            .putBoolean("restored", n.restored)
            .putString("backupUri", n.backupUri).putString("backupEvery", n.backupFreq).remove("backupFreq")
            .putString("backupPass", nextPass.sealed)
            .putLong("lastBackup", n.lastBackup).putLong("backupFailedAt", n.backupFailedAt).putString("backupFault", n.backupFault)
            .putBoolean("backupWifiOnly", n.backupWifiOnly).putBoolean("backupEncrypt", n.backupEncrypt)
            .putBoolean("backupMedia", n.backupMedia).putBoolean("filingAsked", n.filingAsked).putLong("lastBackupSize", n.lastBackupSize)
            .putString("lastBackupCounts", n.lastBackupCounts).putString("lastBackupTo", n.lastBackupTo).putBoolean("backupDrive", n.backupDrive)
            .putBoolean("memOn", n.memOn).putString("memUrl", n.memUrl)
            .putString("memKey", nextMem.sealed).putBoolean("memCard", n.memCard).putBoolean("memSync", n.memSync)
            .putString("memHideDay", n.memHideDay)
            .putString("memSpace", n.memSpace).putString("memSpaceName", n.memSpaceName).putString("memSpaceGone", n.memSpaceGone)
            .putString("searchBy", n.searchBy).putString("searchLogins", nextLogins.sealed)
            .putString("searchOff", n.searchOff.joinToString(",")).putBoolean("searchFreeFallback", n.searchFreeFallback).putString("weatherUrl", n.weatherUrl)
            .putString("searchRests", Json.encodeToString(n.searchRests)).putString("searchLast", Json.encodeToString(n.searchLast))
            .apply()
        follow(n)
        pass = nextPass; mem = nextMem; logins = nextLogins
        _s.value = n.secrets()
    }

    private fun parseMap(s: String?): Map<String, String> =
        (s ?: "").split(",").filter { it.contains("=") }.associate { it.substringBefore("=") to it.substringAfter("=") }

    companion object {
        @Volatile private var inst: Prefs? = null
        fun get(ctx: Context): Prefs = inst ?: synchronized(this) { inst ?: Prefs(ctx.applicationContext).started().also { inst = it; app.caboose.net.Decide.memory = app.caboose.net.Decide.PrefsMemory(ctx); app.caboose.mem.MemHub.keep = it::update } }
    }
}
