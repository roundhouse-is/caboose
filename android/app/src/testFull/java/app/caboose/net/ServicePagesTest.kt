package app.caboose.net

import org.junit.Assert.*
import org.junit.Test

class ServicePagesTest {
    @Test fun theKeyPageIsNamedByTheHashAndNeverByTheKey() {
        // The SHA-256 of "abc", from FIPS 180-2.
        assertEquals("https://openrouter.ai/keys/ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", ServicePages.limit("abc"))
        assertNull(ServicePages.limit(""))
    }
    @Test fun creditHasAPageOnlyWhereItIsSold() {
        assertNotNull(ServicePages.credit(Service.OpenRouter)); assertNull(ServicePages.credit(null))
        Service.plans.forEach { assertTrue(it.id, ServicePages.keys(it)!!.startsWith("https://")) }
    }
}
