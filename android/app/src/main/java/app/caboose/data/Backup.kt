package app.caboose.data

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

enum class RestoreStage(val label: String) { Unlock("Unlock backup"), Chats("Chats"), Memories("Memories"), Automations("Automations and settings") }

/** What a restore brought back and what a backup never carries. Shown on the "Welcome back" card. */
data class RestoreReport(val chats: Int, val memories: Int, val automations: Int, val files: Int, val notRestored: List<String>) {
    fun counts() = countsLine(chats, memories, automations)
}

/**
 * What a backup cannot hold, said plainly. Keys of model servers and Android permissions never travel in a file.
 * [servers]: how many MCP servers came back with neither a key from the file nor one already on this phone.
 */
fun notRestored(servers: Int, mediaIncluded: Boolean, hasImages: Boolean, needKeys: Boolean = false, searchKey: String = ""): List<String> = buildList {
    add("Android permissions. Caboose asks for calendar, notifications and the rest the first time a tool needs them.")
    add(if (needKeys) "Keys for model servers. They are never written to a backup. Enter them in Settings." else "Keys for model servers. They are never written to a backup, so they stay as you entered them on this phone.")
    if (searchKey.isNotEmpty()) add("The key for $searchKey. Enter it in Settings, Web search. Until then the built-in search answers.")
    if (servers > 0) add("MCP server sign-ins, and keys when the backup was not encrypted. Servers without a key: $servers. If one shows SIGN IN, sign in again or enter its key.")
    if (!mediaIncluded && hasImages) add("Generated images and files. This backup was made without them.")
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

    /** Bytes of generated images and saved files on this phone, for the "include" toggle. */
    fun mediaSize(ctx: Context): Long = mediaDir(ctx).listFiles()?.sumOf { it.length() } ?: 0

    fun requireKey(encrypt: Boolean, pass: String?) {
        if (encrypt && pass.isNullOrEmpty()) throw IllegalStateException("Set a passphrase or a key first, or turn encryption off.")
    }

    /** What a backup carries: the messages of chats that exist, and the files that those and Library name. */
    internal fun carried(chats: List<Conversation>, messages: List<Message>, kept: List<StoredFile>): Pair<List<Message>, Set<String>> {
        val ids = chats.map { it.id }.toSet()
        val msgs = messages.filter { it.conversationId in ids }
        return msgs to ChatFiles.used(msgs, emptyList(), kept)
    }

    suspend fun build(ctx: Context, pass: String?): ByteArray = ChatFiles.lock.withLock {
        val s = Prefs.get(ctx).value
        requireKey(s.backupEncrypt, pass)
        _progress.value = 0
        try {
            val db = AppDb.get(ctx).dao()
            val lib = app.caboose.skills.SkillRuntime.repo(ctx).snapshot()
            val chats = db.allConversations()
            val (messages, named) = carried(chats, db.allMessages(), db.filesOnce())
            val doc = BackupDoc(
                createdAt = System.currentTimeMillis(),
                conversations = chats, messages = messages, memories = db.memoriesOnce(),
                automations = db.automationsOnce(),
                // A static bearer key travels inside an encrypted backup only. OAuth sign-ins expire, so they are never exported.
                servers = db.serversOnce().map { it.copy(token = if (pass.isNullOrEmpty()) "" else ServerSecret().open(it.token)) },
                chatModel = s.chatModel, imageModel = s.named(ModelJob.Images), sttModel = s.named(ModelJob.Stt), ttsModel = s.named(ModelJob.Tts), ttsVoice = s.ttsVoice,
                modelServers = s.serverCopies(), jobs = s.jobs.mapKeys { it.key.key },
                searchBy = s.searchBy, searchUrls = s.searchLogins.mapValues { it.value.url },
                theme = s.theme, instructions = s.instructions, toolOn = s.toolOn, toolPerm = s.toolPerm,
                files = if (s.backupMedia) db.filesOnce() else emptyList(),
                skillsIncluded = true, skills = lib.first, skillVersions = lib.second, skillFiles = lib.third,
                memSkip = app.caboose.mem.MemSyncStore.get(ctx).value.skip,
                runs = AppDb.get(ctx).runs().allOnce(),
                runTools = db.automationsOnce().mapNotNull { a -> app.caboose.surfaces.RunTools.get(ctx).of(a.id, a.prompt)?.let { a.id to it } }.toMap(),
            )
            val media = if (s.backupMedia) mediaDir(ctx).listFiles()?.filter { it.isFile && it.name in named }?.map { f -> BackupCodec.Media(f.name, f.length()) { f.readBytes() } }.orEmpty() else emptyList()
            val header = BackupCodec.headerOf(doc, media.size, media.sumOf { it.size }, s.backupMedia, !pass.isNullOrEmpty(), Build.MODEL ?: "")
            BackupCodec.pack(doc, header, media, pass) { _progress.value = it }
        } finally { _progress.value = null }
    }

    fun isSealed(bytes: ByteArray) = BackupCodec.isSealed(bytes)
    fun header(bytes: ByteArray): BackupHeader? = BackupCodec.parseHeader(bytes)

    suspend fun restore(ctx: Context, bytes: ByteArray, pass: String?, onStage: (RestoreStage) -> Unit = {}): RestoreReport = ChatFiles.lock.withLock {
        onStage(RestoreStage.Unlock)
        val opened = BackupCodec.open(bytes, pass)
        val d = opened.doc
        val dao = AppDb.get(ctx).dao()
        val tokens = dao.serversOnce().associate { it.url to it.token }
        onStage(RestoreStage.Chats)
        // Before the chats, so a sync that runs meanwhile already knows which to leave alone.
        app.caboose.mem.MemSyncStore.get(ctx).update { it.copy(skip = it.skip + d.memSkip) }
        dao.clearMessages(); dao.clearConversations(); dao.clearFiles()
        d.conversations.forEach { dao.upsert(it) }
        dao.insertAll(d.messages)
        val dir = mediaDir(ctx).apply { mkdirs() }
        opened.media.forEach { (n, b) -> File(dir, n).writeBytes(b) }
        d.files.forEach { dao.insert(it) }
        onStage(RestoreStage.Memories)
        dao.clearMemories()
        d.memories.forEach { dao.insert(it) }
        if (d.skillsIncluded) app.caboose.skills.SkillRuntime.repo(ctx).replaceAll(d.skills, d.skillVersions, d.skillFiles)
        onStage(RestoreStage.Automations)
        dao.clearAutomations(); dao.clearServers()
        d.automations.forEach { dao.insert(it); app.caboose.surfaces.RunTools.get(ctx).set(it.id, it.prompt, d.runTools[it.id]) }
        AppDb.get(ctx).runs().insertAll(RunHistory.restored(d))
        d.servers.forEach { dao.insert(it.copy(token = ServerSecret().seal(it.token.ifBlank { tokens[it.url].orEmpty() }))) }
        Prefs.get(ctx).update {
            it.withServersFrom(d).copy(ttsVoice = d.ttsVoice,
                theme = d.theme, instructions = d.instructions, toolOn = d.toolOn, toolPerm = d.toolPerm,
                searchBy = d.searchBy ?: it.searchBy, searchLogins = SearchLogin.restored(d.searchUrls, it.searchLogins))
        }
        val hdr = BackupCodec.parseHeader(bytes)
        RestoreReport(d.conversations.size, d.memories.size, d.automations.size, opened.media.size,
            notRestored(d.servers.count { it.token.isBlank() && tokens[it.url].isNullOrEmpty() }, hdr?.mediaIncluded ?: opened.media.isNotEmpty(), d.messages.any { it.kind == "image" }, needKeys = Prefs.get(ctx).value.servers.any { it.needsKey },
                searchKey = Prefs.get(ctx).value.let { s -> s.searchKind.takeIf { it.needsKey && s.searchLogin(it).key.isEmpty() }?.label.orEmpty() }))
    }

    /** Writes into the user's chosen folder (any document provider, a cloud drive's included). Keeps the newest three. */
    fun writeToFolder(ctx: Context, treeUri: Uri, bytes: ByteArray): String {
        val dir = DocumentFile.fromTreeUri(ctx, treeUri) ?: throw IllegalStateException("The backup folder is not available.")
        if (!dir.canWrite()) throw IllegalStateException("Caboose can no longer write to that folder. Choose it again.")
        val name = "caboose-" + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) + ".cbk"
        val f = dir.createFile("application/octet-stream", name) ?: throw IllegalStateException("Could not create the backup file.")
        ctx.contentResolver.openOutputStream(f.uri)!!.use { it.write(bytes) }
        dir.listFiles().filter { it.name?.startsWith("caboose-") == true && it.name?.endsWith(".cbk") == true }
            .sortedByDescending { it.name }.drop(3).forEach { it.delete() }
        val counts = runCatching { BackupCodec.parseHeader(bytes)?.counts() }.getOrNull().orEmpty()
        Prefs.get(ctx).update { it.copy(lastBackupSize = bytes.size.toLong(), lastBackupCounts = counts) }
        return name
    }

    fun readFile(ctx: Context, uri: Uri): ByteArray = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
}
