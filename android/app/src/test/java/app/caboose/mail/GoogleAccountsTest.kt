package app.caboose.mail

import org.junit.Assert.*
import org.junit.Test

class GoogleAccountsTest {
    @Test fun aFingerprintLooksAsGoogleWantsIt() = assertEquals("A9:99:3E:36:47:06:81:6A:BA:3E:25:71:78:50:C2:6C:9C:D0:D8:9D", Fingerprint.of("abc".toByteArray()))

    @Test fun onlyTheReleasedAppIsTaken() {
        assertTrue(Fingerprint.taken("06:48:D2:01:EE:6F:C4:FE:CE:AD:52:84:6E:59:5C:8E:42:A0:0B:9A")); assertFalse(Fingerprint.taken(Fingerprint.of("abc".toByteArray()))); assertFalse(Fingerprint.taken(""))
    }
}
