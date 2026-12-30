package app.glasstavern

import org.junit.Assert.*
import org.junit.Test

/** Синхронизация состояния: порядок записей, слияние правок редактора, Trusted admin. Чистая логика, без Android. */
class SyncTest {
    @Test fun staleWriteIsRejectedAfterNewerOne() {
        val o = WriteOrder()
        val a = o.next(); val b = o.next()
        assertTrue(o.admit(b))
        assertFalse(o.admit(a))
        assertTrue(o.admit(o.next()))
    }

    @Test fun mergeKeepsConcurrentChangeAndAppliesEditorChange() {
        val base = Look()
        val edited = base.copy(lang = "en")
        val current = base.copy(wallpaper = "w.jpg")
        val r = Merge3.apply(Look.serializer(), base, edited, current)
        assertEquals("en", r.lang)
        assertEquals("w.jpg", r.wallpaper)
    }

    @Test fun twoStaleEditsFromSameBaseBothSurvive() {
        val base = Look()
        val first = Merge3.apply(Look.serializer(), base, base.copy(lang = "en"), base)
        val second = Merge3.apply(Look.serializer(), base, base.copy(wallpaper = "x.jpg"), first)
        assertEquals("en", second.lang)
        assertEquals("x.jpg", second.wallpaper)
    }

    @Test fun untouchedEditIsNoOp() {
        val base = Persona(name = "A")
        val cur = base.copy(avatar = "a.png")
        assertEquals(cur, Merge3.apply(Persona.serializer(), base, base, cur))
    }

    @Test fun trustedAdminIsOffByDefaultAndStripsMessageText() {
        assertFalse(DevCfg().trustedAdmin)
        val ev = listOf(
            LogEvent(1, "c", "user:p", LogT.MSG_SENT, "секрет"),
            LogEvent(2, "c", "char:x", LogT.MSG_RECV, "ответ"),
            LogEvent(3, "", "system", LogT.NET_LOST, "wifi"),
        )
        val off = DevRules.forAdmin(ev, false)
        assertEquals("", off[0].text); assertEquals("", off[1].text); assertEquals("wifi", off[2].text)
        assertEquals("c", off[0].chat)
        assertEquals(ev, DevRules.forAdmin(ev, true))
    }
}
