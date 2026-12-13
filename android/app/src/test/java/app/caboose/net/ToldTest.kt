package app.caboose.net

import kotlinx.serialization.SerializationException
import org.junit.Assert.*
import org.junit.Test
import java.net.ConnectException
import java.net.UnknownHostException

class ToldTest {
    @Test fun onlyWordsMeantForAPersonAreShown() {
        assertEquals("Not saved.", SerializationException("Unexpected JSON token at offset 12").told("Not saved."))
        assertEquals("Not saved.", IllegalStateException("closed").told("Not saved."))
        assertEquals("No model is chosen.", RhException("No model is chosen.").told("Not saved."))
        assertEquals("Not saved.", RhException(" ").told("Not saved."))
    }

    @Test fun anAddressThatDoesNotAnswerIsSaidPlainly() {
        assertTrue(UnknownHostException("Unable to resolve host").unreached().startsWith("This address was not found."))
        assertTrue(ConnectException("Failed to connect to /10.0.2.2:1").unreached().startsWith("Nothing answers"))
        assertEquals("It did not answer as expected.", IllegalStateException("x").unreached())
    }
}
