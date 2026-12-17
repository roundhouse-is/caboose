package app.caboose.calendar

import app.caboose.data.SecretBox
import app.caboose.mail.Kv
import org.junit.Assert.*
import org.junit.Test

class ProtonLinksTest {
    private class MemoryKv : Kv {
        val map = LinkedHashMap<String, String>()
        override fun get(k: String) = map[k]
        override fun put(k: String, v: String) { map[k] = v }
        override fun remove(k: String) { map.remove(k) }
        override fun keys() = map.keys.toSet()
    }
    private object Box : SecretBox {
        override fun seal(plain: String) = "sealed:" + plain.reversed()
        override fun open(sealed: String) = if (sealed.startsWith("sealed:")) sealed.removePrefix("sealed:").reversed() else ""
    }

    @Test fun aShareLinkIsSealedAndNeverStoredInClear() {
        val kv = MemoryKv(); val links = ProtonLinks(kv, Box)
        val link = links.add("Family", "https://calendar.proton.me/share/secret-link", now = 10)
        assertEquals("Family", link.name)
        assertEquals("https://calendar.proton.me/share/secret-link", links.secret(link.id))
        assertTrue(kv.map.values.none { "secret-link" in it || "calendar.proton.me" in it })
        links.update(link.id) { it.copy(fault = "Proton no longer shares this calendar.") }
        assertEquals("Proton no longer shares this calendar.", links.get(link.id)!!.fault)
        links.replace(link.id, "https://calendar.proton.me/share/new-link", now = 20)
        assertEquals("https://calendar.proton.me/share/new-link", links.secret(link.id))
        assertEquals("", links.get(link.id)!!.fault)
        links.remove(link.id)
        assertTrue(links.all().isEmpty()); assertEquals("", links.secret(link.id))
    }
}
