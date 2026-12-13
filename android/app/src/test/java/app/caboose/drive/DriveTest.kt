package app.caboose.drive

import app.caboose.data.Settings
import app.caboose.mail.MapKv
import app.caboose.mail.PlainBox
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DriveTest {
    private val drive = FakeDrive()
    private val kv = MapKv()
    private val store = DriveStore(kv, PlainBox())
    private var now = 1_000_000L
    private var pauses = 0
    private val tokens = DriveTokens(store, OkHttpClient(), drive.hosts) { now }
    private val api = DriveApi(OkHttpClient(), drive.hosts, tokens::get) { pauses++; drive.heal() }
    private val dir = File.createTempFile("drive", "").let { it.delete(); it.mkdirs(); it }
    private val bytes = ByteArray(700_000).also { java.util.Random(3).nextBytes(it) }
    private val file = File(dir, "b.cbk").apply { writeBytes(bytes) }

    init { store.put(DriveAccount("sam@example.com", "client-1", "t1", "refresh-1", now + 3_600_000, DriveAuth.SCOPE)) }
    @After fun stop() { drive.server.shutdown(); dir.deleteRecursively() }

    private fun fails(block: suspend () -> Unit): DriveException = assertThrows(DriveException::class.java) { runBlocking { block() } }
    private fun upload(at: Long = 50) = DriveUpload(name = "caboose-$at.cbk", size = file.length(), md5 = DriveApi.md5(file), at = at, counts = "c", print = "p")
    private fun keep(u: DriveUpload = upload(), progress: (Long) -> Unit = {}) = runBlocking { DriveKeeper(api, store, "Phone").keep(file, u, api.folder(), progress) }
    private fun puts() = drive.log.filter { it.startsWith("PUT") }.map { it.substringAfter("bytes ") }

    // ---- upload ----

    @Test fun aBackupArrivesWholeInTheAppsFolder() {
        val seen = mutableListOf<Long>()
        val f = keep { seen += it }
        assertArrayEquals(bytes, drive.files[f.id]!!.bytes)
        assertEquals("Phone", f.device); assertEquals(50L, f.at); assertEquals(store.phone(), f.phone)
        assertEquals(bytes.size.toLong(), seen.last()); assertNull(store.upload())
        keep(upload(60))
        assertEquals("one folder", 1, drive.files.values.count { it.folder })
    }

    @Test fun anUploadThatBrokeGoesOnWhereItStopped() {
        drive.cutAfter = bytes.copyOf(262_144)
        val f = keep()
        assertEquals(listOf("*/700000", "262144-699999/700000"), puts().takeLast(2))
        assertArrayEquals(bytes, drive.files[f.id]!!.bytes); assertEquals(1, pauses)
    }

    @Test fun anUploadGoesOnAfterTheAppWasKilled() {
        drive.first = { if (it.startsWith("PUT")) MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) else null }
        assertEquals(DriveFault.Offline, fails { DriveKeeper(api, store, "Phone").keep(file, upload(), api.folder()) }.fault)
        assertEquals("it gives up after a while", DriveApi.TRIES - 1, pauses)
        val kept = DriveStore(kv, PlainBox()).upload()!!
        drive.first = { null }; drive.sessions.values.single().got = bytes.copyOf(524_288); drive.log.clear()
        keep(kept)
        assertEquals(listOf("*/700000", "524288-699999/700000"), puts())
        assertEquals("the upload was not begun twice", 1, drive.sessions.size)
    }

    @Test fun anUploadThatHadArrivedIsNotSentAgain() {
        keep(); val s = drive.sessions.keys.single(); drive.log.clear()
        keep(upload().copy(session = "${drive.base}/session/$s"))
        assertEquals(listOf("*/700000"), puts()); assertEquals(1, drive.names().size)
    }

    @Test fun aSessionThatIsOverBeginsAgain() {
        keep(upload().copy(session = "${drive.base}/session/old"))
        assertEquals(listOf("caboose-50.cbk"), drive.names())
    }

    @Test fun aServerThatTakesNothingDoesNotLoopForEver() {
        drive.first = { if (it.startsWith("PUT")) MockResponse().setResponseCode(308) else null }
        assertEquals(DriveFault.Busy, fails { DriveKeeper(api, store, "Phone").keep(file, upload(), api.folder()) }.fault)
    }

    @Test fun anUploadAddressOnAnotherHostIsRefused() {
        drive.first = { if (it.startsWith("POST upload")) MockResponse().setHeader("Location", "https://elsewhere.example/session") else null }
        assertEquals(DriveFault.Refused, fails { DriveKeeper(api, store, "Phone").keep(file, upload(), api.folder()) }.fault)
    }

    // ---- what stays ----

    @Test fun theNewestThreeOfThisPhoneStay() {
        (1..4).forEach { drive.add("old$it", it.toLong(), store.phone()) }
        drive.add("other1", 1, "another phone")
        keep()
        assertEquals(setOf("old4", "old3", "other1", "caboose-50.cbk"), drive.names().toSet())
    }

    @Test fun aBackupThatFailedDeletesNothing() {
        (1..4).forEach { drive.add("old$it", it.toLong(), store.phone()) }
        drive.first = { if (it.startsWith("POST upload")) drive.error(403, "storageQuotaExceeded") else null }
        assertEquals(DriveFault.Full, fails { DriveKeeper(api, store, "Phone").keep(file, upload(), api.folder()) }.fault)
        assertEquals(4, drive.names().size); assertFalse(drive.log.any { it.startsWith("DELETE") })
    }

    @Test fun aDamagedUploadIsRemovedAndTheOldOnesStay() {
        (1..4).forEach { drive.add("old$it", it.toLong(), store.phone()) }
        drive.damage = true
        assertEquals(DriveFault.Damaged, fails { DriveKeeper(api, store, "Phone").keep(file, upload(), api.folder()) }.fault)
        assertEquals(listOf("old1", "old2", "old3", "old4"), drive.names())
    }

    @Test fun aClockThatWentBackDoesNotDeleteTheNewBackup() {
        val kept = DriveBackupFile("new", "n", 1, at = 1, phone = "p")
        val all = listOf(kept) + (10L..13L).map { DriveBackupFile("$it", "n", 1, at = it, phone = "p") }
        assertEquals(listOf("11", "10"), DriveKeeper.old(all, kept, "p").map { it.id })
    }

    @Test fun storageThatFillsUpDuringTheUploadIsSaidAtOnce() {
        drive.first = { if (it.startsWith("PUT")) drive.error(403, "storageQuotaExceeded") else null }
        assertEquals(DriveFault.Full, fails { DriveKeeper(api, store, "Phone").keep(file, upload(), api.folder()) }.fault)
        assertEquals(0, pauses)
    }

    @Test fun onlyAFreshUploadWithTheSameSettingsGoesOn() {
        val h = 3_600_000L
        val u = upload(at = 0).copy(session = "s")
        assertTrue(DriveBackup.goesOn(u, u.size, "p", byHand = false, now = 23 * h)); assertFalse(DriveBackup.goesOn(u, u.size, "p", false, 25 * h))
        assertTrue(DriveBackup.goesOn(u, u.size, "p", byHand = true, now = h / 2)); assertFalse(DriveBackup.goesOn(u, u.size, "p", true, 2 * h))
        assertFalse(DriveBackup.goesOn(u, u.size, "other", false, h)); assertFalse(DriveBackup.goesOn(u, 5, "p", false, h)); assertFalse(DriveBackup.goesOn(u.copy(session = ""), u.size, "p", false, h))
        val s = Settings(backupPass = "a passphrase")
        listOf(s.copy(backupPass = "another one"), s.copy(backupEncrypt = false), s.copy(backupMedia = false)).forEach { assertNotEquals(DriveBackup.print(s, "a"), DriveBackup.print(it, "a")) }
        assertNotEquals(DriveBackup.print(s, "a"), DriveBackup.print(s, "b"))
    }

    // ---- download ----

    @Test fun aBackupComesBackAsItWas() {
        val f = keep(); val to = File(dir, "back")
        runBlocking { api.download(api.backups().single(), to) {} }
        assertArrayEquals(bytes, to.readBytes()); assertEquals(f.id, runBlocking { api.backups() }.single().id)
    }

    @Test fun aDownloadThatBrokeGoesOn() {
        keep(); val f = runBlocking { api.backups() }.single(); val to = File(dir, "back")
        var cut = true
        drive.first = { if (cut && it.startsWith("GET drive/v3/files/")) { cut = false; MockResponse().setBody(okio.Buffer().write(bytes)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY) } else null }
        runBlocking { api.download(f, to) {} }
        assertArrayEquals(bytes, to.readBytes()); assertEquals(1, pauses)
    }

    @Test fun aDownloadThatIsNotTheFileIsRefused() {
        keep(); val f = runBlocking { api.backups() }.single(); val to = File(dir, "back")
        assertEquals(DriveFault.Damaged, fails { api.download(f.copy(md5 = "0"), to) {} }.fault)
        assertFalse(to.exists())
    }

    // ---- sign-in ----

    @Test fun theSignInAsksForTheAppsOwnFilesOnly() {
        val u = DriveAuth.url(DriveHosts.Google, "client-1", "challenge", "state-1").toHttpUrl()
        assertEquals("accounts.google.com", u.host); assertEquals("https://www.googleapis.com/auth/drive.file", u.queryParameter("scope"))
        assertEquals("S256", u.queryParameter("code_challenge_method")); assertEquals("offline", u.queryParameter("access_type"))
        assertEquals("is.roundhouse.caboose:/oauth", u.queryParameter("redirect_uri"))
        assertNull("a grant of its own, not joined with mail's", u.queryParameter("include_granted_scopes")); assertNull(u.queryParameter("client_secret"))
        assertTrue(DriveAuth.allows("openid ${DriveAuth.SCOPE}")); assertFalse(DriveAuth.allows("https://mail.google.com/"))
    }

    @Test fun aNewSignInUsesOurClientAndAnAccountKeepsTheOneThatSeesItsBackups() {
        assertEquals("ours", DriveAuth.client(null, ours = "ours"))
        assertEquals("client-1", DriveAuth.client(store.account(), ours = "ours"))
    }

    @Test fun withoutAClientOfOursDriveIsOfferedOnlyToWhoIsSignedIn() {
        assertTrue(DriveAuth.offered(signedIn = false, ours = "ours")); assertFalse(DriveAuth.offered(signedIn = false, ours = "")); assertTrue(DriveAuth.offered(signedIn = true, ours = ""))
    }

    @Test fun anEndedTokenIsRenewedOnceForMany() {
        now += 3_599_000
        runBlocking { api.email(); api.email() }
        assertEquals(1, drive.forms.size)
        assertTrue(drive.forms.single().contains("client_id=client-1")); assertEquals("refresh-1", store.account()!!.refresh)
    }

    @Test fun aTokenGoogleTurnsDownEarlyIsRenewedOnce() {
        drive.token = "t9"
        assertEquals("sam@example.com", runBlocking { api.email() }); assertEquals(1, drive.forms.size)
        drive.first = { if (it.endsWith("about")) drive.error(401, "authError") else null }
        assertEquals(DriveFault.SignIn, fails { api.email() }.fault); assertEquals(2, drive.forms.size)
    }

    @Test fun aSignInThatEndedKeepsTheNameAndSaysWhy() {
        now += 3_600_000; drive.refresh = { drive.json("""{"error":"invalid_grant"}""", 400) }
        val e = fails { api.email() }
        assertEquals(DriveFault.SignIn, e.fault); assertTrue(e.message!!.contains("Testing mode")); assertTrue(e.message!!.contains("still there"))
        assertEquals(DriveView("sam@example.com", DriveAuth.ENDED), store.view.value); assertEquals("", store.account()!!.refresh)
        drive.forms.clear(); fails { api.email() }
        assertEquals("a dead sign-in is not tried again", 0, drive.forms.size)
    }

    @Test fun aRenewalThatCannotReachGoogleEndsNothing() {
        now += 3_600_000; drive.refresh = { MockResponse().setResponseCode(503) }
        assertEquals(DriveFault.Offline, fails { api.email() }.fault)
        assertEquals("", store.view.value!!.ended); assertEquals("refresh-1", store.account()!!.refresh)
    }

    @Test fun aRenewalDoesNotUndoADisconnect() {
        now += 3_600_000; drive.refresh = { store.remove(); drive.json("""{"access_token":"t2","expires_in":3600}""") }
        assertEquals(DriveFault.SignIn, fails { api.email() }.fault); assertNull(store.account())
    }

    @Test fun aSignInFromTheBrowserWorksOnceAndOnlyForItsState() {
        store.putPending(DrivePending("state-1", "v", "c", 1))
        assertNull(store.takePending("other")); assertEquals("v", store.takePending("state-1")!!.verifier); assertNull(store.takePending("state-1"))
    }

    @Test fun disconnectingForgetsAllButTheNameOfThePhone() {
        val phone = store.phone(); store.putUpload(upload())
        store.remove()
        assertNull(store.account()); assertNull(store.upload()); assertNull(store.view.value); assertEquals(phone, store.phone())
        assertEquals(setOf("phone"), kv.m.keys)
    }

    @Test fun nothingSecretIsPrintedOrStoredInClear() {
        store.putPending(DrivePending("state-1", "verifier-1", "c", 1)); store.putUpload(upload().copy(session = "https://session-1"))
        val shown = listOf(store.account(), store.takePending("state-1"), store.upload()).joinToString()
        listOf("refresh-1", "t1", "verifier-1", "session-1", "sam@example.com").forEach { s -> assertFalse(s, shown.contains(s)); assertFalse(s, kv.m.values.any { it.contains(s) }) }
    }

    @Test fun theSignInIsLeftOutOfAndroidsBackups() {
        val xml = File("src/main/res/xml")
        val line = "<exclude domain=\"sharedpref\" path=\"${DriveStore.FILE}.xml\" />"
        assertEquals(1, File(xml, "backup_rules.xml").readText().split(line).size - 1)
        assertEquals(2, File(xml, "data_extraction_rules.xml").readText().split(line).size - 1)
    }

    // ---- failures ----

    private fun of(code: Int, reason: String) = DriveErrors.of(code, """{"error":{"code":$code,"errors":[{"reason":"$reason"}]}}""")

    @Test fun eachFailureHasItsOwnWords() {
        val off = of(403, "accessNotConfigured")
        assertEquals(DriveFault.ApiOff, off.fault); assertTrue(off.message!!.contains("not switched on for this build")); assertTrue(off.message!!.contains("Nothing is wrong with your phone"))
        assertEquals(DriveFault.ApiOff, DriveErrors.of(403, """{"error":{"code":403,"status":"PERMISSION_DENIED","details":[{"@type":"x","reason":"SERVICE_DISABLED"}]}}""").fault)
        val full = of(403, "storageQuotaExceeded")
        assertEquals(DriveFault.Full, full.fault); assertTrue(full.message!!.contains("untouched"))
        assertTrue(of(403, "insufficientPermissions").message!!.contains("permission ticked"))
        assertTrue(of(403, "domainPolicy").message!!.contains("organisation"))
        assertEquals(DriveFault.SignIn, of(401, "authError").fault); assertEquals(DriveFault.Gone, of(404, "notFound").fault)
        assertEquals("Google Drive refused the request (400).", DriveErrors.of(400, "<html>").message)
        assertTrue(DriveErrors.line(DriveFault.Offline).contains("network"))
    }

    @Test fun onlyFaultsThatPassAreTriedAgain() {
        listOf(of(403, "userRateLimitExceeded"), of(429, "x"), DriveErrors.of(503, "")).forEach { assertEquals(DriveFault.Busy, it.fault); assertTrue(it.fault.passing) }
        assertEquals(setOf(DriveFault.Offline, DriveFault.Busy), DriveFault.entries.filter { it.passing }.toSet())
    }

    @Test fun noNetworkIsSaidAsThat() {
        drive.server.shutdown()
        assertEquals(DriveErrors.line(DriveFault.Offline), fails { api.email() }.message)
    }

    @Test fun aLongNameOfAPhoneFitsTheMark() {
        val v = DriveApi.property("device", "é".repeat(100))
        assertTrue(("device" + v).toByteArray().size <= 124); assertEquals("Pixel 8", DriveApi.property("device", "Pixel 8"))
    }
}
