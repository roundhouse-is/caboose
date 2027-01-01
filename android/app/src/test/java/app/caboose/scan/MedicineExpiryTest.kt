package app.caboose.scan

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Medicine/pack expiry parsing and note formatting, shared with the iPhone app in `medicine-expiry.json`. */
class MedicineExpiryTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/medicine-expiry.json")!!.readText()).jsonObject

    @Test fun theSharedExpiryCasesAgree() {
        val cases = doc["cases"]!!.jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 25)
        for (c in cases) {
            val id = c["id"]!!.jsonPrimitive.content
            val today = LocalDate.parse(c["today"]!!.jsonPrimitive.content)
            val user = c["user"]!!.jsonPrimitive.content
            val photos = c["photos"]!!.jsonArray.map { it.jsonPrimitive.content }

            val medicine = photos.any { MedicineExpiry.isMedicine(it, user) }
            val got = photos.flatMap { MedicineExpiry.expired(it, user, today, medicine) }
            val want = c["expired"]!!.jsonArray.map { it.jsonObject }
            assertEquals("$id count", want.size, got.size)
            for ((idx, w) in want.withIndex()) {
                val g = got[idx]
                assertEquals("$id[$idx] printed", w["printed"]!!.jsonPrimitive.content, g.printed)
                assertEquals("$id[$idx] lastValid", w["lastValid"]!!.jsonPrimitive.content, g.lastValid.toString())
                assertEquals("$id[$idx] ambiguous", w["ambiguous"]!!.jsonPrimitive.boolean, g.ambiguous)
                assertEquals("$id[$idx] labelled", w["labelled"]!!.jsonPrimitive.boolean, g.labelled)
            }
            c["note"]?.let { expected ->
                assertEquals("$id note", expected.jsonPrimitive.content, MedicineExpiry.note(photos, user, today))
            }
        }
    }

    @Test fun dataImageBytesDecodesValidUrlOnly() {
        val raw = byteArrayOf(1, 2, 3, 4)
        val url = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(raw)
        val decoded = MedicineExpiry.dataImageBytes(url)
        assertNotNull(decoded)
        assertEquals(raw.toList(), decoded!!.toList())
        assertNull(MedicineExpiry.dataImageBytes("https://example.org/a.jpg"))
        assertNull(MedicineExpiry.dataImageBytes("data:image/jpeg;base64,!!!"))
        assertNull(MedicineExpiry.dataImageBytes("data:image/jpeg,notbase64"))
    }

    @Test fun expiredDefaultsToSinglePhotoMedicineCheck() {
        val today = LocalDate.parse("2026-12-27")
        assertTrue(MedicineExpiry.expired("08/2026", "Can I take this?", today).isEmpty())
    }

    @Test fun readBoundedTimesOutAndSkipsWhileBusy(): Unit = runBlocking {
        val gate = AtomicBoolean(false)
        val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "test-ocr").apply { isDaemon = true } }
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        try {
            val first = MedicineExpiry.readBounded(timeoutMs = 80L, gate = gate, executor = exec) {
                started.countDown()
                try {
                    release.await(5, TimeUnit.SECONDS)
                } finally {
                    finished.countDown()
                }
                "EXP 08/2026"
            }
            assertEquals("", first)
            assertTrue(started.await(1, TimeUnit.SECONDS))
            val whileBusy = MedicineExpiry.readBounded(timeoutMs = 80L, gate = gate, executor = exec) { "late" }
            assertEquals("", whileBusy)
            release.countDown()
            assertTrue(finished.await(1, TimeUnit.SECONDS))
            val waitEnd = System.nanoTime() + TimeUnit.SECONDS.toNanos(1)
            while (gate.get() && System.nanoTime() < waitEnd) Thread.yield()
            val afterRelease = MedicineExpiry.readBounded(timeoutMs = 500L, gate = gate, executor = exec) { "ok" }
            assertEquals("ok", afterRelease)
        } finally {
            release.countDown()
            exec.shutdownNow()
        }
    }
}
