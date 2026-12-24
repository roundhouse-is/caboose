package app.caboose.data

import org.junit.Assert.*
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class SealerTest {
    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun roundTrips() {
        val s = Sealer(newKey().let { k -> { k } })
        assertEquals("rh_secret-key", s.open(s.seal("rh_secret-key")))
    }

    @Test fun sealedTextHoldsNoPlaintext() {
        val s = Sealer(newKey().let { k -> { k } })
        val sealed = s.seal("correct horse battery staple")
        assertFalse(sealed.contains("correct"))
        assertFalse(String(java.util.Base64.getDecoder().decode(sealed)).contains("horse"))
    }

    @Test fun sameSecretSealsDifferentlyEachTime() {
        val s = Sealer(newKey().let { k -> { k } })
        assertNotEquals(s.seal("same"), s.seal("same"))
    }

    @Test fun aChangedByteOpensToNothing() {
        val s = Sealer(newKey().let { k -> { k } })
        val raw = java.util.Base64.getDecoder().decode(s.seal("secret"))
        raw[raw.size - 1] = (raw[raw.size - 1].toInt() xor 1).toByte()
        assertEquals("", s.open(java.util.Base64.getEncoder().encodeToString(raw)))
    }

    @Test fun anotherKeyCannotOpenIt() {
        val a = Sealer(newKey().let { k -> { k } }); val b = Sealer(newKey().let { k -> { k } })
        assertEquals("", b.open(a.seal("secret")))
    }

    @Test fun aKeystoreThatDoesNotAnswerIsNotAKeyThatIsGone() {
        val k = newKey(); var broken = false
        val s = Sealer { if (broken) throw java.security.ProviderException("Keystore operation failed") else k }
        val sealed = s.seal("secret"); assertEquals(Opened.Text("secret"), s.read(sealed))
        broken = true; assertEquals(Opened.NotNow, s.read(sealed)); assertEquals("", s.open(sealed))
        assertEquals(Opened.Gone, Sealer(newKey().let { n -> { n } }).read(sealed)); assertEquals(Opened.Gone, Sealer { k }.read("not base64!"))
    }

    @Test fun aKeystoreThatFailsOnceIsAskedOnceMore() {
        val k = newKey(); val sealed = Sealer { k }.seal("secret"); var asked = 0; var odd = 1
        val s = Sealer { asked++; if (odd-- > 0) throw java.security.ProviderException("Keystore operation failed") else k }
        assertEquals(Opened.Text("secret"), s.read(sealed)); assertEquals(2, asked)
        odd = 9; asked = 0; assertEquals(Opened.NotNow, s.read(sealed)); assertEquals("twice and no more", 2, asked)
    }

    /** Both callers would find none and each make one, and what was sealed with the first never opens again. */
    @Test fun twoFirstCallsGetTheSameKey() {
        val made = java.util.concurrent.atomic.AtomicInteger(); var kept: SecretKey? = null
        val inside = java.util.concurrent.CountDownLatch(1); val second = java.util.concurrent.atomic.AtomicReference<Thread>()
        val one = OneKey({ kept }, {
            // The first one waits here until the other has been let in, or stands before the door.
            if (made.incrementAndGet() == 1) { inside.countDown(); while (second.get()?.state != Thread.State.BLOCKED && made.get() == 1) Thread.onSpinWait() }
            newKey().also { kept = it }
        })
        val got = java.util.concurrent.ConcurrentLinkedQueue<SecretKey>()
        val a = Thread { got += one.get() }.apply { start() }
        inside.await()
        val b = Thread { got += one.get() }.also { second.set(it); it.start() }
        a.join(); b.join()
        assertEquals(1, made.get()); assertEquals(1, got.toSet().size)
    }

    @Test fun emptyStaysEmpty() {
        val s = Sealer(newKey().let { k -> { k } })
        assertEquals("", s.seal("")); assertEquals("", s.open(""))
    }

    @Test fun settingsNeverPrintTheKeyOrPassphrase() {
        val text = one(key = "rh_topsecret").copy(backupPass = "hunter2hunter2").toString()
        assertFalse(text.contains("rh_topsecret")); assertFalse(text.contains("hunter2"))
    }
}
