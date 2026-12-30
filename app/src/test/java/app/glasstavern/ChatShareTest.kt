package app.glasstavern

import org.junit.Test
import org.junit.Assert.*

class ChatShareTest {
    @Test fun allowedOnlyWhenTrustedAndPinned() {
        assertTrue(ChatShare.allowed(true, "k", "k"))
        assertFalse(ChatShare.allowed(false, "k", "k"))
        assertFalse(ChatShare.allowed(true, "", ""))
        assertFalse(ChatShare.allowed(true, "k", "other"))
    }

    @Test fun splitAndAssembleRoundTrip() {
        val chats = listOf(SharedChat("1", "t", "Bot", "Me", 5, List(3000) { SharedMsg("user", "привет $it", it.toLong(), it) }))
        val parts = ChatShare.split(ChatShare.encode(chats))
        assertTrue(parts.size > 1)
        val asm = ChatShare.Assembler()
        var out: List<SharedChat>? = null
        parts.asReversed().forEachIndexed { k, p -> out = asm.add("c", ChatsBody("r", parts.size - 1 - k, parts.size, false, p)) }
        assertEquals(chats, out)
    }

    @Test fun lockedChatsAreNeverShared() {
        val d = AppData(chats = listOf(Chat(characterId = "x", locked = true), Chat(characterId = "x", messages = listOf(Message(role = "user", swipes = listOf("hi"))))))
        val shared = ChatShare.collect(d, 10, 10)
        assertEquals(1, shared.size)
        assertEquals("hi", shared[0].messages[0].text)
    }
}
