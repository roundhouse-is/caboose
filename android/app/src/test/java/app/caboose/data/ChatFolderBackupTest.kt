package app.caboose.data

import android.app.Application
import android.app.KeyguardManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.ExplainChats
import app.caboose.agent.ExplainInfo
import app.caboose.agent.PastChats
import app.caboose.agent.ToolEnv
import app.caboose.folders.ChatFolder
import app.caboose.folders.Folder
import app.caboose.folders.FolderChats
import app.caboose.folders.FolderCopy
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderTool
import app.caboose.folders.HealthChats
import app.caboose.folders.HealthWords
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** A chat begun on a health folder stands behind the lock again after a restore. The rules are those of the iPhone app, in `chat-folders.json`. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChatFolderBackupTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val saved = prefs.value
    private val db = AppDb.get(ctx)
    private val folders = FolderDesk.dao(ctx)
    private val file = File(ctx.cacheDir, "chat-folders-test.cbk")
    private val chats = listOf("h", "e", "b")

    @Before fun up() = runBlocking {
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        prefs.update { it.copy(lockOn = true, backupEncrypt = false) }; AppLock.forgetOpen(); empty()
        fun folder(name: String, kind: String) = Folder(name = name, state = Folder.KEPT, createdAt = 1_000, checkedAt = 1_000, seenAt = 1_000, said = Folder.NONE, kind = kind)
        val health = folders.insert(folder("Beispiel", Folder.HEALTH)); val boiler = folders.insert(folder("Boiler", ""))
        for ((id, title) in listOf("h" to "Ferritin value", "e" to "Explain: Laborbericht", "b" to "Boiler quote")) {
            db.dao().upsert(Conversation(id, title, 1_000, 1_000)); db.dao().insert(Message(conversationId = id, role = "user", content = "What about the $title?", createdAt = 1_000))
        }
        FolderChats.mark(ctx, "h", FolderTool.card(folders.one(health)!!)); FolderChats.mark(ctx, "b", FolderTool.card(folders.one(boiler)!!))
        ExplainChats.record(ctx, "e", ExplainInfo(health, 3, "Beispiel", "Laborbericht"))
    }
    @After fun down() = runBlocking { empty(); file.delete(); AppLock.forgetOpen(); prefs.update { saved }; Unit }
    /** As a phone that has nothing yet. */
    private suspend fun empty() {
        chats.forEach { FolderChats.forget(ctx, it); ExplainChats.forget(ctx, it) }
        db.dao().clearMessages(); db.dao().clearConversations(); folders.clear()
    }
    private suspend fun found(words: String) = PastChats.def.run(buildJsonObject { put("words", words) }, ToolEnv(ctx, db, prefs, show = {}, chat = "x"))

    @Test fun theLockIsThereAgainAfterARestore() = runBlocking {
        Backup.build(ctx, PASS, file); empty()
        repeat(2) {
            val report = Backup.restore(ctx, file, PASS)
            assertEquals(setOf("h", "e"), HealthChats.shut(ctx, chats)); assertFalse(found("Ferritin").contains("Ferritin value")); assertTrue(found("Boiler").contains("Boiler quote"))
            assertEquals(3L, ExplainChats.of(ctx, "e")!!.paperId); assertEquals("Laborbericht", ExplainChats.of(ctx, "e")!!.paperName)
            assertFalse(report.notRestored.any { it.startsWith("The lock on") })
        }
    }
    @Test fun aFileThatIsNotLockedKeepsTheLockWhereTheFolderIs() = runBlocking {
        Backup.build(ctx, null, file)
        assertFalse(Backup.restore(ctx, file, null).notRestored.any { it.contains("belonged to a folder") }); assertEquals(setOf("h", "e"), HealthChats.shut(ctx, chats))
        assertEquals("the phone still knows the paper", 3L, ExplainChats.of(ctx, "e")!!.paperId)
        empty()
        val report = Backup.restore(ctx, file, null).notRestored
        assertTrue(report.contains("3 chats belonged to a folder that is not on this phone. They open like any other chat.")); assertFalse(report.any { it.contains("Your health") }); assertEquals(emptySet<String>(), HealthChats.shut(ctx, chats))
    }
    /** An Always for the calendar is the word of the person, also in a backup. Red while every restore took it back without a word. */
    @Test fun anAlwaysForTheCalendarComesBackAndAnOpenFileSaysWhatItLacks() = runBlocking {
        prefs.update { it.copy(toolPerm = mapOf("calendar_add" to "auto")) }
        Backup.build(ctx, null, file); prefs.update { it.copy(toolPerm = emptyMap()) }
        val open = Backup.restore(ctx, file, null).notRestored
        assertEquals("auto", prefs.value.toolPerm["calendar_add"])
        assertTrue(open.any { it.startsWith("Folders with their mails, bills, shopping") }); assertFalse(open.any { it.startsWith("The Always for") })
        Backup.build(ctx, PASS, file)
        assertFalse(Backup.restore(ctx, file, PASS).notRestored.any { it.startsWith("Folders with their mails") })
    }
    /** A backup from before the links, on a phone that has none. Red while the chat led to the only folder about health, which need not be the one of its paper. */
    @Test fun anOlderFileLocksAChatAndLeadsNowhereThatIsNotSure() = runBlocking {
        val health = folders.allOnce().single { it.kind == Folder.HEALTH }
        for ((paper, sure) in listOf("Allergiepass" to false, "Laborbericht" to true)) {
            val texts = listOf(Message(1, "e", "user", HealthWords.EXPLAIN_ASK, 1_000))
            val d = BackupDoc(createdAt = 1, conversations = listOf(Conversation("e", "Explain: Laborbericht", 1_000, 1_000)), messages = texts, memories = emptyList(), automations = emptyList(), servers = emptyList(),
                chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "", toolOn = emptyMap(), toolPerm = emptyMap(),
                folders = FolderCopy(listOf(health), listOf(FolderMail(folderId = health.id, account = "1", box = "", uid = 1, sender = "", subject = paper, at = 1, text = "")), emptyList()))
            chats.forEach { FolderChats.forget(ctx, it); ExplainChats.forget(ctx, it) }
            assertEquals(0, ChatFolder.restore(ctx, d))
            assertEquals(paper, setOf("e"), HealthChats.shut(ctx, chats)); assertEquals(paper, sure, ExplainChats.of(ctx, "e")!!.leads)
        }
    }
    /** Two folders about health and no paper that tells. Red while the chat opened without the lock, and again when the folder it was put under is deleted. */
    @Test fun anOlderFileWithTwoHealthFoldersStillLocksAChat() = runBlocking {
        val first = folders.allOnce().single { it.kind == Folder.HEALTH }
        val second = folders.insert(Folder(name = "Mum", state = Folder.KEPT, createdAt = 3_000, checkedAt = 3_000, seenAt = 3_000, said = Folder.NONE, kind = Folder.HEALTH))
        val texts = listOf(Message(1, "e", "user", HealthWords.EXPLAIN_ASK, 1_000))
        val d = BackupDoc(createdAt = 1, conversations = listOf(Conversation("e", "Explain: Laborbericht", 1_000, 1_000)), messages = texts, memories = emptyList(), automations = emptyList(), servers = emptyList(),
            chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "", toolOn = emptyMap(), toolPerm = emptyMap(),
            folders = FolderCopy(listOf(first, folders.one(second)!!), emptyList(), emptyList()))
        chats.forEach { FolderChats.forget(ctx, it); ExplainChats.forget(ctx, it) }
        assertEquals(0, ChatFolder.restore(ctx, d))
        assertEquals(setOf("e"), HealthChats.shut(ctx, chats)); assertFalse(ExplainChats.of(ctx, "e")!!.leads)
        // The folder that it was put under goes: the lock is for every folder about health, so it holds under the other.
        folders.drop(ExplainChats.of(ctx, "e")!!.folderId)
        assertEquals(setOf("e"), HealthChats.shut(ctx, chats))
        folders.allOnce().filter { it.kind == Folder.HEALTH }.forEach { folders.drop(it.id) }
        assertEquals(emptySet<String>(), HealthChats.shut(ctx, chats))
    }
    /** Anybody can open it. Red while a row had its mark, its paper or its place at the end. */
    @Test fun aFileThatIsNotLockedDoesNotSayWhichChatsAreAboutHealth() = runBlocking {
        val rows = ChatFolder.carried(ctx, db.dao().allConversations(), locked = false)
        assertEquals(listOf("b", "e", "h"), rows.map { it.chat }); assertTrue(rows.all { !it.health && !it.explains && it.paper == 0L })
        assertEquals(setOf("h", "e"), ChatFolder.carried(ctx, db.dao().allConversations(), locked = true).filter { it.health }.map { it.chat }.toSet())
    }
    /** A chat of a folder that was deleted opens on this phone, so it does so on the next. */
    @Test fun aDeletedFolderIsNotCarried() = runBlocking {
        folders.clear(); assertEquals(emptyList<ChatFolder>(), ChatFolder.carried(ctx, db.dao().allConversations(), locked = true))
    }

    @Test fun theReportSaysWhatFollows() {
        fun of(lockless: Int, homeless: Int) = notRestored(0, mediaIncluded = true, hasImages = false, lockless = lockless, homeless = homeless).last()
        assertEquals("1 chat belonged to a folder that is not on this phone. It opens like any other chat.", of(0, 1))
        assertEquals("The lock on 1 chat about Your health. The folder is not in this backup, or the backup does not say which one it was.", of(1, 0))
    }

    @Test fun theSharedCases() {
        val doc = Json.parseToJsonElement(javaClass.getResource("/chat-folders.json")!!.readText()).jsonObject; val json = Json { ignoreUnknownKeys = true }
        fun rows(e: JsonArray) = e.map { json.decodeFromJsonElement(ChatFolder.serializer(), it) }
        val bare = doc["bare"]!!.jsonObject
        assertEquals(rows(bare["want"]!!.jsonArray), ChatFolder.bare(rows(bare["rows"]!!.jsonArray)))
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            val there = c["there"]!!.jsonArray.map { doc[it.jsonPrimitive.content]!!.jsonObject }.map { f ->
                Folder(id = f["id"]!!.jsonPrimitive.long, name = "", state = Folder.KEPT, createdAt = f["createdAt"]!!.jsonPrimitive.long, checkedAt = 1, kind = if (f["health"]!!.jsonPrimitive.boolean) Folder.HEALTH else "")
            }
            val texts = doc["chats"]!!.jsonObject.entries.map { (id, v) -> Triple(id, v.jsonObject["title"]!!.jsonPrimitive.content, v.jsonObject["first"]!!.jsonPrimitive.content) }
            val d = BackupDoc(createdAt = 1, conversations = texts.map { Conversation(it.first, it.second, 1, 1) }, messages = texts.mapIndexed { i, t -> Message(i + 1L, t.first, "user", t.third, 1) },
                memories = emptyList(), automations = emptyList(), servers = emptyList(), chatModel = "auto", imageModel = "image", sttModel = "t", ttsModel = "s", ttsVoice = "v", theme = "system", instructions = "",
                toolOn = emptyMap(), toolPerm = emptyMap(), folders = if (c["in_file"]!!.jsonPrimitive.boolean) FolderCopy(there, emptyList(), emptyList()) else null, chatFolders = (c["sent"] as? JsonArray)?.let(::rows))
            val mails = (c["mails"] as? JsonArray).orEmpty().map { it.jsonObject }.map { FolderMail(folderId = it["folder"]!!.jsonPrimitive.long, account = "1", box = "", uid = 1, sender = "", subject = it["subject"]!!.jsonPrimitive.content, at = 1, text = "") }
            val got = ChatFolder.of(d, rows(c["held"]!!.jsonArray), there, mails); val name = c["name"]!!.jsonPrimitive.content
            assertEquals(name, c["kept"]!!.jsonObject.mapValues { it.value.jsonPrimitive.long }, got.kept.associate { it.chat to it.folder })
            assertEquals(name, (c["papers"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.long }.orEmpty(), got.kept.filter { it.paper > 0 }.associate { it.chat to it.paper })
            (c["explains"] as? JsonArray)?.let { l -> assertEquals(name, l.map { it.jsonPrimitive.content }, got.kept.filter { it.explains }.map { it.chat }) }
            assertEquals(name, (c["guess"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(), got.kept.filter { it.guess }.map { it.chat })
            assertEquals(name, c["lost"]!!.jsonPrimitive.int, got.lost)
        }
    }

    private companion object { const val PASS = "a good passphrase" }
}
