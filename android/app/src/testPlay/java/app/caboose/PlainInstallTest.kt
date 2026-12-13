package app.caboose

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Play Protect blocks a downloaded app that declares any of these, so only the full flavor may. */
class PlainInstallTest {
    private val blocked = listOf("BIND_NOTIFICATION_LISTENER_SERVICE", "BIND_ACCESSIBILITY_SERVICE", "READ_SMS", "RECEIVE_SMS")

    @Test fun thePlayManifestDeclaresNothingThatBlocksADownload() {
        for (f in listOf("src/main/AndroidManifest.xml", "src/play/AndroidManifest.xml").map(::File).filter { it.exists() })
            for (b in blocked) assertFalse("$f declares $b", b in f.readText())
    }
    @Test fun theFullManifestStillDeclaresBothServices() {
        val t = File("src/full/AndroidManifest.xml").readText()
        assertTrue(blocked[0] in t); assertTrue(blocked[1] in t)
    }
}
