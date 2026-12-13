package app.caboose.data

import org.junit.Assert.*
import org.junit.Test

class ServerSecretTest {
    private val s = ServerSecret(object : SecretBox {
        override fun seal(plain: String) = plain.reversed()
        override fun open(sealed: String) = sealed.reversed()
    })

    @Test fun aKeyIsStoredSealedAndReadsBack() {
        val stored = s.seal("X-Key: abc")
        assertFalse(stored.contains("abc")); assertEquals("X-Key: abc", s.open(stored))
    }

    @Test fun sealingTwiceChangesNothing() { val one = s.seal("abc"); assertEquals(one, s.seal(one)) }

    @Test fun anOlderPlainRowStillReadsAndNoKeyStaysBlank() {
        assertEquals("abc", s.open("abc")); assertEquals("", s.seal("")); assertEquals("", s.open(""))
    }
}
