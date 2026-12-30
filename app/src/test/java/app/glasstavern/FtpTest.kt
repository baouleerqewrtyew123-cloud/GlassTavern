package app.glasstavern

import app.glasstavern.FtpRules.Act
import org.junit.Assert.*
import org.junit.Test

class FtpTest {
    @Test fun twoWayDecisions() {
        assertEquals(Act.UPLOAD, FtpRules.decide(0, false, false, false, false))
        assertEquals(Act.NONE, FtpRules.decide(0, false, true, false, false))
        assertEquals(Act.UPLOAD, FtpRules.decide(0, false, true, true, false))
        assertEquals(Act.DOWNLOAD, FtpRules.decide(0, false, true, false, true))
        assertEquals(Act.DOWNLOAD, FtpRules.decide(0, false, true, true, true))   // конфликт: сервер
        assertEquals(Act.UPLOAD, FtpRules.decide(0, true, true, true, true))      // конфликт: телефон
    }

    @Test fun oneWayModes() {
        assertEquals(Act.UPLOAD, FtpRules.decide(1, false, true, true, true))
        assertEquals(Act.NONE, FtpRules.decide(1, false, true, false, true))
        assertEquals(Act.DOWNLOAD, FtpRules.decide(2, true, true, true, true))
        assertEquals(Act.NONE, FtpRules.decide(2, true, true, true, false))
        assertEquals(Act.NONE, FtpRules.decide(2, false, false, true, false))
    }

    @Test fun pathsAndNames() {
        assertEquals("/GlassTavern/a/b", FtpRules.dir(" GlassTavern//a/./../b "))
        assertEquals("/", FtpRules.dir(""))
        assertEquals("/x", FtpRules.join("/", "x"))
        assertEquals("/a/b/x.json", FtpRules.join("/a/b/", "x.json"))
        assertTrue(FtpRules.safeName("a1_b-2.png"))
        assertFalse(FtpRules.safeName("../evil")); assertFalse(FtpRules.safeName(".hidden")); assertFalse(FtpRules.safeName("a b"))
        assertEquals("glasstavern-backup.json", FtpRules.fileName("   "))
        assertEquals("a.json", FtpRules.fileName("a /.json"[0].toString() + ".json"))
    }

    @Test fun replyParsing() {
        assertEquals(19 * 256 + 137, FtpRules.pasvPort("227 Entering Passive Mode (1,2,3,4,19,137)."))
        assertEquals(6446, FtpRules.epsvPort("229 Entering Extended Passive Mode (|||6446|)"))
        assertNull(FtpRules.pasvPort("500 no")); assertNull(FtpRules.epsvPort("500 no"))
    }

    @Test fun sanitizeClamps() {
        val c = FtpRules.sanitize(FtpCfg(port = 0, tls = 9, mode = -1, keep = 99, timeoutSec = 1, autoMin = 0))
        assertEquals(1, c.port); assertEquals(1, c.tls); assertEquals(0, c.mode); assertEquals(20, c.keep); assertEquals(5, c.timeoutSec); assertEquals(1, c.autoMin)
    }
}
