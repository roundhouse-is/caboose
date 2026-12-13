package app.caboose.net

import org.junit.Assert.*
import org.junit.Test

/** The stores do not allow a link to a page that can take money. */
class ServicePagesTest {
    @Test fun noPageThatTakesMoneyIsLinked() {
        Service.all.forEach { assertNull(it.id, ServicePages.credit(it)) }; assertNull(ServicePages.limit("k")); assertNull(ServicePages.keys(Service.of("mammouth")!!))
        assertNotNull("a page that only makes keys may be", ServicePages.keys(Service.of("mistral")!!))
    }
    @Test fun theSharedCodeHoldsNoSuchAddress() {
        val sold = listOf("settings/credits", "openrouter.ai/keys", "mammouth.ai/app", "/pricing", "/billing")
        java.io.File("src/main/java").walk().filter { it.extension == "kt" }.forEach { f -> val t = f.readText(); sold.forEach { assertFalse("${f.name} has $it", it in t) } }
    }
}
