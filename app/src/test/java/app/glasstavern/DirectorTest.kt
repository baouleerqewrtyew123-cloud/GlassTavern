package app.glasstavern

import org.junit.Assert.*
import org.junit.Test

/** Юнит-тесты плагина «Режиссёр» (чистая логика, без Android UI). Запуск: gradle :app:testDebugUnitTest */
class DirectorTest {
    private fun user(text: String, inj: List<MsgInject> = emptyList()) = Message(role = "user", swipes = listOf(text), inject = inj)
    private fun bot(text: String) = Message(role = "assistant", swipes = listOf(text))
    private fun dir(turns: Int, text: String = "Сделай сальто") =
        MsgInject(DirectorPlugin.ID, "[OOC: x]", after = true, label = DirectorLogic.labelCode(turns, "firm", text))

    @Test fun cleanKeepsOocIntact() {
        assertEquals("Сделай (сальто) \"да\"", DirectorLogic.clean("  Сделай [сальто]\n«да»  "))
        assertEquals(DirectorLogic.MAX_LEN, DirectorLogic.clean("a".repeat(DirectorLogic.MAX_LEN + 50)).length)
        assertNotNull(DirectorLogic.validate("   "))
        assertNull(DirectorLogic.validate("Сделай сальто"))
    }

    @Test fun oocIsMarkedAndMentionsDirective() {
        val s = DirectorLogic.ooc("Сделай сальто", "char", "firm", 3)
        assertTrue(s.startsWith("[OOC:"))
        assertTrue(s.contains("«Сделай сальто»"))
        assertTrue(s.contains("next 2 replies"))
        assertTrue(DirectorLogic.ooc("x", "story", "strict", 1).contains("keep developing in this direction"))
        assertEquals("[OOC: abc]", DirectorLogic.mark("abc"))
        assertEquals("[ooc: abc]", DirectorLogic.mark("[ooc: abc]"))
    }

    @Test fun labelRoundTrip() {
        val p = DirectorLogic.parseLabel(DirectorLogic.labelCode(4, "strict", "Начни погоню: быстро"))!!
        assertEquals(4, p.turns); assertEquals("strict", p.strength); assertEquals("Начни погоню: быстро", p.text)
        assertNull(DirectorLogic.parseLabel("coin:heads"))
        assertNull(DirectorLogic.parseLabel("director:x:firm:text"))
    }

    @Test fun activeFollowsReplies() {
        val u = user("привет", listOf(dir(3)))
        val a0 = DirectorLogic.active(listOf(bot("hi"), u), null)!!
        assertTrue(a0.startIsLastUser); assertEquals(0, a0.replies)
        val a1 = DirectorLogic.active(listOf(bot("hi"), u, bot("r1")), null)!!
        assertEquals(1, a1.replies)
        val a2 = DirectorLogic.active(listOf(bot("hi"), u, bot("r1"), user("ещё"), bot("r2")), null)!!
        assertEquals(2, a2.replies); assertFalse(a2.startIsLastUser)
        assertNull(DirectorLogic.active(listOf(bot("hi"), u, bot("r1"), bot("r2"), bot("r3")), null))
        assertNull(DirectorLogic.active(listOf(bot("hi"), u, bot("r1")), u.id))
    }

    @Test fun singleTurnExpiresAfterFirstReply() {
        val u = user("go", listOf(dir(1)))
        assertNotNull(DirectorLogic.active(listOf(u), null))
        assertNull(DirectorLogic.active(listOf(u, bot("done")), null))
    }

    @Test fun newerDirectionReplacesOlder() {
        val u1 = user("a", listOf(dir(5, "Первое")))
        val u2 = user("b", listOf(dir(2, "Второе")))
        val a = DirectorLogic.active(listOf(u1, bot("r"), u2), null)!!
        assertEquals("Второе", a.text); assertEquals(0, a.replies)
    }
}
