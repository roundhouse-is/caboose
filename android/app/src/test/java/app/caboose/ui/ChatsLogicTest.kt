package app.caboose.ui

import app.caboose.data.Conversation
import app.caboose.data.isUnseenAnswer
import app.caboose.data.recentChats
import app.caboose.data.search
import org.junit.Assert.*
import org.junit.Test

class ChatsLogicTest {
    private fun conv(id: String, title: String, updated: Long, pinned: Boolean = false) = Conversation(id, title, 1, updated, pinned)

    @Test fun anAnswerIsUnseenUntilItsOwnAnswerWasSeen() {
        assertTrue(isUnseenAnswer(12, null))
        assertTrue(isUnseenAnswer(12, 5))
        assertFalse(isUnseenAnswer(12, 12))
        assertFalse(isUnseenAnswer(null, 0))
    }

    @Test fun recentChatsAreTheSixUsedLastNewestFirst() {
        val chats = (1..8).map { conv("c$it", "Chat $it", updated = it.toLong() * 10) }
        val used = mapOf("c1" to 1000L, "c7" to 900L)
        val recent = recentChats(chats, used)
        assertEquals(listOf("c1", "c7", "c8", "c6", "c5", "c4"), recent.map { it.id })
        assertEquals(6, recent.size)
    }

    @Test fun recentChatsCountANewAnswerInAnUnopenedChat() {
        val chats = listOf(conv("old", "Old", 10), conv("new", "New", 1000))
        assertEquals(listOf("new", "old"), recentChats(chats, mapOf("old" to 900L)).map { it.id })
    }

    @Test fun searchingAFoldersNameFindsItsChats() {
        val chats = listOf(conv("a", "Boiler service quote", 5), conv("b", "Train times", 1))
        val found = search("boiler repair", chats, emptySet(), emptyList(), emptyList(), mapOf("b" to "Boiler repair"))
        assertEquals(listOf("b"), found.chats.map { it.id })
    }
}
