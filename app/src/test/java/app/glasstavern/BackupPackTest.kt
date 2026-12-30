package app.glasstavern

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Версия 1.9.4: бэкап-архив с картинками и секретные темы. Чистая логика, без Android. */
class BackupPackTest {
    @Test
    fun backupRoundTripKeepsImages() {
        val dir = java.nio.file.Files.createTempDirectory("bk").toFile()
        File(dir, "a.jpg").writeBytes(byteArrayOf(1, 2, 3))
        File(dir, "b.png").writeBytes(byteArrayOf(9))
        val out = ByteArrayOutputStream()
        BackupPack.write(out, "{\"x\":1}", dir.listFiles()!!.toList())
        val bytes = out.toByteArray()
        assertTrue(BackupPack.isZip(bytes))
        val u = BackupPack.unpack(bytes)!!
        assertEquals("{\"x\":1}", u.json)
        assertEquals(2, u.images.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), u.images["a.jpg"])
        dir.deleteRecursively()
    }

    @Test
    fun oldJsonBackupIsNotZip() {
        assertFalse(BackupPack.isZip("{\"a\":1}".toByteArray()))
        assertFalse(BackupPack.isZip(ByteArray(0)))
    }

    @Test
    fun zipWithoutDataJsonIsRejected() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("avatars/x.png")); z.write(1); z.closeEntry() }
        assertNull(BackupPack.unpack(out.toByteArray()))
    }

    @Test
    fun unsafeImageNamesAreCleaned() {
        assertEquals("evil.png", BackupPack.safeName("../../evil.png"))
        assertEquals("evil.png", BackupPack.safeName("avatars\\..\\evil.png"))
        assertNull(BackupPack.safeName(".."))
        assertNull(BackupPack.safeName("avatars/"))
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("data.json")); z.write("{}".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("avatars/../../escape.png")); z.write(5); z.closeEntry()
        }
        val u = BackupPack.unpack(out.toByteArray())
        assertNotNull(u)
        assertEquals(setOf("escape.png"), u!!.images.keys)   // без путей: файл ляжет строго в avatars/
    }

    @Test
    fun calcAcceptsOnlyDigitsAndSigns() {
        assertEquals("12+3*4", SecretThemes.calcFilter("12+3*4"))
        assertEquals("12", SecretThemes.calcFilter("1a2б"))
        assertEquals("", SecretThemes.calcFilter("hello"))
        assertEquals("(2+2)=4", SecretThemes.calcFilter("(2+2)=4"))
    }

    @Test
    fun everySecretPaletteHasEnoughThemesAndIsReachable() {
        val groups = SecretThemes.ALL.map { it.group }
        assertEquals(groups.size, groups.toSet().size)           // у каждого секрета своя палитра
        for (s in SecretThemes.ALL) {
            val ids = Themes.ALL.filter { it.group == s.group }.map { it.id }
            assertTrue("палитра ${s.group}: нужно хотя бы 2 темы", ids.size >= 2)
            val sec = ArchSecret(ids.toSet())
            var t = 0L
            var res = false
            for (id in ids) repeat(3) { t += 100; res = sec.tap(id, t) }
            assertTrue("секрет ${s.id} не открывается", res)
        }
    }

    @Test
    fun otherPaletteBreaksTheStreak() {
        val pink = Themes.ALL.filter { it.group == "pink" }.map { it.id }
        val sec = ArchSecret(pink.toSet())
        var t = 0L
        sec.tap(pink[0], 100); sec.tap(pink[0], 200)
        sec.tap("forest", 300)                                    // тема другой палитры обрывает серию
        sec.tap(pink[0], 400)
        assertTrue(sec.done.isEmpty())
    }

    @Test
    fun secretLookOverlayKeepsUserSettings() {
        val base = Look(msgFont = 20, lang = "en", wallpaper = "w.jpg")
        for (s in SecretThemes.ALL) {
            val l = SecretThemes.look(base.copy(secret = s.id))
            assertEquals(20, l.msgFont); assertEquals("en", l.lang); assertEquals("w.jpg", l.wallpaper)
        }
        assertEquals(0xFF000000L, SecretThemes.look(base.copy(secret = "matrix")).solidBg)
        assertEquals(0xFFC0C0C0L, SecretThemes.look(base.copy(secret = "win95")).solidBg)
        assertEquals(base, SecretThemes.look(base))               // без секрета ничего не меняется
    }
}
