package app.glasstavern

import org.junit.Assert.*
import kotlinx.serialization.decodeFromString
import org.junit.Test

/** Скачивание чатов из панели администратора: форматы, имена файлов, ZIP, обратный импорт в SillyTavern-формате (без Android). */
class ChatExportTest {
    private val chat = SharedChat(
        id = "abcdef123456", title = "Чат", character = "Лис", persona = "Аня", updated = 1717600000000L,
        messages = listOf(
            SharedMsg("assistant", "Привет, *путник*!", 1717600000000L, 1, "m1"),
            SharedMsg("user", "Привет, Лис\nкак дела?", 1717600060000L, 2, "m2"),
        ),
        context = "секретная карточка", charAvatar = "AAAA", personaAvatar = "BBBB",
    )

    @Test fun txtAndMdContainNamesNumbersAndText() {
        val t = ChatExport.txt(chat)
        assertTrue(t.contains("#1 Лис")); assertTrue(t.contains("#2 Аня")); assertTrue(t.contains("Привет, Лис\nкак дела?"))
        val m = ChatExport.md(chat)
        assertTrue(m.startsWith("# Лис × Аня")); assertTrue(m.contains("**Аня**"))
    }

    @Test fun jsonDropsCardAndAvatarsAndRoundTrips() {
        val txt = ChatExport.jsonText(chat)
        assertFalse(txt.contains("секретная карточка")); assertFalse(txt.contains("AAAA"))
        val back = json.decodeFromString<SharedChat>(txt)
        assertEquals(chat.messages, back.messages); assertEquals("Лис", back.character)
    }

    @Test fun sillyTavernExportImportsBackWithOurImporter() {
        val p = STChat.parse(ChatExport.st(chat).toByteArray())!!
        assertEquals("Аня", p.userName); assertEquals("Лис", p.charName)
        assertEquals(listOf("Привет, *путник*!", "Привет, Лис\nкак дела?"), p.messages.map { it.text })
        assertEquals(listOf("assistant", "user"), p.messages.map { it.role })
        assertEquals(1717600000000L, p.messages[0].time)   // в формате ST миллисекунды сохраняются
    }

    @Test fun fileNamesAreSafe() {
        assertEquals("a_b_c", ChatExport.safeName("a/b\\c"))
        assertEquals("chat", ChatExport.safeName("..."))
        assertEquals("chat", ChatExport.safeName(""))
        assertTrue(ChatExport.safeName("x".repeat(300)).length <= 60)
        assertEquals("Лис-abcdef12.md", ChatExport.fileName(chat, ChatExport.Fmt.MD))
    }

    @Test fun zipHasOneFilePerChatAndNeverOverwritesSameNames() {
        val bo = java.io.ByteArrayOutputStream()
        ChatExport.zip(bo, listOf("Клиент А" to listOf(chat, chat), "Клиент Б" to listOf(chat)), ChatExport.Fmt.TXT)
        val names = ArrayList<String>()
        java.util.zip.ZipInputStream(bo.toByteArray().inputStream()).use { z -> var e = z.nextEntry; while (e != null) { names.add(e.name); e = z.nextEntry } }
        assertEquals(3, names.size); assertEquals(3, names.toSet().size)
        assertTrue(names.all { it.startsWith("Клиент А/") || it.startsWith("Клиент Б/") })
        // один клиент — без папок
        val one = java.io.ByteArrayOutputStream()
        ChatExport.zip(one, listOf("Клиент А" to listOf(chat)), ChatExport.Fmt.JSON)
        java.util.zip.ZipInputStream(one.toByteArray().inputStream()).use { z -> assertFalse(z.nextEntry!!.name.contains('/')) }
    }
}
