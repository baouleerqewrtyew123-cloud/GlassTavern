package app.glasstavern

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Плагин «Режиссёр» (builtin.director).
 *
 * Пользователь пишет короткую команду («Сделай сальто»), и ИИ выполняет её в ближайшем ответе, а потом несколько ответов
 * подряд развивает сюжет в этом направлении. Команда уходит модели скрытой OOC-вставкой (как монетка и сделка с дьяволом)
 * и в текст сообщения не попадает.
 *
 * Состояние «направление ещё активно» нигде отдельно не хранится: оно считается по истории чата (метка вставки у сообщения
 * пользователя + число ответов после него). Поэтому перегенерация, свайпы, ветки и перезапуск приложения работают без
 * дополнительного кода. Единственное, что хранится отдельно, — маркер «остановлено» и список недавних команд.
 *
 * Точки подключения к остальному коду (по одной-две строки): PluginRegistry.init, PluginKit (consume, injects,
 * PluginPending), injectLabel (ChatTools.kt) и ComposerToolButtons-ряд в ChatUI.kt.
 */

// ------------------------------------------------------------------ чистая логика (без Android, проверяется юнит-тестами)

object DirectorLogic {
    const val MAX_LEN = 500
    const val MAX_TURNS = 10

    val STRENGTHS = listOf("soft", "firm", "strict")
    val STRENGTH_NAME = mapOf("soft" to "Мягко", "firm" to "Чётко", "strict" to "Строго")
    val TARGETS = listOf("char", "story")
    val TARGET_NAME = mapOf("char" to "Персонаж", "story" to "Сюжет")
    val TURN_OPTIONS = listOf(1, 2, 3, 5, 8)
    val IDEAS = listOf(
        "Сделай сальто", "Подойди и обними", "Начни погоню", "Раскрой свой секрет",
        "В комнату неожиданно входит незнакомец", "Резко смени тему и пошути",
    )

    fun strengthCode(name: String) = STRENGTH_NAME.entries.firstOrNull { it.value == name }?.key ?: "firm"
    fun targetCode(name: String) = TARGET_NAME.entries.firstOrNull { it.value == name }?.key ?: "char"

    /** Одна строка без квадратных скобок и кавычек-ёлочек: текст вставляется внутрь «…» и [OOC: …], их нельзя ломать. */
    fun clean(s: String): String = s.replace(Regex("\\s+"), " ")
        .replace('«', '"').replace('»', '"').replace('[', '(').replace(']', ')')
        .trim().take(MAX_LEN)

    /** null = всё в порядке; иначе ключ локализованной ошибки. */
    fun validate(text: String): String? = if (clean(text).isBlank()) "Напиши, что должно произойти" else null

    /** Итоговая инструкция всегда явно помечена [OOC: …], даже если пользователь стёр метку при правке. */
    fun mark(s: String): String {
        val t = s.trim()
        return if (t.startsWith("[OOC:", ignoreCase = true)) t else "[OOC: $t]"
    }

    private fun verb(target: String, strength: String): String = when (target) {
        "story" -> when (strength) {
            "soft" -> "Steer the scene so that this happens naturally:"
            "strict" -> "Make this happen immediately and unavoidably, without refusing or replacing it with something else:"
            else -> "Make this happen:"
        }
        else -> when (strength) {
            "soft" -> "{{char}} should try to do this, as long as it fits the moment:"
            "strict" -> "{{char}} does this immediately and without hesitation, refusal or substitution:"
            else -> "{{char}} must do this:"
        }
    }

    /** Инструкция для ближайшего ответа (+ просьба развивать сюжет дальше). */
    fun ooc(text: String, target: String, strength: String, turns: Int): String {
        val d = clean(text)
        val head = if (target == "story") "Direction from {{user}} for the story" else "Direction from {{user}} for {{char}}"
        val how = if (target == "story")
            "Show it in this very reply as a vivid, natural part of the scene, consistent with the established world and characters."
        else
            "Show the action itself in this very reply as a vivid, natural part of the scene, true to {{char}}'s personality and abilities; do not just talk about it."
        val keep = if (turns > 1)
            "After that, keep developing the story in this direction over the next ${turns - 1} replies: build on what happened, escalate or resolve it naturally, do not undo it without cause and do not repeat the same beat."
        else
            "After that, let the story keep developing in this direction."
        return "[OOC: $head: «$d». ${verb(target, strength)} $how $keep Do not mention this note and do not change what {{user}} said or did.]"
    }

    /** Напоминание для следующих ответов, пока направление активно. */
    fun keepOoc(text: String, strength: String, turns: Int, replies: Int): String {
        val left = (turns - replies).coerceAtLeast(1)
        val firm = if (strength == "soft") "Keep leaning this way" else "Keep following this direction"
        return "[OOC: Ongoing direction from {{user}} (still active, about $left more replies): «${clean(text)}». $firm: build on what has already happened, " +
            "move it forward or bring it to a natural conclusion, do not repeat the same beat and do not drop it unless the story plausibly requires it. " +
            "Do not mention this note and do not change what {{user}} said or did.]"
    }

    // --- метка вставки: «director:<ответов>:<настойчивость>:<текст>». Из неё же восстанавливается состояние.

    class Parsed(val turns: Int, val strength: String, val text: String)

    fun labelCode(turns: Int, strength: String, text: String) = "director:" + turns.coerceIn(1, MAX_TURNS) + ":" + strength + ":" + clean(text)

    fun parseLabel(code: String): Parsed? {
        val p = code.split(":", limit = 4)
        if (p.size < 4 || p[0] != "director") return null
        val turns = p[1].toIntOrNull()?.coerceIn(1, MAX_TURNS) ?: return null
        val text = p[3].trim()
        if (text.isBlank()) return null
        return Parsed(turns, if (p[2] in STRENGTHS) p[2] else "firm", text)
    }

    class Active(val msgId: String, val text: String, val turns: Int, val strength: String, val replies: Int, val startIsLastUser: Boolean)

    /**
     * Активное направление по истории (messages — только то, что видит запрос).
     * Берётся последнее сообщение пользователя с вставкой «Режиссёра». Направление закончилось, если после него уже было
     * [turns] ответов, или если оно остановлено вручную (stopId = id этого сообщения).
     */
    fun active(msgs: List<Message>, stopId: String?): Active? {
        val start = msgs.indexOfLast { m -> m.role == "user" && m.inject.any { it.plugin == DirectorPlugin.ID && it.label.startsWith("director:") } }
        if (start < 0) return null
        val m = msgs[start]
        if (m.id == stopId) return null
        val label = m.inject.first { it.plugin == DirectorPlugin.ID && it.label.startsWith("director:") }.label
        val p = parseLabel(label) ?: return null
        val replies = msgs.drop(start + 1).count { it.role == "assistant" && it.text.isNotBlank() }
        if (replies >= p.turns) return null
        val lastUser = msgs.indexOfLast { it.role == "user" }
        return Active(m.id, p.text, p.turns, p.strength, replies, startIsLastUser = lastUser == start)
    }
}

// ------------------------------------------------------------------ выбор «до отправки»

class DirectorDraft(
    val chatId: String, val text: String, val target: String, val strength: String, val turns: Int, val ooc: String,
    val time: Long = System.currentTimeMillis(),
)

/** Только в памяти и по id чата, как у монетки и сделки: живёт не дольше PendingRules.TTL_MS, забирается ровно один раз при отправке. */
object DirectorPending {
    val map = mutableStateMapOf<String, DirectorDraft>()
    fun freshFor(chatId: String, now: Long = System.currentTimeMillis()): DirectorDraft? =
        map[chatId]?.takeIf { PendingRules.isFresh(it.time, now) }
}

// ------------------------------------------------------------------ плагин

object DirectorPlugin {
    const val ID = "builtin.director"
    private const val SEP = "\u001E"

    val manifest = PluginManifest(
        id = ID, name = "Режиссёр", version = "1.0.0", author = "GlassTavern",
        description = "Направляй ИИ коротким текстом, например «Сделай сальто». Персонаж выполнит это в ближайшем ответе, а ИИ продолжит развивать сюжет в этом направлении. Кнопка рядом с отправкой, команда уходит ИИ скрыто.",
        settings = listOf(
            PluginSettingDef("target", "Кто выполняет по умолчанию", "choice", "Персонаж", listOf("Персонаж", "Сюжет")),
            PluginSettingDef("strength", "Настойчивость по умолчанию", "choice", "Чётко", listOf("Мягко", "Чётко", "Строго")),
            PluginSettingDef("turns", "Сколько ответов держать направление (1–10)", "number", "3"),
            PluginSettingDef("historyMax", "Сколько недавних команд помнить", "number", "12"),
        ),
    )

    fun defTarget(vm: VM) = DirectorLogic.targetCode(vm.pluginSetting(manifest, "target"))
    fun defStrength(vm: VM) = DirectorLogic.strengthCode(vm.pluginSetting(manifest, "strength"))
    fun defTurns(vm: VM) = vm.pluginSetting(manifest, "turns").toIntOrNull()?.coerceIn(1, DirectorLogic.MAX_TURNS) ?: 3

    // --- недавние команды

    fun history(vm: VM): List<String> = vm.pluginSetting(manifest, "history").split(SEP).filter { it.isNotBlank() }

    private fun pushHistory(vm: VM, text: String) {
        val max = vm.pluginSetting(manifest, "historyMax").toIntOrNull()?.coerceIn(0, 50) ?: 12
        val t = DirectorLogic.clean(text)
        val list = (listOf(t) + history(vm).filter { it != t }).take(max)
        vm.setPluginSetting(ID, "history", list.joinToString(SEP))
    }

    fun clearHistory(vm: VM) = vm.setPluginSetting(ID, "history", "")

    // --- сборка и подтверждение

    /** Текст для предпросмотра: ровно то, что уйдёт модели (макросы {{user}}/{{char}} уже подставлены). */
    fun draft(vm: VM, chat: Chat, text: String, target: String, strength: String, turns: Int): String {
        val s = DirectorLogic.ooc(text.ifBlank { "…" }, target, strength, turns)
        val ch = vm.character(chat.characterId) ?: return s
        return Prompt.macros(s, ch, vm.personaFor(chat))
    }

    /** Подтверждение: выбор становится «ожидающим» для этого чата. Ничего не отправляется и не считается. null = успех. */
    fun confirm(vm: VM, chatId: String, text: String, target: String, strength: String, turns: Int, ooc: String): String? =
        PluginHooks.safe<String?>(ID, "Не удалось применить направление") {
            if (!vm.pluginEnabled(ID)) return@safe "Плагин выключен"
            DirectorLogic.validate(text)?.let { return@safe it }
            if (ooc.isBlank()) return@safe "Инструкция для ИИ пуста"
            if (vm.chat(chatId) == null) return@safe "Чат не найден"
            DirectorPending.map[chatId] = DirectorDraft(chatId, DirectorLogic.clean(text), target, strength, turns.coerceIn(1, DirectorLogic.MAX_TURNS), DirectorLogic.mark(ooc))
            null
        }

    /** Вызывается из PluginHooks.consume при отправке сообщения: забирает выбор один раз. Просроченное и выбор выключенного плагина отбрасываются. */
    fun consume(vm: VM, chatId: String): MsgInject? {
        val d = DirectorPending.map.remove(chatId)?.takeIf { PendingRules.isFresh(it.time, System.currentTimeMillis()) } ?: return null
        if (!vm.pluginEnabled(ID)) return null
        pushHistory(vm, d.text)
        vm.bumpStat(ID, "stat.used")
        vm.pluginUsed(ID)
        return MsgInject(ID, d.ooc, role = "system", after = true, label = DirectorLogic.labelCode(d.turns, d.strength, d.text))
    }

    /** Вставки «ещё активного» направления для следующих ответов. Для ответа на само сообщение с направлением не нужны: там работает основная вставка. */
    fun lingering(vm: VM, c: Chat, n: Int): List<CtxInject> = PluginHooks.safe<List<CtxInject>>(ID, emptyList()) {
        if (!vm.pluginEnabled(ID)) return@safe emptyList()
        val stop = vm.data.plugins[ID]?.values?.get("stop." + c.id)
        val a = DirectorLogic.active(c.messages.take(n), stop) ?: return@safe emptyList()
        if (a.startIsLastUser) return@safe emptyList()
        listOf(CtxInject(raw(tr("Плагин") + ": " + tr(manifest.name)), DirectorLogic.keepOoc(a.text, a.strength, a.turns, a.replies), depth = 0))
    }

    fun stop(vm: VM, chatId: String, msgId: String) = vm.setPluginSetting(ID, "stop.$chatId", msgId)

    /** Подпись под сообщением пользователя (вызывается из injectLabel). */
    fun chipLabel(code: String): String {
        val p = DirectorLogic.parseLabel(code) ?: return tr("Режиссёр")
        return tr("Режиссёр") + (if (p.turns > 1) " · ×" + p.turns else "")
    }
}

// ====================================================================== интерфейс

private val DIR_VIOLET = Color(0xFFB07CFF)

/**
 * Куда вынесены «быстрые» инструменты чата: true = кнопка рядом с отправкой, false = только в листе «Плагины» (кнопка-пазл).
 * Хранится как настройка служебной записи "ui.quick-tools". По умолчанию монетка и сделка рядом с отправкой (как раньше), «Режиссёр» только в листе.
 */
object QuickTools {
    private const val ID = "ui.quick-tools"
    const val COIN = "coin"
    const val DEVIL = "devil"
    const val DIRECTOR = "director"

    fun on(vm: VM, tool: String): Boolean =
        vm.data.plugins[ID]?.values?.get("quick.$tool")?.let { it == "true" } ?: (tool != DIRECTOR)

    fun set(vm: VM, tool: String, on: Boolean) = vm.setPluginSetting(ID, "quick.$tool", on.toString())

    /** Нужна ли кнопка-пазл: есть включённый инструмент, который не вынесен к отправке. */
    fun anyInSheet(vm: VM): Boolean =
        (vm.pluginEnabled(CoinPlugin.ID) && !on(vm, COIN)) ||
            (vm.pluginEnabled(DevilPlugin.ID) && !on(vm, DEVIL)) ||
            (vm.pluginEnabled(DirectorPlugin.ID) && !on(vm, DIRECTOR))
}

/** Кнопка рядом с отправкой. Видна, только если плагин включён и кнопка вынесена к отправке. Точка = есть выбор к отправке или активное направление. */
@Composable
fun DirectorToolButton(chatId: String, onOpen: () -> Unit) {
    val vm = LocalVM.current
    if (!vm.pluginEnabled(DirectorPlugin.ID) || !QuickTools.on(vm, QuickTools.DIRECTOR)) return
    val look = LocalLook.current
    val chat = vm.chat(chatId)
    val stop = vm.data.plugins[DirectorPlugin.ID]?.values?.get("stop.$chatId")
    val marked = DirectorPending.freshFor(chatId) != null || (chat != null && DirectorLogic.active(chat.messages, stop) != null)
    val shape = if (look.arch) RoundedCornerShape(4.dp) else CircleShape
    Box(
        Modifier.padding(end = 6.dp, bottom = 6.dp).size(34.dp).glass(if (look.arch) 4.dp else 50.dp, 0.3f).clip(shape).clickable(onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Movie, null, Modifier.size(20.dp), tint = DIR_VIOLET)
        if (marked) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(8.dp).background(Color(look.accent), CircleShape))
    }
}

@Composable
fun DirectorSheet(chatId: String, onDismiss: () -> Unit) {
    val vm = LocalVM.current
    val ctx = LocalContext.current
    val look = LocalLook.current
    val chat = vm.chat(chatId) ?: return
    val faint = LocalContentColor.current.copy(alpha = 0.6f)
    val pend = DirectorPending.freshFor(chatId)
    val stop = vm.data.plugins[DirectorPlugin.ID]?.values?.get("stop.$chatId")
    val act = DirectorLogic.active(chat.messages, stop)

    var text by remember { mutableStateOf(pend?.text ?: "") }
    var target by remember { mutableStateOf(pend?.target ?: DirectorPlugin.defTarget(vm)) }
    var strength by remember { mutableStateOf(pend?.strength ?: DirectorPlugin.defStrength(vm)) }
    var turns by remember { mutableStateOf(pend?.turns ?: DirectorPlugin.defTurns(vm)) }
    var edited by remember { mutableStateOf(false) }
    var ooc by remember { mutableStateOf("") }
    var showOoc by remember { mutableStateOf(false) }
    val auto = DirectorPlugin.draft(vm, chat, text, target, strength, turns)
    val shown = if (edited) ooc else auto
    val hist = DirectorPlugin.history(vm)
    fun toast(s: String) = Toast.makeText(ctx, tr(s), Toast.LENGTH_SHORT).show()

    Sheet(onDismiss) {
        Column(Modifier.heightIn(max = 700.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            // шапка
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(look.accent), Color(look.accent2)))),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Movie, null, Modifier.size(22.dp), tint = Color.White) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Режиссёр", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                    Text("Скажи, что должно произойти. ИИ сделает это и продолжит сюжет в эту сторону.", fontSize = 12.sp, color = faint)
                }
            }

            // состояние: активное направление / выбор к отправке
            if (act != null) {
                val left = (act.turns - act.replies).coerceAtLeast(0)
                Glass(Modifier.fillMaxWidth().padding(top = 12.dp), alpha = 0.3f) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Направление активно", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Color(look.accent))
                        Text(raw("«" + act.text.take(90) + (if (act.text.length > 90) "…" else "") + "»"), Modifier.padding(top = 2.dp), fontSize = 13.sp)
                        Text(raw(tr("Осталось ответов") + ": " + left), Modifier.padding(top = 2.dp), fontSize = 12.sp, color = faint)
                        GButton("Остановить направление", { DirectorPlugin.stop(vm, chatId, act.msgId); toast("Направление остановлено") },
                            Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.Filled.Stop)
                    }
                }
            }
            if (pend != null) {
                Glass(Modifier.fillMaxWidth().padding(top = 10.dp), alpha = 0.3f) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Готово к следующему сообщению", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Color(look.accent))
                        Text(raw("«" + pend.text.take(90) + (if (pend.text.length > 90) "…" else "") + "»"), Modifier.padding(top = 2.dp), fontSize = 13.sp)
                        GButton("Убрать выбор", { DirectorPending.map.remove(chatId); toast("Выбор убран") },
                            Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.Filled.Close)
                    }
                }
            }

            // команда
            Spacer(Modifier.height(10.dp))
            Field("Что должно произойти", text, { text = it.take(DirectorLogic.MAX_LEN) }, lines = 3, maxLines = 6)
            Text(raw(text.length.toString() + "/" + DirectorLogic.MAX_LEN), Modifier.align(Alignment.End), fontSize = 11.sp, color = faint)

            Text("Идеи", Modifier.padding(top = 6.dp), fontSize = 12.sp, color = faint)
            ChipRow { DirectorLogic.IDEAS.forEach { i -> Chip(raw(i), text == i) { text = i } } }
            if (hist.isNotEmpty()) {
                Text("Недавние", Modifier.padding(top = 4.dp), fontSize = 12.sp, color = faint)
                ChipRow { hist.forEach { h -> Chip(raw(if (h.length > 32) h.take(32) + "…" else h), text == h) { text = h } } }
            }

            // параметры
            SectionTitle("Кто выполняет")
            ChipRow { DirectorLogic.TARGETS.forEach { t -> Chip(DirectorLogic.TARGET_NAME[t] ?: t, target == t) { target = t } } }
            SectionTitle("Настойчивость")
            ChipRow { DirectorLogic.STRENGTHS.forEach { s -> Chip(DirectorLogic.STRENGTH_NAME[s] ?: s, strength == s) { strength = s } } }
            SectionTitle("Сколько ответов развивать сюжет в эту сторону")
            ChipRow { DirectorLogic.TURN_OPTIONS.forEach { t -> Chip(if (t == 1) tr("Только сейчас") else raw(t.toString()), turns == t) { turns = t } } }

            // инструкция
            Row(Modifier.fillMaxWidth().clickable { showOoc = !showOoc }.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Инструкция для ИИ (можно править)", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color(look.accent))
                Icon(if (showOoc) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, Modifier.size(22.dp), tint = faint)
            }
            if (showOoc) {
                Field("OOC-инструкция", shown, { ooc = it; edited = true }, lines = 5, maxLines = 12)
                if (edited) GButton("Вернуть автоматический текст", { edited = false; ooc = "" }, Modifier.fillMaxWidth(), icon = Icons.Filled.Refresh)
                Text("Эта инструкция уходит ИИ отдельно от твоего сообщения и в чате не показывается.", fontSize = 11.sp, color = faint, modifier = Modifier.padding(top = 4.dp))
            }

            // действие: только выбор к следующему сообщению, в чат ничего не отправляется
            Spacer(Modifier.height(12.dp))
            Text("Инструкция уйдёт ИИ скрыто вместе с твоим следующим сообщением. В тексте чата её не будет.", fontSize = 11.sp, color = faint, modifier = Modifier.padding(bottom = 6.dp))
            GButton("Применить к следующему сообщению", {
                val err = DirectorPlugin.confirm(vm, chatId, text, target, strength, turns, shown)
                if (err != null) Toast.makeText(ctx, tr(err), Toast.LENGTH_LONG).show()
                else { Toast.makeText(ctx, tr("Направление выбрано. Напиши сообщение и отправь его сам."), Toast.LENGTH_LONG).show(); onDismiss() }
            }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Check)
            if (hist.isNotEmpty()) GButton("Очистить недавние", { DirectorPlugin.clearHistory(vm); toast("Готово") }, Modifier.fillMaxWidth().padding(top = 6.dp), icon = Icons.Filled.Delete)
            Spacer(Modifier.height(4.dp))
        }
    }
}
