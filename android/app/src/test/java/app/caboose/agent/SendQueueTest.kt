package app.caboose.agent

import app.caboose.data.QueuedMessage
import org.junit.Assert.*
import org.junit.Test

class SendQueueTest {
    private val now = 100 * 3_600_000L
    private fun q(id: Long, hoursOld: Int = 0, chat: String = "c", agreed: Boolean = false) =
        QueuedMessage(id = id, conversationId = chat, content = "m$id", typedAt = now - hoursOld * 3_600_000L, agreed = agreed)

    @Test fun theOldestGoesFirstWhateverTheOrderGiven() = assertEquals(1L, SendQueue.next(listOf(q(3), q(1), q(2)), null, now)?.id)
    @Test fun aMessageBeingEditedHoldsItsPlace() {
        assertNull(SendQueue.next(listOf(q(1), q(2)), 1, now))
        assertEquals(1L, SendQueue.next(listOf(q(1), q(2)), 2, now)?.id)
    }
    @Test fun anOldMessageWaitsForAYesAndDoesNotBlockNewerOnes() {
        assertNull(SendQueue.next(listOf(q(1, hoursOld = 25)), null, now))
        assertEquals(2L, SendQueue.next(listOf(q(1, hoursOld = 25), q(2)), null, now)?.id)
        assertEquals(1L, SendQueue.next(listOf(q(1, hoursOld = 25, agreed = true), q(2)), null, now)?.id)
    }
    @Test fun aDayIsNotYetOld() { assertFalse(SendQueue.stale(q(1, hoursOld = 24), now)); assertTrue(SendQueue.stale(q(1, hoursOld = 25), now)) }

    @Test fun aNewMessageWaitsOfflineAndBehindOthers() {
        assertTrue(SendQueue.waits(true, emptyList(), now))
        assertTrue(SendQueue.waits(false, listOf(q(1)), now))
        assertFalse(SendQueue.waits(false, emptyList(), now))
        // Only a message that will not go out by itself is ahead, so the new one does not wait for it.
        assertFalse(SendQueue.waits(false, listOf(q(1, hoursOld = 30)), now))
    }

    @Test fun theBannerCountsEverythingOfflineAndOtherChatsOnline() {
        assertNull(SendQueue.banner(false, listOf(q(1)), "c"))
        assertEquals(SendQueue.Banner("OFFLINE"), SendQueue.banner(true, emptyList(), "c"))
        assertEquals("a computer says it itself", SendQueue.Banner("Studio is paused. 1 queued."), SendQueue.banner(true, listOf(q(1)), "c", says = "Studio is paused."))
        assertEquals(SendQueue.Banner("OFFLINE. 2 queued.", "d"), SendQueue.banner(true, listOf(q(1), q(2, chat = "d")), "c"))
        assertEquals(SendQueue.Banner("1 queued in another chat.", "d"), SendQueue.banner(false, listOf(q(1), q(2, chat = "d")), "c"))
        assertEquals("c", SendQueue.banner(false, listOf(q(1)), null)?.open)
    }
    @Test fun aComputerAtHomeIsSpokenOfPlainly() {
        fun says(n: Int, by: String = "", offline: Boolean = true) = SendQueue.banner(offline, (1..n).map { q(it.toLong()) }, "c", "PC", home = true, by = by)?.text
        assertEquals("Your computer is not answering.", says(0)); assertEquals("Your computer is not answering.", says(2))
        assertEquals("Studio answers while your computer is away.", says(1, "Studio")); assertNull(says(1, offline = false))
    }
    @Test fun whatSpendsMoneyOrNeedsYouNeverQueues() {
        assertEquals(setOf("Image", "Audio", "Research"), SendQueue.needsGateway)
        assertFalse("Text" in SendQueue.needsGateway || "Search" in SendQueue.needsGateway || "Phone" in SendQueue.needsGateway)
    }
    @Test fun photosSurviveAsPaths() {
        assertEquals(listOf("/a b.jpg", "/c.jpg"), q(1).copy(photos = "/a b.jpg\n/c.jpg").photoPaths)
        assertTrue(q(1).photoPaths.isEmpty())
    }
}
