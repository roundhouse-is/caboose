package app.caboose.ui

import app.caboose.agent.SendQueue
import app.caboose.data.ModelServer
import app.caboose.data.QueuedMessage
import app.caboose.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRetryTest {
    private val server = "first"

    @Test fun theTryingLineAndItsResultGoWithTheServerAndAfterAMinute() {
        val tap = ChatRetry(ChatRetry.Step.Trying, server, startedAt = 1_000, at = 1_000, token = 1)
        assertEquals(tap, tap.shown(server, Link.Down, 1_100))
        assertEquals(ChatRetry.Away, tap.shown("other", Link.Down, 1_100))
        assertEquals(ChatRetry.Away, tap.shown(server, Link.Ok, 1_100))
        assertEquals(ChatRetry.Away, tap.shown(server, Link.Refused, 1_100))

        val still = ChatRetry(ChatRetry.Step.StillAway, server, startedAt = 1_000, at = 1_500, token = 1)
        assertTrue(still.shown(server, Link.Down, 61_499).stillAway)
        assertEquals(ChatRetry.Away, still.shown(server, Link.Down, 61_500))
        assertEquals(ChatRetry.Away, still.shown(server, Link.Ok, 2_000))
    }

    @Test fun theLineWordsUseTheGivenNameElseYourServerAndTheHostForSeveral() {
        val one = Settings(servers = listOf(ModelServer("first", "http://192.168.4.20:8080", "")))
        assertEquals("Your server", ServerLogic.chatAwayName(one))
        assertEquals("Studio", ServerLogic.chatAwayName(one.copy(servers = listOf(one.main.copy(name = "Studio")))))
        val two = one.copy(servers = one.servers + ModelServer("b", "http://192.168.4.21:8080", ""))
        assertEquals("192.168.4.20", ServerLogic.chatAwayName(two))
        assertEquals("Studio", ServerLogic.chatAwayName(two.copy(servers = listOf(two.servers[0].copy(name = "Studio"), two.servers[1]))))
    }

    @Test fun anAutomaticHostAndPortNameIsNotAGivenName() {
        val url = "http://192.168.4.20:8080"
        val auto = ModelServer("first", url, "192.168.4.20:8080")
        assertEquals("Your server", ServerLogic.chatAwayName(Settings(servers = listOf(auto))))
        val pair = Settings(servers = listOf(auto, ModelServer("second", "http://192.168.4.21:8080", "")))
        assertEquals("192.168.4.20", ServerLogic.chatAwayName(pair))
    }

    @Test fun noInternetReplacesTheServerOnlyWhenThePhoneHasNoNetwork() {
        assertEquals("Studio is not answering.", SendQueue.banner(true, emptyList(), "c", "Studio")!!.text)
        assertEquals("No internet.", SendQueue.banner(true, emptyList(), "c", "Studio", noInternet = true)!!.text)
        val q = listOf(QueuedMessage(1, "c", "x", typedAt = 1))
        assertEquals("No internet. 1 queued.", SendQueue.banner(true, q, "c", "Studio", noInternet = true)!!.text)
        assertEquals("Studio is not answering. 1 queued.", SendQueue.banner(true, q, "c", "Studio")!!.text)
    }

    @Test fun stillAwaySaysSoAndKeepsTheWaitingCount() {
        assertEquals("Still not answering. Tried just now.", SendQueue.banner(true, emptyList(), "c", "Studio", stillAway = true)!!.text)
        val q = listOf(QueuedMessage(1, "c", "x", typedAt = 1))
        assertEquals("Still not answering. Tried just now. 1 queued.", SendQueue.banner(true, q, "c", "Studio", stillAway = true)!!.text)
        assertNull(SendQueue.banner(false, emptyList(), "c", "Studio", stillAway = true))
    }
}
