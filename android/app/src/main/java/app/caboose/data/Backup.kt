package app.caboose.data

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import app.caboose.agent.Tiles
import app.caboose.documents.DocKeep
import app.caboose.documents.DocPictures
import app.caboose.surfaces.RunTools
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

enum class RestoreStage(val label: String) { Unlock("Unlock backup"), Chats("Chats"), Memories("Memories"), Automations("Timetable and settings") }

/** What a restore brought back and what a backup never carries. Shown on the "Welcome back" card. */
data class RestoreReport(val chats: Int, val memories: Int, val automations: Int, val files: Int, val notRestored: List<String>, val documents: Int = 0) {
    fun counts() = countsLine(chats, memories, automations, documents)
}

/**
 * What a backup cannot hold, said plainly. Keys of model servers and Android permissions never travel in a file.
 * [servers]: how many MCP servers came back with neither a key from the file nor one already on this phone.
 * [lockless]: how many chats stood under the lock and came without their folder. [homeless]: the same of a backup without a password, for every
 * folder, since such a file does not say which chats were locked.
 * [open]: the backup was made without a passphrase. [calendarAsks]: an "Always" for the calendar is so old that it is asked again.
 */
fun notRestored(servers: Int, mediaIncluded: Boolean, hasImages: Boolean, needKeys: Boolean = false, searchKey: String = "", asked: Boolean = false, lockless: Int = 0, homeless: Int = 0, open: Boolean = false, calendarAsks: Boolean = false): List<String> = buildList {
    add("Android permissions. Caboose asks for calendar, notifications and the rest the first time a tool needs them.")
    add(if (asked) "Keys for model servers. They are never written to a backup. The next page asks for the one your chats need." else if (needKeys) "Keys for model servers. They are never written to a backup. Enter them in Settings." else "Keys for model servers. They are never written to a backup, so they stay as you entered them on this phone.")
    if (searchKey.isNotEmpty()) add("The key for $searchKey. Enter it in Settings, Web search. Until then the built-in search answers.")
    if (servers > 0) add("The sign-in to ${plural(servers, "service")} in Tools. If one shows SIGN IN, sign in again or enter its key.")
    if (lockless > 0) add("The lock on ${plural(lockless, "chat")} about ${app.caboose.folders.HealthWords.TITLE}. The folder is not in this backup, or the backup does not say which one it was.")
    if (homeless > 0) add("${plural(homeless, "chat")} belonged to a folder that is not on this phone. ${if (homeless == 1) "It opens" else "They open"} like any other chat.")
    if (open) add("${BackupSay.OPEN} A backup without a passphrase leaves them out. What this phone has of them stays.")
    if (calendarAsks) add("The Always for adding to your calendar. It is from before Caboose wrote there by itself, so it asks once more.")
    if (!mediaIncluded && hasImages) add("Pictures and files. This backup was made without them.")
}

object BackupSay {
    /** What only a locked backup holds. */
    const val OPEN = "Folders with their mails, bills, shopping, parcels, private notes about people and places that are not for you."
}

/** Seconds-free schedule: how many days between automatic backups. */
fun backupPeriodDays(freq: String): Long = when (freq) { "weekly" -> 7L; "monthly" -> 30L; else -> 1L }

/**
 * One file: a header with counts, then a zip of backup.json and media/, sealed with AES-GCM under a key derived from a
 * passphrase or a generated 64-character key. The keys of model servers, the backup passphrase and OAuth sign-ins are never included; a static MCP bearer key is included only when the backup is encrypted.
 * The file format lives in [BackupCodec].
 */
object Backup {
    private val _progress = MutableStateFlow<Int?>(null)
    /** 0..100 while a backup is being built or saved, null otherwise. */
    val progress: StateFlow<Int?> = _progress

    private fun mediaDir(ctx: Context) = File(ctx.filesDir, "media")

    private fun keptIds(c: app.caboose.folders.FolderCopy): Set<Long> = c.folders.map { it.id }.toSet()

    /** Bytes of generated images and saved files on this phone, for the "include" toggle. */
    suspend fun mediaSize(ctx: Context): Long {
        val papers = app.caboose.folders.FolderFiles.saved(ctx, AppDb.get(ctx).folders().copy().files).values
        val paperNames = papers.map { it.name }.toSet()
        return (mediaDir(ctx).listFiles()?.filter { it.isFile && it.name !in paperNames }?.sumOf { it.length() } ?: 0) + papers.sumOf { it.length() }
    }

    fun requireKey(encrypt: Boolean, pass: String?) {
        if (encrypt && pass.isNullOrEmpty()) throw BackupFault("Set a passphrase or a key first, or turn the lock off.")
    }

    /** The settings to make a backup with. A passphrase that is there and did not open is tried once more, and stops the backup if it still does not. */
    fun ready(prefs: Prefs): Settings {
        prefs.reopen()
        return prefs.value.also { s ->
            if (s.backupEncrypt) s.passWords()?.let { throw BackupFault(it, passing = s.passShut == Opened.NotNow) }
            // Their addresses are in the file.
            if (s.searchShut == Opened.NotNow) throw BackupFault(s.searchWords().orEmpty(), passing = true)
            requireKey(s.backupEncrypt, s.backupPass)
        }
    }

    /** The key of a service for the file. One that did not open now stops the backup, because a backup without it would look whole. */
    internal fun carriedKey(stored: String, secret: ServerSecret = ServerSecret()): String = when (val o = secret.read(stored)) {
        is Opened.Text -> o.plain
        Opened.NotNow -> throw BackupFault(o.words("key of a service", "").orEmpty(), passing = true)
        Opened.Gone -> ""
    }

    /** What a backup carries: the messages of chats that exist, without the cards of Your people, which hold notes and numbers of a folder, and the files that those and Library name. */
    internal fun carried(chats: List<Conversation>, messages: List<Message>, kept: List<StoredFile>): Pair<List<Message>, Set<String>> {
        val ids = chats.map { it.id }.toSet()
        val msgs = messages.filter { it.conversationId in ids && it.kind != app.caboose.messages.MessageDraftNote.KIND && app.caboose.folders.PeopleCard.of(it.content) == null }.map(SavedSteps::tidy)
        return msgs to ChatFiles.used(msgs, emptyList(), kept)
    }

    /** Writes a backup of the phone as it is now to [to]. A half-written file is not left behind. */
    suspend fun build(ctx: Context, pass: String?, to: File): BackupHeader = ChatFiles.lock.withLock {
        val s = Prefs.get(ctx).value.withoutComputers()
        requireKey(s.backupEncrypt, pass)
        _progress.value = 0
        try {
            val db = AppDb.get(ctx).dao()
            // A file may stay behind. Then the word on it goes with what is left of its paper.
            app.caboose.folders.PrivatePapers.settle(ctx)
            val lib = app.caboose.skills.SkillRuntime.repo(ctx).snapshot()
            val everything = db.allMessages(); val (secret, chats) = db.allConversations().partition { app.caboose.folders.PrivateNotes.of(it) > 0 }
            val (messages, files) = carried(chats, everything, db.filesOnce())
            val papersOf = AppDb.get(ctx).documents(); val drafts = papersOf.allOnce(); val versions = papersOf.allVersions()
            val (documents, texts) = DocKeep.belonging(chats, drafts, versions)
            // Without a passphrase the file has nothing of the private notes, and does not say that there are any.
            val private = if (pass.isNullOrEmpty()) null else app.caboose.folders.PrivateNotes.copy(ctx, secret, everything, drafts, versions)
            val named = files + private?.messages.orEmpty().let { ChatFiles.used(it, emptyList(), emptyList()) } + (texts + private?.versions.orEmpty()).flatMap { DocPictures.used(it.text) }
            val doc = BackupDoc(
                createdAt = System.currentTimeMillis(),
                conversations = chats, messages = messages, memories = app.caboose.agent.Insights.carried(db.memoriesOnce(), locked = !pass.isNullOrEmpty()),
                automations = db.automationsOnce(),
                // A static bearer key travels inside an encrypted backup only. OAuth sign-ins expire, so they are never exported.
                servers = db.serversOnce().map { it.copy(token = if (pass.isNullOrEmpty()) "" else carriedKey(it.token)) },
                chatModel = s.named(ModelJob.Chat), imageModel = s.named(ModelJob.Images), sttModel = s.named(ModelJob.Stt), ttsModel = s.named(ModelJob.Tts), ttsVoice = s.ttsVoice, ttsSpeed = s.ttsSpeed, phoneSpeaks = s.phoneSpeaks,
                modelServers = s.serverCopies(), jobs = s.jobs.mapKeys { it.key.key },
                searchBy = s.searchBy, searchUrls = s.searchLogins.mapValues { it.value.url }, searchOff = s.searchOff,
                theme = s.theme, instructions = s.instructions, language = s.language, toolOn = s.toolOn, toolPerm = s.toolPerm,
                files = if (s.backupMedia) db.filesOnce() else emptyList(),
                skillsIncluded = true, skills = lib.first, skillVersions = lib.second, skillFiles = lib.third,
                memSkip = app.caboose.mem.MemSyncStore.get(ctx).value.skip - secret.map { it.id }.toSet(),
                runs = AppDb.get(ctx).runs().allOnce(), reminders = AppDb.get(ctx).reminders().allOnce(),
                runTools = db.automationsOnce().mapNotNull { a -> RunTools.get(ctx).of(a.id, a.prompt)?.let { a.id to it } }.toMap(), runToolsForHelpers = true,
                documents = documents, documentVersions = texts,
                bills = if (pass.isNullOrEmpty()) null else AppDb.get(ctx).bills().allOnce(),
                folders = if (pass.isNullOrEmpty()) null else AppDb.get(ctx).folders().copy(),
                shop = if (pass.isNullOrEmpty()) null else AppDb.get(ctx).shop().copy(keptIds(AppDb.get(ctx).folders().copy())),
                parcels = if (pass.isNullOrEmpty()) null else app.caboose.parcel.ParcelDesk.copy(ctx),
                suggestionsOn = s.suggestionsOn,
                aboutOff = s.aboutOff, aboutCount = s.aboutCount, aboutGone = s.aboutGone,
                suggestionLedger = s.suggestionLedger,
                notSuggested = if (pass.isNullOrEmpty()) null else AppDb.get(ctx).notSuggested().once(),
                chatFolders = app.caboose.folders.ChatFolder.carried(ctx, chats, locked = !pass.isNullOrEmpty()),
                privatePapers = app.caboose.folders.PrivatePapers.all(ctx),
                privateNotes = private,
                watches = if (pass.isNullOrEmpty()) null else AppDb.get(ctx).watches().copy(),
            )
            // The papers that the person put into folders exist nowhere else.
            val papers = doc.folders?.takeIf { s.backupMedia }?.let { app.caboose.folders.FolderFiles.saved(ctx, it.files) }.orEmpty().map { (n, f) -> BackupCodec.Media(n, f.length()) { f.inputStream() } }
            val media = if (s.backupMedia) mediaDir(ctx).listFiles()?.filter { it.isFile && it.name in named }?.map { f -> BackupCodec.Media(f.name, f.length()) { f.inputStream() } }.orEmpty() + papers else emptyList()
            val header = BackupCodec.headerOf(doc, media.size, media.sumOf { it.size }, s.backupMedia, !pass.isNullOrEmpty(), Build.MODEL ?: "")
            to.parentFile?.mkdirs()
            to.outputStream().buffered().use { BackupCodec.pack(doc, header, media, pass, it) { p -> _progress.value = p } }
            header
        } catch (e: Throwable) {
            to.delete()
            throw if (noSpace(e)) IllegalStateException("This phone has too little free space to make the backup.", e) else e
        } finally { _progress.value = null }
    }

    /** [path] in the folder of this phone. A file from another phone, another profile or an iPhone has another folder in front, see [media] for the names that came. */
    internal fun here(path: String, dir: String, media: Set<String>): String = path.substringAfterLast('/').let { if (path.startsWith("/") && it in media) "$dir/$it" else path }
    internal fun here(m: Message, dir: String, media: Set<String>): Message = m.copy(mediaPath = m.mediaPath?.let { here(it, dir, media) },
        tiles = m.tiles?.let { t -> Tiles.decode(t).takeIf { it.isNotEmpty() }?.let { all -> Tiles.encode(all.map { it.copy(path = here(it.path, dir, media)) }) } ?: t })

    suspend fun restore(ctx: Context, file: File, pass: String?, onStage: (RestoreStage) -> Unit = {}): RestoreReport = ChatFiles.lock.withLock {
        onStage(RestoreStage.Unlock)
        // Opened to the end before anything on the phone is cleared.
        val staged = File(ctx.cacheDir, "restore-media")
        val opened = BackupCodec.open(file, pass, staged)
        val d = opened.doc
        val dao = AppDb.get(ctx).dao()
        // "Always" for the calendar counts in a file that a version made which writes there by itself.
        val old = d.chatFolders == null; val perms = if (old) app.caboose.calendar.CalendarAdd.askAgain(d.toolPerm) else d.toolPerm
        val tokens = dao.serversOnce().associate { it.url to it.token }
        // Sealed before anything is cleared: a Keystore that takes nothing now stops here, and nothing is lost.
        val services = d.servers.map { it.copy(token = ServerSecret().seal(it.token.ifBlank { tokens[it.url].orEmpty() })) }
        onStage(RestoreStage.Chats)
        // Before the files, so that none of them is shown without its lock. With those of the phone, as a file without folders leaves its papers here.
        d.privatePapers?.let { app.caboose.folders.PrivatePapers.merge(ctx, it) }
        // Before the chats, so a sync that runs meanwhile already knows which to leave alone.
        app.caboose.mem.MemSyncStore.get(ctx).update { it.copy(skip = it.skip + d.memSkip) }
        // Before the chats too, so that none of them stands in a list without its lock.
        val lost = app.caboose.folders.ChatFolder.restore(ctx, d)
        val secret = d.folders?.let { f -> d.privateNotes?.of(f) }; secret?.mark(ctx, d.folders)
        dao.clearMessages(); dao.clearConversations(); dao.clearFiles()
        (d.homed() + secret?.chats.orEmpty()).forEach { dao.upsert(it) }
        val dir = mediaDir(ctx).apply { mkdirs() }; val came = opened.media.toSet()
        // A backup of an earlier version may hold more than is kept now.
        dao.insertAll((d.messages + secret?.messages.orEmpty()).map { SavedSteps.tidy(here(it, dir.path, came)) })
        val papers = AppDb.get(ctx).documents(); val (documents, texts) = DocKeep.belonging(d.conversations + secret?.chats.orEmpty(), d.documents + secret?.documents.orEmpty(), d.documentVersions + secret?.versions.orEmpty())
        // Those of the chats that are replaced go also when the file is from before there were documents.
        papers.clear(); documents.forEach { papers.insert(it) }; texts.forEach { papers.insert(it) }
        if (documents.isEmpty()) app.caboose.documents.Reports.adopt(AppDb.get(ctx))
        opened.media.forEach { n -> File(staged, n).let { f -> if (!f.renameTo(File(dir, n))) f.copyTo(File(dir, n), overwrite = true) } }
        staged.deleteRecursively()
        d.files.forEach { dao.insert(it.copy(path = here(it.path, dir.path, came))) }
        onStage(RestoreStage.Memories)
        val before = dao.memoriesOnce(); dao.clearMemories()
        d.memories.forEach { dao.insert(it) }
        d.bills?.let { l -> AppDb.get(ctx).bills().let { b -> b.clear(); l.forEach { b.insert(it) } } }
        d.folders?.let { app.caboose.folders.FolderDesk.replace(ctx, it) } ?: app.caboose.folders.FolderDesk.repack(ctx, before)
        secret?.let { AppDb.get(ctx).folders().insertPrivate(it.notes) }
        d.shop?.let { app.caboose.shop.ShopDesk.replace(ctx, it); runCatching { app.caboose.shop.GiftDesk.settle(ctx) } }
        d.parcels?.let { app.caboose.parcel.ParcelDesk.replace(ctx, it) }
        d.watches?.let { app.caboose.watch.WatchDesk.replace(ctx, it) }
        d.notSuggested?.let { AppDb.get(ctx).notSuggested().replace(it) }
        if (d.skillsIncluded) app.caboose.skills.SkillRuntime.repo(ctx).replaceAll(d.skills, d.skillVersions, d.skillFiles)
        onStage(RestoreStage.Automations)
        dao.clearAutomations(); dao.clearServers()
        d.automations.forEach { dao.insert(it); RunTools.get(ctx).set(it.id, it.prompt, d.runTools[it.id]?.let { t -> if (d.runToolsForHelpers) t else RunTools.before(t) }) }
        AppDb.get(ctx).runs().insertAll(RunHistory.restored(d))
        app.caboose.remind.Reminders.replace(ctx, d.reminders)
        services.forEach { dao.insert(it) }
        val floor = AppDb.get(ctx).dao().lastMessageId().first() ?: 0L
        Prefs.get(ctx).update {
            it.withServersFrom(d).copy(ttsVoice = d.ttsVoice, ttsSpeed = d.ttsSpeed ?: it.ttsSpeed, phoneSpeaks = d.phoneSpeaks ?: it.phoneSpeaks,
                seenFloor = maxOf(it.seenFloor, floor),
                theme = d.theme, instructions = d.instructions, language = d.language, toolOn = d.toolOn, toolPerm = perms,
                searchBy = d.searchBy ?: it.searchBy, searchLogins = SearchLogin.restored(d.searchUrls, it.searchLogins, it.searchShut), searchOff = d.searchOff,
                suggestionsOn = d.suggestionsOn ?: it.suggestionsOn, aboutOff = d.aboutOff ?: it.aboutOff, aboutCount = d.aboutCount ?: it.aboutCount, aboutGone = d.aboutGone ?: it.aboutGone, suggestionLedger = d.suggestionLedger ?: it.suggestionLedger,
                restored = !it.onboarded, fromBackup = true)
        }
        val hdr = BackupCodec.parseHeader(file); val bare = d.folders == null && d.chatFolders != null
        RestoreReport(d.conversations.size, d.memories.size, d.automations.size, opened.media.size,
            notRestored(d.servers.count { it.token.isBlank() && tokens[it.url].isNullOrEmpty() }, hdr?.mediaIncluded ?: opened.media.isNotEmpty(), d.messages.any { it.kind == "image" }, needKeys = Prefs.get(ctx).value.servers.any { it.needsKey },
                searchKey = Prefs.get(ctx).value.let { s -> s.searchKind.takeIf { it.needsKey && s.searchLogin(it).key.isEmpty() && s.searchShut != Opened.NotNow }?.label.orEmpty() }, asked = Prefs.get(ctx).value.let { it.restored && !it.asked.ready },
                lockless = if (bare) 0 else lost, homeless = if (bare) lost else 0, open = d.folders == null && !old, calendarAsks = perms != d.toolPerm), documents.size)
    }

    /** Makes a backup and writes it into the user's chosen folder (any document provider, a cloud drive's included). Keeps the newest three. */
    suspend fun toFolder(ctx: Context): Saved {
        val s = ready(Prefs.get(ctx))
        val file = File(ctx.noBackupFilesDir, "backup/folder.cbk")
        try {
            val header = build(ctx, if (s.backupEncrypt) s.backupPass else null, file)
            return Saved(writeToFolder(ctx, Uri.parse(s.backupUri), file), file.length(), header.counts()).also { saved(ctx, it, "") }
        } finally { file.delete() }
    }

    data class Saved(val name: String, val size: Long, val counts: String)

    /** Notes the last backup. [to]: blank for the folder, or the name of the place. [at]: the time of what is in it, which a slow upload can be far behind. */
    fun saved(ctx: Context, b: Saved, to: String, at: Long = System.currentTimeMillis()) = Prefs.get(ctx).update { it.copy(lastBackup = at, lastBackupSize = b.size, lastBackupCounts = b.counts, lastBackupTo = to, backupFailedAt = 0, backupFault = "") }

    /** An automatic backup failed for good. The day of the first one stays until a backup works. */
    fun failed(ctx: Context, why: String) = Prefs.get(ctx).update { it.copy(backupFailedAt = if (it.backupFailedAt > 0) it.backupFailedAt else System.currentTimeMillis(), backupFault = why) }

    fun name(at: Long) = "caboose-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(at)) + ".cbk"

    private fun writeToFolder(ctx: Context, treeUri: Uri, file: File): String {
        val dir = DocumentFile.fromTreeUri(ctx, treeUri) ?: throw BackupFault("The backup folder is not available.")
        if (!dir.canWrite()) throw BackupFault("Caboose can no longer write to that folder. Choose it again.")
        val name = name(System.currentTimeMillis())
        val f = dir.createFile("application/octet-stream", name) ?: throw BackupFault("Could not create the backup file.")
        ctx.contentResolver.openOutputStream(f.uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        val memo = ctx.getSharedPreferences("backup_folder", Context.MODE_PRIVATE)
        val mine = memo.getStringSet("mine", null).orEmpty() + (f.name ?: name)
        val there = dir.listFiles().filter { it.name != null }
        val old = BackupPlan.old(there.map { it.name!! }, mine, KEEP).toSet()
        there.filter { it.name in old }.forEach { it.delete() }
        memo.edit().putStringSet("mine", mine - old).apply()
        return name
    }

    /** How many backups stay in the folder, or in Google Drive for each phone. */
    const val KEEP = 3

    /** The one place a file to restore waits in. It is in the cache, so one that was left behind goes by itself. */
    fun incoming(ctx: Context) = File(ctx.cacheDir, "restore.cbk")

    fun readFile(ctx: Context, uri: Uri): File = incoming(ctx).also { f -> ctx.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } } }
}
