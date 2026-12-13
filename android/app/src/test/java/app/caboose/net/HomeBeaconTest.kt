package app.caboose.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.DatagramPacket
import java.net.InetAddress

/** The message is the one in Lemonade's source, `network_beacon.cpp`. */
class HomeBeaconTest {
    private fun says(url: String, host: String = "office", service: String = "lemonade") = """{"service":"$service","hostname":"$host","url":"$url"}"""
    private fun read(text: String, from: String = "192.168.1.20") = text.toByteArray().let { HomeBeacon.read(it, it.size, InetAddress.getByName(from)) }

    @Test fun lemonadeIsFound() = assertEquals(HomeBeacon.Heard("Lemonade on office", "http://192.168.1.20:13305"), read(says("http://192.168.1.20:13305/api/v1/")))
    @Test fun itsOwnPortIsKept() = assertEquals("192.168.1.20:8000", read(says("http://192.168.1.20:8000/api/v1/"))!!.at)
    /** Else anybody on the Wi-Fi could send the phone anywhere. */
    @Test fun nobodySpeaksForAnotherComputer() = listOf("http://192.168.1.99:13305/", "http://example.com/", "http://127.0.0.1:13305/api/v1/", "http://192.168.1.20@example.com/", "file:///x", "").forEach { assertNull(it, read(says(it))) }
    @Test fun onlyFromTheSameNetwork() { assertNull(read(says("http://8.8.8.8:13305/"), "8.8.8.8")); assertNull(read(says("http://127.0.0.1:13305/"), "127.0.0.1")); assertNull(read(says("http://[fe80::1]:13305/"), "fe80::1")) }
    @Test fun anythingElseIsNoise() = listOf("", "x", "[]", "null", "{}", """{"service":["lemonade"]}""", says("http://192.168.1.20:1/", service = "other")).forEach { assertNull(it, read(it)) }
    @Test fun aNameIsOnlyAName() {
        assertEquals("Lemonade", read(says("http://192.168.1.20:1/", host = ""))!!.name); assertEquals("Lemonade on ab", read(says("http://192.168.1.20:1/", host = "a\\n\\u202eb"))!!.name)
        assertEquals("Lemonade on ".length + 40, read(says("http://192.168.1.20:1/", host = "x".repeat(300)))!!.name.length)
    }

    /** [script] is one entry for each second: who speaks, or null. */
    private fun heard(script: List<Int?>): List<List<String>> {
        val out = mutableListOf<List<String>>(); var t = 0
        try { runBlocking { HomeBeacon.hear(receive = { p: DatagramPacket ->
            if (t == script.size) throw CancellationException("end")
            script[t++]?.let { n -> val b = says("http://192.168.1.$n:13305/api/v1/").toByteArray(); b.copyInto(p.data); p.length = b.size; p.address = InetAddress.getByName("192.168.1.$n") } != null
        }, now = { t * 1_000L }) { l -> out += l.map { it.at.substringBefore(':').substringAfterLast('.') } } } } catch (_: CancellationException) {}
        return out
    }
    @Test fun theListChangesOnlyWhenSomebodyComesOrGoes() = assertEquals(listOf(listOf("2"), listOf("2", "3"), listOf("2"), emptyList()), heard(listOf(2, null, 2, 3, 2, null, 2, null, 2, null, 2, null, 2, null, 2) + List(12) { null }))
    @Test fun aFloodStaysShort() = assertEquals(5, heard((1..200).toList()).maxOf { it.size })
}
