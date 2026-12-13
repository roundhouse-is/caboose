package app.caboose.messages

import org.junit.Assert.*
import org.junit.Test

class SmsAppsTest {
    private val sms = Contact("c1", "Sam", apps = setOf(MsgApp.Sms))
    private val both = Contact("c2", "Kim", apps = setOf(MsgApp.Sms, MsgApp.WhatsApp))

    @Test fun playDropsEverySmsApp() {
        for (p in listOf("com.google.android.apps.messaging", "com.android.messaging", "com.samsung.android.messaging")) assertNull(Apps.of(p))
        assertEquals(MsgApp.WhatsApp, Apps.of("com.whatsapp"))
    }
    /** A sender stored by a full build stays in the store and is not listed or counted here. */
    @Test fun playHidesSmsSenders() {
        assertFalse(Apps.readsSms)
        assertEquals(listOf(both.copy(apps = setOf(MsgApp.WhatsApp))), Apps.readable(listOf(sms, both)))
    }
}
