package app.caboose.speech

import app.caboose.MockWebServer
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EarFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val web = MockWebServer()
    private val one = ByteArray(200_000) { (it * 7).toByte() }
    private val two = ByteArray(5_000) { it.toByte() }
    private val dir get() = File(tmp.root, "ear")
    private fun sha(b: ByteArray) = EarFiles.hex(MessageDigest.getInstance("SHA-256").digest(b))
    private fun files(free: Long = Long.MAX_VALUE, shaOne: String = sha(one)) =
        EarFiles(dir, web.url("/m/").toString(), listOf(EarFile("one", one.size.toLong(), shaOne), EarFile("two", two.size.toLong(), sha(two))), OkHttpClient()) { free }
    private fun ok(b: ByteArray) = MockResponse().setBody(Buffer().write(b))

    @Before fun up() = web.start()
    @After fun down() = web.close()

    @Test fun itLoadsChecksAndSaysHowFarItIs() = runBlocking {
        val f = files(); web.enqueue(ok(one)); web.enqueue(ok(two)); val seen = mutableListOf<Long>()
        assertFalse(f.here()); f.load { seen += it }
        assertTrue(f.here()); assertEquals(f.bytes, f.have()); assertEquals(seen.sorted(), seen); assertEquals(f.bytes, seen.last())
        assertArrayEquals(one, File(dir, "one").readBytes()); assertEquals("no leftovers", setOf("one", "two"), dir.list()!!.toSet())
        f.load { }; assertEquals("nothing is fetched twice", 2, web.requestCount)
    }
    @Test fun aBrokenDownloadGoesOnWhereItStopped() = runBlocking {
        val f = files(); dir.mkdirs(); File(dir, "one.part").writeBytes(one.copyOf(120_000))
        assertEquals(120_000L, f.have())
        web.enqueue(ok(one.copyOfRange(120_000, one.size)).setResponseCode(206)); web.enqueue(ok(two)); f.load { }
        assertEquals("bytes=120000-", web.takeRequest().getHeader("Range")); assertTrue(f.here()); assertArrayEquals(one, File(dir, "one").readBytes())
    }
    @Test fun aServerThatSendsItAllAgainIsNotAddedToWhatIsThere() = runBlocking {
        val f = files(); dir.mkdirs(); File(dir, "one.part").writeBytes(one.copyOf(120_000))
        web.enqueue(ok(one)); web.enqueue(ok(two)); f.load { }
        assertArrayEquals(one, File(dir, "one").readBytes())
    }
    @Test fun aCutConnectionKeepsWhatCame() = runBlocking {
        val f = files(); web.enqueue(ok(one).setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY))
        val e = runCatching { f.load { } }.exceptionOrNull()
        assertTrue("$e", e is IOException && e !is EarFault); assertFalse(f.here()); assertTrue(File(dir, "one.part").exists())
    }
    @Test fun anotherFileThanThePinnedOneIsThrownAway() = runBlocking {
        for (bad in listOf(one.copyOf().also { it[9]++ }, one + 1, one.copyOf(10))) {
            val f = files(); dir.deleteRecursively(); web.enqueue(ok(bad))
            val e = runCatching { f.load { } }.exceptionOrNull()
            assertEquals(bad.size.toString(), EarFiles.CHANGED, e?.message); assertTrue(e is EarFault); assertFalse(File(dir, "one").exists()); assertFalse(File(dir, "one.part").exists())
        }
    }
    @Test fun anAnswerThatIsNoFileIsAFaultToTryAgain() = runBlocking {
        val f = files(); web.enqueue(MockResponse().setResponseCode(503))
        val e = runCatching { f.load { } }.exceptionOrNull(); assertTrue(e is IOException && e !is EarFault)
    }
    @Test fun withoutRoomNothingIsFetched() = runBlocking {
        val e = runCatching { files(free = 100_000_000).load { } }.exceptionOrNull()
        assertTrue(e is EarFault); assertTrue(e!!.message!!, "100 MB" in e.message!!); assertEquals(0, web.requestCount)
    }
    @Test fun deleteTakesThePartsToo() {
        val f = files(); dir.mkdirs(); File(dir, "one.part").writeBytes(one); File(dir, "two").writeBytes(two); f.delete(); assertFalse(dir.exists()); assertEquals(0L, f.have())
    }
    @Test fun thePinnedModelIsWhole() {
        assertEquals(671_607_391L, EarModel.files.sumOf { it.size }); assertTrue(EarModel.files.all { it.sha256.length == 64 }); assertEquals("672 MB", megabytes(EarModel.bytes))
        assertTrue("a fixed version", Regex("/resolve/[0-9a-f]{40}/$").containsMatchIn(EarModel.BASE))
    }
}
