package app.caboose.messages

import org.junit.Assert.*
import org.junit.Test

class SmsAppsTest {
    private val sms = Contact("c1", "Sam", apps = setOf(MsgApp.Sms))

    @Test fun fullReadsTheCommonSmsApps() {
        for (p in listOf("com.google.android.apps.messaging", "com.android.messaging", "com.samsung.android.messaging")) assertEquals(MsgApp.Sms, Apps.of(p))
        assertEquals(MsgApp.WhatsApp, Apps.of("com.whatsapp"))
        assertNull(Apps.of("com.example.game"))
    }
    @Test fun fullShowsSmsSenders() {
        assertTrue(Apps.readsSms)
        assertEquals(listOf(sms), Apps.readable(listOf(sms)))
    }
}
