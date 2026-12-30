package app.glasstavern

import kotlinx.serialization.encodeToString
import org.junit.Test
import org.junit.Assert.*

class ChatOpsTest {
    private fun chat(vararg t: String) = (t.withIndex().fold(Chat(characterId = "c")) { c, (i, s) ->
        Numbering.append(c, Message(id = "m$i", role = if (i % 2 == 0) "assistant" else "user", swipes = listOf(s)))
    })

    @Test fun editKeepsOldTextAsVariant() {
        val m = Message(role = "user", swipes = listOf("a"))
        val e = MsgEdit.apply(m, "b", true)
        assertEquals(listOf("a", "b"), e.swipes)
        assertEquals(1, e.swipe)
        assertEquals("b", e.text)
        assertEquals(m, MsgEdit.apply(m, "a", true))   // тот же текст — ничего не меняется
    }

    @Test fun editWithoutKeepOverwritesCurrent() {
        val m = Message(role = "assistant", swipes = listOf("a", "b"), swipe = 1)
        val e = MsgEdit.apply(m, "c", false)
        assertEquals(listOf("a", "c"), e.swipes)
        assertEquals(1, e.swipe)
    }

    @Test fun addUsesAdminIdAndOwnNumber() {
        val c = chat("hi", "yo")
        val b = ChatOpBody("x", "add", mid = "adm1", role = "user", text = "from admin", time = 5)
        assertEquals("", ChatOps.check(c, b))
        val r = ChatOps.apply(c, b, true, 1000)
        assertEquals("adm1", r.messages.last().id)
        assertEquals(3, r.messages.last().num)
        assertEquals("user", r.messages.last().role)
        // повторная доставка того же сообщения не дублирует его
        assertEquals(r.messages.size, ChatOps.apply(r, b, true, 1000).messages.size)
    }

    @Test fun addRejectsEmptyAndUnknownOp() {
        val c = chat("hi")
        assertEquals("bad", ChatOps.check(c, ChatOpBody("x", "add", text = "  ")))
        assertEquals("bad", ChatOps.check(c, ChatOpBody("x", "boom", text = "a")))
        assertEquals("nochat", ChatOps.check(null, ChatOpBody("x", "add", text = "a")))
    }

    @Test fun editByIdKeepsVersionAndFindsByNumFallback() {
        val c = chat("one", "two")
        val byId = ChatOps.apply(c, ChatOpBody("x", "edit", mid = "m1", text = "TWO"), true, 1)
        assertEquals(listOf("two", "TWO"), byId.messages[1].swipes)
        val byNum = ChatOps.apply(c, ChatOpBody("x", "edit", num = 1, text = "ONE"), false, 1)
        assertEquals(listOf("ONE"), byNum.messages[0].swipes)
        assertEquals("nomsg", ChatOps.check(c, ChatOpBody("x", "edit", mid = "nope", text = "a")))
    }

    @Test fun deleteByIds() {
        val c = chat("a", "b", "c")
        val b = ChatOpBody("x", "del", mids = listOf("m1", "m2"))
        assertEquals("", ChatOps.check(c, b))
        assertEquals(listOf("a"), ChatOps.apply(c, b, true, 1).messages.map { it.text })
        assertEquals("nomsg", ChatOps.check(c, ChatOpBody("x", "del", mids = listOf("zzz"))))
    }

    @Test fun opBodyAndOldSharedMsgSerialize() {
        val b = ChatOpBody("chat", "add", mid = "i", role = "user", text = "привет", time = 7)
        assertEquals(b, json.decodeFromString<ChatOpBody>(json.encodeToString(b)))
        // старый клиент слал SharedMsg без id: читается с id = ""
        assertEquals("", json.decodeFromString<SharedMsg>("""{"role":"user","text":"x"}""").id)
        assertTrue(LK.CHOP in LK.ADMIN)
    }

    @Test fun collectCarriesMessageIds() {
        val d = AppData(chats = listOf(chat("hello").copy(characterId = "x")))
        assertEquals("m0", ChatShare.collect(d, 10, 10)[0].messages[0].id)
    }

    @Test fun collectCarriesSeenAndOpen() {
        val a = chat("hello").copy(id = "a", characterId = "x", seen = 123)
        val b = chat("hi").copy(id = "b", characterId = "x")
        val r = ChatShare.collect(AppData(chats = listOf(a, b)), 10, 10, openId = "a").associateBy { it.id }
        assertEquals(123L, r["a"]!!.seen); assertTrue(r["a"]!!.open)
        assertEquals(0L, r["b"]!!.seen); assertFalse(r["b"]!!.open)
    }

    @Test fun genOpAndInjectsTravel() {
        val c = chat("hi")
        assertEquals("", ChatOps.check(c, ChatOpBody("x", "gen", prov = "{}")))
        assertEquals("bad", ChatOps.check(c, ChatOpBody("x", "gen")))
        val inj = listOf(MsgInject(plugin = "coin", text = "OOC"))
        val b = json.decodeFromString<ChatOpBody>(json.encodeToString(ChatOpBody("x", "add", mid = "a1", role = "user", text = "yo", inj = inj)))
        assertEquals(inj, ChatOps.apply(c, b, true, 1000).messages.last().inject)
    }
}
