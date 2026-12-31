package app.glasstavern

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Групповые чаты (1.13.0): один и тот же стиль интерфейса (минимализм / Liquid Glass / Frosted Glass),
 * максимум настроек — состав и порядок участников, режим выбора говорящего, личные инструкции,
 * веса, лимиты длины, цвета имён, общий промпт группы.
 */

private val MEMBER_COLORS = listOf(
    0xFF8FA8FFL, 0xFFFF7A9AL, 0xFF5BE3A0L, 0xFFFFC857L, 0xFFC79BFFL,
    0xFF4DD6E8L, 0xFFFF9A5BL, 0xFFF27AD4L, 0xFFB8C2D8L,
)

@Composable
private fun HintText(t: String) = Text(t, fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.6f), modifier = Modifier.padding(vertical = 3.dp))

@Composable
private fun SegChoice(options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    ChipRow { options.forEachIndexed { i, s -> Chip(s, i == selected) { onPick(i) } } }
}

@Composable
private fun ModeName(mode: String): String = when (mode) {
    "round" -> "По очереди"
    "random" -> "Случайно"
    "manual" -> "Вручную"
    else -> "Умный (решает модель)"
}

/** Редактор группового чата: [chatId] пуст — создание нового, иначе — настройки существующего. */
@Composable
fun GroupEditorScreen(chatId: String, nav: Nav, onBack: () -> Unit) {
    val vm = LocalVM.current
    val existing = if (chatId.isNotBlank()) vm.chat(chatId) else null
    var name by remember(chatId) { mutableStateOf(existing?.let { it.group.name.ifBlank { it.title } } ?: "") }
    var members by remember(chatId) { mutableStateOf(existing?.group?.members ?: emptyList()) }
    var mode by remember(chatId) { mutableStateOf(existing?.group?.mode ?: "smart") }
    var replyCount by remember(chatId) { mutableIntStateOf(existing?.group?.replyCount ?: 1) }
    var sysPrompt by remember(chatId) { mutableStateOf(existing?.group?.systemPrompt ?: "") }
    var pickPrompt by remember(chatId) { mutableStateOf(existing?.group?.pickPrompt ?: "") }
    var showNames by remember(chatId) { mutableStateOf(existing?.group?.showNames ?: true) }
    var colorFromAvatar by remember(chatId) { mutableStateOf(existing?.group?.colorFromAvatar ?: true) }
    var showPick by remember { mutableStateOf(false) }
    var expanded by remember(chatId) { mutableStateOf(setOf<String>()) }
    var hint by remember { mutableStateOf("") }

    fun cfg() = GroupCfg(
        name = name.trim(), members = members, mode = mode, replyCount = replyCount.coerceIn(1, 8),
        pickPrompt = pickPrompt, systemPrompt = sysPrompt, showNames = showNames, colorFromAvatar = colorFromAvatar,
    )

    fun persist() {
        if (existing != null && members.isNotEmpty()) {
            vm.chatSettings(chatId) { it.copy(title = name.trim().ifBlank { it.title }, group = cfg()) }
        }
    }

    fun addMember(id: String) {
        if (members.none { it.characterId == id }) members = members + GroupMember(characterId = id)
        persist()
    }

    fun removeMember(id: String) {
        members = members.filter { it.characterId != id }
        persist()
    }

    fun editMember(id: String, f: (GroupMember) -> GroupMember) {
        members = members.map { if (it.characterId == id) f(it) else it }
        persist()
    }

    fun moveMember(idx: Int, delta: Int) {
        val j = idx + delta
        if (idx in members.indices && j in members.indices) {
            val l = members.toMutableList()
            val t = l[idx]; l[idx] = l[j]; l[j] = t
            members = l
            persist()
        }
    }

    Page(if (existing == null) "Новый групповой чат" else "Настройки группы", onBack) {
        if (existing != null) {
            GButton("Открыть чат", { nav.stack[nav.stack.lastIndex] = ScChat(chatId) }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Chat)
            Spacer(Modifier.height(8.dp))
        }
        SectionTitle("НАЗВАНИЕ")
        Field("Название группы", name, { name = it; persist() })

        SectionTitle("УЧАСТНИКИ (${members.size})")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GButton("Добавить персонажа", { showPick = true }, Modifier.weight(1f), primary = true, icon = Icons.Filled.PersonAdd)
        }
        if (members.isEmpty()) HintText("Добавь хотя бы двух персонажей — они будут отвечать по выбранному ниже режиму.")
        members.forEachIndexed { idx, m ->
            val ch = vm.character(m.characterId)
            if (ch == null) return@forEachIndexed
            val open = m.characterId in expanded
            Glass(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Column(Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(ch.name, ch.avatar, 40.dp, ring = if (m.color != 0L) Color(m.color) else null)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(raw(ch.name), fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(if (m.enabled) "№${idx + 1} · отвечает" else "выключен", fontSize = 11.sp,
                                color = LocalContentColor.current.copy(alpha = 0.55f))
                        }
                        IconBtn(Icons.Filled.KeyboardArrowUp, { moveMember(idx, -1) }, size = 34.dp)
                        IconBtn(Icons.Filled.KeyboardArrowDown, { moveMember(idx, 1) }, size = 34.dp)
                        IconBtn(Icons.Filled.Tune, { expanded = if (open) expanded - m.characterId else expanded + m.characterId }, size = 34.dp)
                        IconBtn(Icons.Filled.Close, { removeMember(m.characterId) }, size = 34.dp)
                    }
                    GSwitch("Участвует в ответах", m.enabled) { on -> editMember(m.characterId) { it.copy(enabled = on) } }
                    if (open) {
                        GSlider("Вес при случайном выборе", m.weight, 0.05f..5f, { v -> editMember(m.characterId) { it.copy(weight = v) } }) { "×%.2f".format(it) }
                        GSlider("Лимит длины реплики (0 = без лимита)", m.maxChars.toFloat(), 0f..2000f, { v -> editMember(m.characterId) { it.copy(maxChars = (v / 50).toInt() * 50) } }) { if (it <= 0f) "нет" else "${it.toInt()} зн." }
                        Field("Личная инструкция в группе", m.instruction, { t -> editMember(m.characterId) { it.copy(instruction = t.take(600)) } }, lines = 2)
                        Text("Цвет имени", fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.6f))
                        ChipRow {
                            Chip("Авто", m.color == 0L) { editMember(m.characterId) { it.copy(color = 0L) } }
                            MEMBER_COLORS.forEach { c ->
                                Chip(" ", m.color == c) { editMember(m.characterId) { it.copy(color = c) } }
                            }
                        }
                    }
                }
            }
        }

        SectionTitle("РЕЖИМ ОТВЕТОВ")
        SegChoice(listOf("Умный (решает модель)", "По очереди", "Случайно", "Вручную"), listOf("smart", "round", "random", "manual").indexOf(mode).coerceAtLeast(0)) {
            mode = listOf("smart", "round", "random", "manual")[it]; persist()
        }
        HintText(when (mode) {
            "smart" -> "Перед каждой репликой модель коротко решает, кто из участников ответит следующим. Точнее, но добавляет один маленький запрос на реплику."
            "round" -> "Участники отвечают по очереди (порядок — список выше)."
            "random" -> "Говорящий выбирается случайно с учётом веса каждого участника."
            else -> "Ты сам выбираешь следующего говорящего в чате (чипсы над полем ввода); если не выбрал — отвечает следующий по очереди."
        })
        GSlider("Сколько участников отвечают на одно сообщение", replyCount.toFloat(), 1f..6f, { replyCount = it.toInt(); persist() }) { it.toInt().toString() }
        if (mode == "smart") {
            Field("Свой промпт выбора говорящего (необязательно)", pickPrompt, { pickPrompt = it; persist() }, lines = 2)
        }
        GSwitch("Показывать имена участников", showNames) { showNames = it; persist() }
        GSwitch("Цвет имени из аватарки", colorFromAvatar) { colorFromAvatar = it; persist() }

        SectionTitle("ПРОМПТ ГРУППЫ")
        Field("Общая сцена и правила (пусто = по умолчанию). Макросы {{char}} и {{user}} работают.", sysPrompt, { sysPrompt = it; persist() }, lines = 4)
        HintText("Каждому участнику в запрос добавляется его карточка, пресет и провайдер; остальным — префикс с именем и роль user, чтобы модель не путала, кто говорит.")

        Spacer(Modifier.height(14.dp))
        if (existing == null) {
            GButton("Создать групповой чат", {
                if (members.isEmpty()) hint = "Выбери хотя бы одного персонажа"
                else {
                    val id = vm.newGroupChat(name, members.map { it.characterId })
                    if (id.isBlank()) hint = "Не удалось создать чат (данные заперты паролем?)"
                    else {
                        vm.chatSettings(id) { it.copy(title = name.trim().ifBlank { it.title }, group = cfg()) }
                        nav.stack[nav.stack.lastIndex] = ScChat(id)
                    }
                }
            }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Group)
            if (hint.isNotBlank()) Text(raw(hint), fontSize = 13.sp, color = Color(0xFFFF6B6B), modifier = Modifier.padding(top = 6.dp))
        } else {
            GButton("Сохранить и закрыть", { persist(); onBack() }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Check)
        }
    }

    if (showPick) {
        val chosen = members.map { it.characterId }.toSet()
        Sheet({ showPick = false }) {
            Text("Кого добавить в группу?", Modifier.padding(horizontal = 18.dp, vertical = 6.dp), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp)) {
                if (vm.data.characters.isEmpty()) HintText("Сначала создай или импортируй персонажей на вкладке «Персонажи».")
                vm.data.characters.forEach { c ->
                    val on = c.id in chosen
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                            .background(LocalContentColor.current.copy(alpha = if (on) 0.10f else 0.04f))
                            .clickable { if (on) removeMember(c.id) else addMember(c.id) }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Avatar(c.name, c.avatar, 40.dp)
                        Text(raw(c.name), Modifier.weight(1f).padding(horizontal = 10.dp), fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Icon(if (on) Icons.Filled.CheckCircle else Icons.Filled.AddCircleOutline, null,
                            tint = if (on) Color(LocalLook.current.accent) else LocalContentColor.current.copy(alpha = 0.5f))
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}
