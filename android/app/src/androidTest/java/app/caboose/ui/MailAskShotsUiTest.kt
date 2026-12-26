package app.caboose.ui

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.ToolStep
import app.caboose.calendar.CalendarSeed
import app.caboose.mail.Fault
import app.caboose.mail.MailAccount
import app.caboose.mail.MailException
import app.caboose.mail.MailGate
import app.caboose.mail.MailHub
import app.caboose.mail.MailState
import app.caboose.mail.OwnCert
import app.caboose.mail.Transport
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** What a person is asked about mail: the certificate of a server at home, and a mail to many people. All data is invented. */
class MailAskShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private var look by mutableStateOf(Triple("light", 1f, 0))

    @Before @After fun clean() { CalendarSeed.active = false; MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) } }

    private fun count(s: String) = page.onAllNodesWithText(s, substring = true).fetchSemanticsNodes().size
    private fun show(body: @Composable () -> Unit) = page.setContent {
        val (theme, scale, n) = look
        val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { key(n) { body() } } }
    }
    private fun shots(name: String, before: () -> Unit = {}) {
        for (theme in listOf("light", "dark")) for ((size, scale) in listOf("normal" to 1f, "largest" to 2f)) {
            look = Triple(theme, scale, look.third + 1); page.waitForIdle(); before(); page.waitForIdle()
            val b = page.onRoot().captureToImage().asAndroidBitmap()
            File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name-$theme-$size.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        look = Triple("light", 1f, look.third + 1); page.waitForIdle()
    }

    @Test fun aCertificateOfItsOwnWaitsForThePerson() {
        val core = MailHub.accounts(ctx).save(MailAccount(address = "alex@mail.lan", imapHost = "127.0.0.1", imapPort = 1, smtpHost = "127.0.0.1", smtpPort = 1, secret = "s"), "", System.currentTimeMillis())
        fun waits(changed: Boolean) = core.store.update {
            it.copy(calendarState = "none", nextAt = System.currentTimeMillis() + 86_400_000L, state = MailState.write(MailState.Failed(Fault.Cert)), cert = OwnCert("mail.lan:993", (0 until 32).joinToString(":") { n -> "%02X".format(n * 7 % 256) }, "mail.lan", changed))
        }
        // Opening the page would try, and find no connection.
        CalendarSeed.active = true
        waits(false)
        var vm: AppVm? = null; page.runOnUiThread { vm = AppVm(ctx.applicationContext as Application).withPage() }
        show { MailDetailScreen(vm!!, core.id, onBack = {}, onSignIn = {}) }
        page.waitUntil(8_000) { count("This server has a certificate of its own") == 1 }
        shots("mail-cert"); shots("mail-cert-end") { page.onNodeWithText("Trust this certificate").performScrollTo() }
        waits(true); page.waitUntil(8_000) { count("The server's certificate has changed") == 1 }
        shots("mail-cert-new")
        page.onNodeWithText("Trust this certificate").performScrollTo().performClick()
        page.waitUntil(20_000) { count("certificate has changed") == 0 }
        assertEquals(setOf("mail.lan:993"), core.auth.get()!!.certs.keys)
    }

    /** The phone asks its own list of authorities in another way than the computer that runs the unit tests. */
    @Test fun thisPhoneTrustsExactlyTheOneThatWasTrusted() {
        val home = Json.parseToJsonElement(javaClass.getResource("/home-certs.json")!!.readText()).jsonObject; val one = home.getValue("first").jsonObject
        val word = home.getValue("open").jsonPrimitive.content.toCharArray(); val print = one.getValue("print").jsonPrimitive.content
        val store = KeyStore.getInstance("PKCS12").apply { load(ByteArrayInputStream(Base64.getDecoder().decode(one.getValue("file").jsonPrimitive.content)), word) }
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, word) }
        val srv = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }.serverSocketFactory.createServerSocket(0)
        Thread { while (!srv.isClosed) runCatching { srv.accept().use { it.soTimeout = 10_000; it.getOutputStream().write("* OK hi\r\n".toByteArray()); it.getInputStream().read() } } }.apply { isDaemon = true }.start()
        val at = "localhost:${srv.localPort}"
        val e = assertThrows(MailException::class.java) { Transport.tls("localhost", srv.localPort) }
        assertEquals(OwnCert(at, print, "mail.lan"), e.cert)
        Transport.tls("localhost", srv.localPort, mapOf(at to print)).use { assertEquals("* OK hi", it.readLine()) }
        assertEquals(true, assertThrows(MailException::class.java) { Transport.tls("localhost", srv.localPort, mapOf(at to "AA")) }.cert?.changed)
        srv.close()
    }

    @Test fun aMailToManyShowsAllOnATap() {
        val call = buildJsonObject { put("account", "alex@mail.lan"); put("to", (1..12).joinToString(", ") { "player$it@club.example" }); put("subject", "Practice on Friday"); put("body", "We start at six. Bring water.") }
        val gate = GateReq(ToolStep("1", "email.send", call.toString(), "waiting", risk = "send"), MailGate.summary("email.send", call), CompletableDeferred(), "email_send")
        show { Column(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState()).padding(12.dp)) { GateCard(gate, {}, {}) } }
        page.waitUntil(8_000) { count("To 12 addresses") == 1 }
        page.onNodeWithText("Send this email to 12 addresses?").assertIsDisplayed()
        assertEquals(0, count("player12@club.example"))
        shots("send-many"); shots("send-many-open") { page.onNodeWithText("Show all addresses").performScrollTo().performClick() }
        page.onNodeWithText("Show all addresses").performClick(); page.waitForIdle(); assertEquals(1, count("player12@club.example"))
    }
}
