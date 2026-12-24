package app.caboose.data

import app.caboose.MockWebServer
import app.caboose.agent.ServerTools
import app.caboose.connections.ConnRules
import app.caboose.connections.ConnState
import app.caboose.connections.SearchStatusKind
import app.caboose.agent.SearchKind
import app.caboose.drive.DriveAccount
import app.caboose.drive.DriveException
import app.caboose.drive.DriveFault
import app.caboose.drive.DriveHosts
import app.caboose.drive.DriveStore
import app.caboose.drive.DriveTokens
import app.caboose.drive.trouble
import app.caboose.mail.MailAccount
import app.caboose.mail.MailAccounts
import app.caboose.mail.MapKv
import app.caboose.mail.PlainBox
import app.caboose.mem.MemException
import app.caboose.mem.MemHub
import app.caboose.messages.ChatKeep
import app.caboose.messages.ChatVault
import app.caboose.messages.Contact
import app.caboose.messages.MsgApp
import app.caboose.messages.NoteLine
import app.caboose.messages.RangeKind
import app.caboose.net.ChatGptAccount
import app.caboose.net.ChatGptAccounts
import app.caboose.net.KagiController
import app.caboose.net.KagiSession
import app.caboose.net.KagiStore
import app.caboose.net.McpAuth
import app.caboose.net.McpClient
import app.caboose.net.McpState
import app.caboose.net.OAuthEngine
import app.caboose.net.Rh
import app.caboose.ui.Link
import app.caboose.ui.ServerLogic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

/** A Keystore that can be out of order. [fault]: what it says then, null while it works. */
class MoodyBox(var fault: Opened? = null) : SecretBox {
    private val plain = PlainBox()
    override fun seal(plain: String) = if (plain.isEmpty()) "" else this.plain.seal(plain)
    override fun open(sealed: String) = (read(sealed) as? Opened.Text)?.plain.orEmpty()
    override fun read(sealed: String) = fault ?: Opened.Text(plain.open(sealed))
}

class KeptSecretsTest {
    private val sp = FakePrefs()
    private val logins = mapOf("brave" to SearchLogin(key = "brave-key"), "searxng" to SearchLogin("https://search.example.org", "own-key"))
    private val box = MoodyBox()
    private fun start() = Prefs(sp, box)

    init { start().update { it.at("https://models.example.net", "sk-main").copy(backupPass = "correct horse", memOn = true, memUrl = "https://mem.example.net", memKey = "nmem_key", searchLogins = logins) } }

    private fun allThere(s: Settings) { assertEquals("sk-main", s.key); assertEquals("correct horse", s.backupPass); assertEquals("nmem_key", s.memKey); assertEquals(logins, s.searchLogins) }
    private fun words(why: Opened, s: String?) = assertTrue("$why: $s", s.orEmpty().contains(if (why == Opened.NotNow) "Nothing is lost" else "can no longer open"))

    /** The fault of issue 164: one bad moment of the Keystore, then any switch, and the keys were gone at the next start. */
    @Test fun secretsThatDidNotOpenOnceAreThereAtTheNextStart() {
        for (why in listOf(Opened.NotNow, Opened.Gone)) {
            box.fault = why
            val p = start(); assertEquals("", p.value.memKey)
            p.update { it.copy(theme = "dark") }; p.update { it.copy(theme = "light") }
            box.fault = null
            allThere(start().value)
        }
    }

    @Test fun aSecretThatDidNotChangeIsNotSealedAgain() {
        val before = listOf("backupPass", "memKey", "searchLogins").map { sp.disk[it] }
        start().update { it.copy(theme = "dark") }
        assertEquals(before, listOf("backupPass", "memKey", "searchLogins").map { sp.disk[it] })
    }

    /** No new start is needed: the next look finds them, and so does the next change of a setting. */
    @Test fun theyComeBackWhileTheAppRuns() {
        box.fault = Opened.NotNow
        val a = start(); val b = start()
        assertTrue(a.value.main.needsKey)
        box.fault = null
        a.reopen(); allThere(a.value); assertNull(a.value.memShut); assertFalse(a.value.main.needsKey)
        b.update { it.copy(theme = "dark") }; allThere(b.value)
    }

    @Test fun whatThePersonChangesWins() {
        for (why in listOf(Opened.NotNow, Opened.Gone)) {
            box.fault = why
            val p = start()
            p.update { it.at("https://models.example.net", "sk-new").copy(backupPass = "new pass", memKey = "nmem_new", searchLogins = it.searchLogins + ("brave" to SearchLogin(key = "brave-new"))) }
            assertEquals("new pass", p.value.backupPass); assertNull(p.value.passShut)
            box.fault = null
            val s = start().value
            assertEquals("sk-new", s.key); assertEquals("new pass", s.backupPass); assertEquals("nmem_new", s.memKey); assertEquals("brave-new", s.searchLogins["brave"]?.key)
            // The other service was not touched, so its key is still there when it opens again.
            assertEquals(if (why == Opened.NotNow) "own-key" else null, s.searchLogins["searxng"]?.key)
            start().update { it.copy(backupPass = "correct horse", memKey = "nmem_key", searchLogins = logins) }
        }
    }

    @Test fun aServiceThatWasRemovedStaysRemoved() {
        box.fault = Opened.NotNow
        val p = start()
        p.update { it.withoutSearch("brave") }
        box.fault = null
        assertEquals(logins - "brave", start().value.searchLogins)
        start().update { it.withoutSearch("searxng") }
        assertEquals(emptyMap<String, SearchLogin>(), start().value.searchLogins)
        assertEquals("", sp.disk["searchLogins"])
    }

    @Test fun aRestoreTakesNoKeyAway() {
        box.fault = Opened.NotNow
        val p = start()
        p.update { it.copy(searchLogins = SearchLogin.restored(mapOf("brave" to "", "searxng" to "https://search.example.org", "kagi" to ""), it.searchLogins, it.searchShut)) }
        box.fault = null
        assertEquals(logins, start().value.searchLogins)
    }

    @Test fun aBackupWaitsForWhatDoesNotOpenAndNeverLeavesItOut() {
        box.fault = Opened.NotNow
        val p = start().also { it.update { s -> s.copy(backupUri = "content://folder", lastBackup = 1) } }
        val e = assertThrows(BackupFault::class.java) { Backup.ready(p) }
        assertTrue(e.passing); words(Opened.NotNow, e.message)
        assertFalse(BackupPlan.needsKey(p.value)); words(Opened.NotNow, BackupPlan.trouble(p.value)); assertEquals("Not working", BackupPlan.state(p.value))
        // Without the lock the passphrase does not count, but the addresses of the search services are in the file.
        assertThrows(BackupFault::class.java) { Backup.ready(p.also { it.update { s -> s.copy(backupEncrypt = false) } }) }
        p.update { it.copy(backupEncrypt = true) }
        box.fault = null
        assertEquals("correct horse", Backup.ready(p).backupPass)

        box.fault = Opened.Gone
        val q = start()
        val g = assertThrows(BackupFault::class.java) { Backup.ready(q) }
        assertFalse(g.passing); words(Opened.Gone, g.message); assertTrue(BackupPlan.needsKey(q.value)); assertEquals("Needs a passphrase", BackupPlan.state(q.value))

        val secret = ServerSecret(box.also { it.fault = null }); val sealed = secret.seal("service-key")
        assertEquals("service-key", Backup.carriedKey(sealed, secret)); assertEquals("plain", Backup.carriedKey("plain", secret))
        box.fault = Opened.NotNow; assertTrue(assertThrows(BackupFault::class.java) { Backup.carriedKey(sealed, secret) }.passing)
        box.fault = Opened.Gone; assertEquals("", Backup.carriedKey(sealed, secret))
    }

    @Test fun memIsNotAskedWithoutItsKey() = runBlocking {
        MockWebServer().let { srv ->
            srv.start()
            try {
                start().update { it.copy(memUrl = srv.url("/").toString()) }
                for ((why, kind) in listOf(Opened.NotNow to MemException.Kind.Unreachable, Opened.Gone to MemException.Kind.KeyRefused)) {
                    box.fault = why
                    val e = runCatching { MemHub.client(start().value).check() }.exceptionOrNull() as MemException
                    assertEquals(kind, e.kind); words(why, e.message)
                }
                assertEquals(0, srv.requestCount)
            } finally { srv.shutdown() }
        }
    }

    @Test fun theOverviewSaysWhatIsWrong() {
        for ((why, state) in listOf(Opened.NotNow to ConnState.NotWorking, Opened.Gone to ConnState.NeedsYou)) {
            box.fault = why
            val s = start().value
            val rows = listOf(ConnRules.searchRow(SearchKind.Brave, hasKey = false, SearchStatusKind.Ok, shut = s.searchShut, shutLine = s.searchWords().orEmpty()),
                ConnRules.memoryRow(hasUrl = true, memOn = true, app.caboose.mem.MemStatus.KeyRefused, shut = s.memShut, shutLine = s.memWords().orEmpty()))
            rows.forEach { assertEquals(state, it.state); words(why, it.line); assertEquals(if (why == Opened.Gone) "Fix the key" else null, it.action) }
        }
    }

    @Test fun aServiceKeepsItsKeyAndItsSignIn() = runBlocking {
        val secret = ServerSecret(box); val sealed = secret.seal("service-key")
        var said: Throwable? = null
        val tools = ServerTools({ McpClient(it.url, secret.need(it.token)) }, { _, e -> said = e })
        for (why in listOf(Opened.NotNow, Opened.Gone)) {
            box.fault = why
            runCatching { tools.list(McpServer(id = 1, name = "notes", url = "http://localhost:1/mcp", token = sealed)) }
            words(why, said?.message)
        }
        box.fault = null; assertEquals("service-key", secret.open(sealed))

        val url = "https://notes.example.net/mcp"; val file = FakePrefs()
        fun auth() = McpAuth(SealedTokenStore(file, box), OAuthEngine(OkHttpClient()), {}, { 1_000 })
        val k = auth().key(url)
        SealedTokenStore(file, box).put(k, OAuthRecord(url, url, "https://id.example.net", "", "", "client", accessToken = "t1", refreshToken = "r1"))
        val before = file.disk
        box.fault = Opened.NotNow
        val a = auth()
        assertEquals(McpState.Failed, a.states.value[k]?.state); words(Opened.NotNow, a.states.value[k]?.detail)
        assertTrue("signing out stays possible", a.signedIn(url)); assertTrue(a.lost.value.isEmpty())
        val e = runCatching { a.bearer(url).token() }.exceptionOrNull() as app.caboose.net.RhException
        assertEquals("not a sign-in that ended", 0, e.code); words(Opened.NotNow, e.message)
        a.dismiss(url)
        box.fault = null
        assertEquals("t1", a.bearer(url).token()); assertEquals(before, file.disk)
        box.fault = Opened.Gone
        assertEquals(McpState.NeedsSignIn, auth().states.value[k]?.state); words(Opened.Gone, auth().states.value[k]?.detail)
    }

    @Test fun googleDriveIsNotSignedOut() = runBlocking {
        val kv = MapKv()
        DriveStore(kv, box).put(DriveAccount("ada@example.org", "c", "t1", "r1", Long.MAX_VALUE, "s"))
        for ((why, fault) in listOf(Opened.NotNow to DriveFault.Busy, Opened.Gone to DriveFault.SignIn)) {
            box.fault = why
            val store = DriveStore(kv, box)
            words(why, store.view.value?.ended); assertEquals(if (why == Opened.NotNow) "Not working" else "Sign in again", store.view.value.trouble())
            val e = runCatching { DriveTokens(store, OkHttpClient(), DriveHosts("", "", "", ""), { 1 }).get() }.exceptionOrNull() as DriveException
            assertEquals(fault, e.fault); words(why, e.message)
            box.fault = null
            store.reopen(); assertEquals("ada@example.org", store.view.value?.email); assertEquals("", store.view.value?.ended); assertNull(store.view.value.trouble())
            assertEquals("t1", DriveTokens(store, OkHttpClient(), DriveHosts("", "", "", ""), { 1 }).get())
        }
    }

    /** The Keystore needs a moment. What the person read meanwhile is read, and does not come from the future. */
    @Test fun aChatThatWasReadStaysRead() {
        val file = FakePrefs(); var clock = 1_700_000_000_000; val sam = Contact("c1", "Sam", convId = "w1")
        val slow = object : SecretBox by box { override fun read(sealed: String) = box.read(sealed).also { clock += 40 } }
        val v = ChatVault(file, slow)
        val came = clock; v.update(came) { d, now -> ChatKeep.record(d, sam, MsgApp.WhatsApp, "w1", false, listOf(NoteLine("Sam", false, came, "one")), 0, now) }
        clock += 1000; val read = clock
        val d = v.update(read) { d, now -> ChatKeep.markRead(d, MsgApp.WhatsApp, "w1", now) }
        assertEquals(read, d.chats.single().lastReadAt); assertEquals(read, ChatVault(file, box).load(clock).chats.single().lastReadAt)
        // A look that began before and waited for the Keystore does not take it away either.
        assertEquals(read, v.load(read - 1).chats.single().lastReadAt)
        // Read while the store was shut, and written an hour later: it was read then, not now.
        box.fault = Opened.NotNow; clock += 1000; val again = clock
        v.update(again) { d, now -> ChatKeep.markRead(ChatKeep.record(d, sam, MsgApp.WhatsApp, "w1", false, listOf(NoteLine("Sam", false, again, "two")), 0, now), MsgApp.WhatsApp, "w1", now) }
        box.fault = null; clock += 3_600_000
        assertEquals(again, v.load(clock).chats.single().lastReadAt); assertEquals(again, ChatVault(file, box).load(clock).chats.single().lastReadAt)
    }

    /** Clear this chat says that it cannot be undone. So it is done, or it is not and nothing else happens later. */
    @Test fun aChatIsClearedNowOrNotAtAll() {
        val file = FakePrefs(); val now = 1_700_000_000_000; val sam = Contact("c1", "Sam", convId = "w1"); var broken = false
        val v = ChatVault(file, object : SecretBox by box { override fun seal(plain: String) = if (broken) error("the Keystore does not answer") else box.seal(plain) })
        fun clear() = v.delete(now + 1) { d, at -> ChatKeep.clearChat(d, MsgApp.WhatsApp, "w1", at) }
        fun texts() = ChatVault(file, box).load(now + 1).chats.flatMap { c -> c.lines.map { it.text } }
        v.update(now) { d, at -> ChatKeep.record(d, sam, MsgApp.WhatsApp, "w1", false, listOf(NoteLine("Sam", false, now, "one")), 0, at) }
        box.fault = Opened.NotNow; assertNull(clear()); box.fault = null
        broken = true; assertNull(clear()); broken = false
        v.load(now + 1); assertEquals("not later, behind the back of the person", listOf("one"), texts())
        assertEquals(emptyList<Any>(), clear()!!.chats); assertEquals(emptyList<String>(), texts())
    }

    @Test fun aServerWithAShutKeySaysSoAndIsNotAsked() = runBlocking {
        MockWebServer().let { srv ->
            srv.start()
            try {
                start().update { it.at(srv.url("/").toString(), "sk-main") }
                box.fault = Opened.NotNow
                val p = start(); val sv = p.value.main
                assertEquals("Its key does not open right now.", ServerLogic.status(p.value, sv, null, true, emptyMap()).second)
                val e = runCatching { Rh(p.value, ModelJob.Chat).look() }.exceptionOrNull() ?: runCatching { Rh(p.value, ModelJob.Chat).speech("hi", "m", "v") }.exceptionOrNull()
                assertTrue("$e", e is KeyShut); words(Opened.NotNow, e?.message); assertEquals(0, srv.requestCount)
                ConnRules.serverRow("s", "Home", Link.Refused, needsKey = sv.needsKey, shutLine = sv.keyWords("").orEmpty()).let { assertEquals(ConnState.NotWorking, it.state); words(Opened.NotNow, it.line); assertNull(it.action) }
                // One that never opens again is one to enter.
                box.fault = Opened.Gone; p.reopen()
                assertEquals("Needs its key.", ServerLogic.status(p.value, p.value.main, null, true, emptyMap()).second); assertNull(p.value.main.keyWords(""))
                box.fault = null
            } finally { srv.shutdown() }
        }
    }

    /** "Save and check" with an empty field, while the key is there and does not open. */
    @Test fun anEmptyFieldKeepsTheKeyOfAServer() {
        box.fault = Opened.NotNow
        val p = start()
        p.update { it.at("https://models.example.net", "") }
        box.fault = null
        assertEquals("sk-main", start().value.key)
        // Taking it out on purpose still works, open or not.
        for (why in listOf(null, Opened.NotNow)) {
            start().update { it.at("https://models.example.net", "sk-main") }
            box.fault = why; start().update { it.signedOut() }; box.fault = null
            assertEquals("", start().value.key); assertTrue(start().value.main.needsKey)
        }
        start().update { it.at("https://models.example.net", "sk-main") }; start().update { it.at("https://models.example.net", "") }
        assertEquals("", start().value.key); assertFalse(start().value.main.needsKey)
    }

    @Test fun aServiceThatWasRemovedDoesNotComeBackWithALaterChange() {
        // With and without a new start of the app between the changes.
        for (again in listOf(false, true)) {
            box.fault = Opened.NotNow
            var p = start(); fun change(f: (Settings) -> Settings) { if (again) p = start(); p.update(f) }
            change { it.withoutSearch("brave") }
            change { it.copy(searchLogins = it.searchLogins + ("tavily" to SearchLogin(key = "tavily-key"))) }
            change { it.copy(searchLogins = it.searchLogins + ("exa" to SearchLogin(key = "exa-key"))) }
            change { it.withoutSearch("exa") }
            box.fault = null
            assertEquals(mapOf("searxng" to logins["searxng"], "tavily" to SearchLogin(key = "tavily-key")), start().value.searchLogins)
            start().update { it.withoutSearch("tavily") }
            assertEquals("one text again", 1, sp.disk["searchLogins"].toString().lines().size)
            assertEquals(logins - "brave", start().value.searchLogins)
            start().update { it.copy(searchLogins = logins) }
        }
    }

    /** The kept messages of the chats in Reply help are one sealed text, and each new message writes all of it again. */
    @Test fun keptMessagesAreNotWrittenOver() {
        val file = FakePrefs(); val now = 1_700_000_000_000; val sam = Contact("c1", "Sam", convId = "w1")
        fun got(v: ChatVault, text: String, at: Long) = v.update(at) { d, now -> ChatKeep.record(d, sam, MsgApp.WhatsApp, "w1", false, listOf(NoteLine("Sam", false, at, text)), 0, now) }
        fun texts(v: ChatVault) = v.load(now + 9).chats.flatMap { c -> c.lines.map { it.text } }
        val first = ChatVault(file, box); got(first, "one", now); got(first, "two", now + 1)
        box.fault = Opened.NotNow
        val before = file.disk
        val v = ChatVault(file, box)
        val shut = v.load(now + 2)
        assertEquals(before, file.disk)
        got(v, "three", now + 3)
        assertEquals("nothing is written over what does not open", before, file.disk)
        assertEquals("what comes meanwhile is there to read", listOf("three"), texts(v))
        v.load(now + 4).let { words(Opened.NotNow, it.olderWords); assertTrue(it.olderWords!!.endsWith("Older messages are missing here.")) }
        ChatKeep.view(shut, sam, MsgApp.WhatsApp, RangeKind.SevenDays, now + 2).let { words(Opened.NotNow, it.emptyBody) }
        words(Opened.NotNow, ChatKeep.summaries(shut, listOf(sam), now + 2).single().text)
        box.fault = null
        assertEquals(listOf("one", "two", "three"), texts(v))
        assertNull(v.load(now + 5).olderWords)
        assertEquals("and it is on the disk", listOf("one", "two", "three"), texts(ChatVault(file, box)))
        // One that never opens again holds nothing back.
        box.fault = Opened.Gone; assertEquals(emptyList<String>(), texts(ChatVault(file, box)))
    }

    @Test fun aMessageThatCannotBeSealedNowIsKeptLater() {
        val file = FakePrefs(); var broken = false
        val moody = object : SecretBox by box { override fun seal(plain: String) = if (broken) error("the Keystore does not answer") else box.seal(plain) }
        val v = ChatVault(file, moody)
        broken = true
        v.update(5) { d, now -> d.copy(listeningFrom = now) }
        assertTrue(file.disk.isEmpty())
        broken = false
        assertEquals(5, v.load(6).listeningFrom); assertEquals(5, ChatVault(file, box).load(6).listeningFrom)
    }

    @Test fun aNewKeyThatCannotBeStoredChangesNothing() {
        val no = object : SecretBox by box { override fun seal(plain: String) = error("the Keystore does not answer") }
        val before = sp.disk; val p = Prefs(sp, no)
        p.update { it.copy(theme = "dark") }; assertEquals("dark", p.value.theme)
        fun refused(s: String?) = assertTrue(s, s.orEmpty().contains("could not store") && s.orEmpty().contains("Try again"))
        refused(p.save { it.copy(theme = "light").at("https://models.example.net", "sk-new") })
        refused(p.save { it.copy(theme = "light", backupPass = "new pass") })
        refused(p.save { it.copy(theme = "light", memKey = "nmem_new") })
        refused(p.save { it.copy(theme = "light", searchLogins = it.searchLogins + ("brave" to SearchLogin(key = "brave-new"))) })
        refused(p.save { it.copy(theme = "light").withoutSearch("brave") })
        assertEquals("dark", p.value.theme); allThere(p.value); assertEquals(before + ("theme" to "dark"), sp.disk); allThere(start().value)
        // The same for what is signed in to or added elsewhere.
        val kv = MapKv(); DriveStore(kv, box).put(DriveAccount("ada@example.org", "c", "t1", "r1", 5, "s"))
        refused(runCatching { DriveStore(kv, no).put(DriveAccount("eve@example.org", "c", "t2", "r2", 5, "s")) }.exceptionOrNull()?.message)
        assertEquals("ada@example.org", DriveStore(kv, box).view.value?.email)
        refused(runCatching { ServerSecret(no).seal("service-key") }.exceptionOrNull()?.message)
        val links = app.caboose.calendar.ProtonLinks(MapKv(), no)
        refused(runCatching { links.add("Family", "https://calendar.example.org/share/x", 1) }.exceptionOrNull()?.message); assertTrue(links.all().isEmpty())
    }

    /** The service has dropped the old token by then, so the new one may not be lost with the write that failed. */
    @Test fun aRenewedSignInIsWrittenAgainUntilTheKeystoreTakesIt() {
        var broken = false
        val moody = object : SecretBox by box { override fun seal(plain: String) = if (broken) error("the Keystore does not answer") else box.seal(plain) }
        val url = "https://notes.example.net/mcp"; val file = FakePrefs(); val mcp = SealedTokenStore(file, moody)
        val drive = MapKv(); val mail = MapKv(); val kagi = MapKv()
        val rec = OAuthRecord(url, url, "https://id.example.net", "", "", "client", accessToken = "t1", refreshToken = "r1")
        val google = DriveAccount("ada@example.org", "c", "t1", "r1", 5, "s"); val box1 = MailAccount(address = "ada@example.org", imapHost = "i", smtpHost = "s", secret = "t1", refresh = "r1")
        val session = KagiSession("m", "r", "i", "t", accessToken = "t1", refreshToken = "r1")
        val d = DriveStore(drive, moody); val m = app.caboose.mail.MailAuthStore(mail, moody); val k = KagiStore(kagi, moody)
        mcp.put("n", rec); d.put(google); m.put(box1); k.put(session)
        broken = true
        mcp.renew("n", rec.copy(refreshToken = "r2")); d.renew(google.copy(refresh = "r2")); assertTrue(m.replace(box1.copy(refresh = "r2"))); k.renew(session.copy(refreshToken = "r2"))
        fun now() = listOf(mcp.get("n")?.refreshToken, d.account()?.refresh, m.get()?.refresh, k.get()?.refreshToken)
        fun disk() = listOf(SealedTokenStore(file, box).get("n")?.refreshToken, DriveStore(drive, box).account()?.refresh, app.caboose.mail.MailAuthStore(mail, box).get()?.refresh, KagiStore(kagi, box).get()?.refreshToken)
        assertEquals("the new one counts", List(4) { "r2" }, now()); assertEquals(List(4) { "r1" }, disk())
        // A sign-in that the person made and that was not kept is still said, and changes nothing.
        assertTrue(runCatching { mcp.put("n", rec.copy(refreshToken = "r9")) }.exceptionOrNull() is NotStored); assertEquals("r2", mcp.get("n")?.refreshToken)
        broken = false
        mcp.again(); d.reopen(); m.again(); k.again()
        assertEquals("after a restart too", List(4) { "r2" }, disk())
        // What was removed or signed in to meanwhile is not written over by one that waits.
        broken = true; mcp.renew("n", rec.copy(refreshToken = "r3")); d.renew(google.copy(refresh = "r3")); m.replace(box1.copy(refresh = "r3")); k.renew(session.copy(refreshToken = "r3")); broken = false
        mcp.remove("n"); d.remove(); m.remove(); k.put(session.copy(refreshToken = "r4"))
        mcp.again(); d.reopen(); m.again(); k.again()
        assertEquals(listOf(null, null, null, "r4"), now()); assertEquals(listOf(null, null, null, "r4"), disk())
    }

    @Test fun aMailboxKeepsItsPasswordAndItsCalendarsSayWhy() {
        val auth = MapKv(); val state = MapKv(); val a = MailAccount(address = "ada@example.org", imapHost = "i", smtpHost = "s", secret = "old")
        val core = MailAccounts(auth, state, box).save(a, "", 1)
        val no = object : SecretBox by box { override fun seal(plain: String) = error("the Keystore does not answer") }
        assertTrue(runCatching { MailAccounts(auth, state, no).save(a.copy(secret = "new"), core.id, 2) }.exceptionOrNull() is NotStored)
        val still = MailAccounts(auth, state, box).all.single()
        assertEquals("old", still.account()?.secret); assertTrue(app.caboose.calendar.CalendarHub.away(null).contains("needs a sign in"))
        box.fault = Opened.NotNow; assertTrue(app.caboose.calendar.CalendarHub.away(still).contains("does not open on this phone now"))
        box.fault = Opened.Gone; assertTrue(app.caboose.calendar.CalendarHub.away(MailAccounts(auth, state, box).all.single()).contains("needs a sign in"))
    }

    @Test fun aSharedCalendarStaysInTheList() {
        val links = app.caboose.calendar.ProtonLinks(MapKv(), box); links.add("Family", "https://calendar.example.org/share/x", 1)
        box.fault = Opened.NotNow
        assertEquals(listOf("Family" to ""), app.caboose.calendar.CalendarHub.protonLinks(links, emptySet()).map { it.link.name to it.url })
        box.fault = null
        assertEquals("https://calendar.example.org/share/x", app.caboose.calendar.CalendarHub.protonLinks(links, emptySet()).single().url)
    }

    @Test fun chatGptIsNotSignedOut() = runBlocking {
        val kv = MapKv()
        kv.put("a:c1", box.seal(Json.encodeToString(ChatGptAccount("c1", "s", "ada@example.org", "first", access = "t1", refresh = "r1", scopes = setOf(app.caboose.net.ChatGpt.PLAN_SCOPE), expiresAt = Long.MAX_VALUE))))
        box.fault = Opened.NotNow
        val a = ChatGptAccounts(kv, box)
        words(Opened.NotNow, runCatching { a.token("first") }.exceptionOrNull()?.message)
        box.fault = null
        assertEquals("t1", a.token("first")); assertEquals("ada@example.org", a.all.value.single().email)
    }

    @Test fun kagiIsNotSignedOut() = runBlocking {
        val kv = MapKv()
        KagiStore(kv, box).put(KagiSession("m", "r", "i", "t", accessToken = "k1", refreshToken = "k2"))
        box.fault = Opened.NotNow
        val c = KagiController(KagiStore(kv, box), OkHttpClient(), now = { 1 })
        assertEquals(Opened.NotNow, c.shut.value); assertFalse(c.lost.value); words(Opened.NotNow, KagiController.words(c.shut.value))
        val bearer = c.bearerIfSignedIn()!!
        words(Opened.NotNow, runCatching { bearer.token() }.exceptionOrNull()?.message)
        box.fault = null
        assertEquals("k1", bearer.token()); assertNull(c.shut.value); assertTrue(c.isSignedIn)
        box.fault = Opened.Gone
        assertNull(KagiController(KagiStore(kv, box), OkHttpClient(), now = { 1 }).bearerIfSignedIn())
    }
}
