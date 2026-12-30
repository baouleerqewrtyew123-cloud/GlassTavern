package app.glasstavern

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val FAINT: Color @Composable get() = LocalContentColor.current.copy(alpha = 0.6f)
private val NOTE_RED = Color(0xFFFF5B5B)
private val NOTE_GREEN = Color(0xFF4CC38A)

/** Цвета категорий. Цвет выбирается по названию, поэтому одна и та же категория всегда одного цвета; без категории — цвет акцента темы. */
private val CAT_COLORS = listOf(
    Color(0xFF7A8CFF), Color(0xFFD07AFF), Color(0xFF4CC38A), Color(0xFFE0A93B),
    Color(0xFFFF6A3D), Color(0xFF3DB9FF), Color(0xFFFF6FA5), Color(0xFF9AD84C),
)

@Composable
private fun tintOf(category: String): Color {
    val c = category.trim().lowercase()
    return if (c.isEmpty()) Color(LocalLook.current.accent) else CAT_COLORS[(c.hashCode() and 0x7fffffff) % CAT_COLORS.size]
}

// ------------------------------------------------------------------ мелкие элементы стиля

@Composable
private fun GradBadge(icon: ImageVector, size: Dp = 42.dp) {
    val look = LocalLook.current
    Box(
        Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(Color(look.accent), Color(look.accent2)))),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(size * 0.52f), tint = Color.White) }
}

@Composable
private fun Pill(text: String, color: Color, icon: ImageVector? = null) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).background(color.copy(alpha = 0.16f)).border(1.dp, color.copy(alpha = 0.35f), shape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(11.dp), tint = color); Spacer(Modifier.width(4.dp)) }
        Text(text, fontSize = 10.5.sp, color = color, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Категория, для кого доступна, сколько раз использована. */
@Composable
private fun NotePills(n: NoteItem, tint: Color, modifier: Modifier = Modifier) {
    val vm = LocalVM.current
    val faint = LocalContentColor.current.copy(alpha = 0.75f)
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (n.category.isNotBlank()) Pill(raw(n.category.trim()), tint)
        if (n.characterIds.isEmpty()) Pill(tr("Все персонажи"), faint, Icons.Filled.Public)
        else Pill(raw(n.characterIds.joinToString(", ") { vm.character(it)?.name ?: tr("(удалён)") }), faint, Icons.Filled.Person)
        if (n.uses > 0) Pill(raw("×" + n.uses), faint, Icons.Filled.Bolt)
    }
}

/** Карточка со светящейся полосой слева цвета категории. */
@Composable
private fun AccentCard(tint: Color, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    Glass(modifier, onClick = onClick) {
        Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(Brush.verticalGradient(listOf(tint, tint.copy(alpha = 0.25f)))))
            content()
        }
    }
}

@Composable
private fun StatTile(value: String, label: String, tint: Color, modifier: Modifier = Modifier) {
    Glass(modifier, alpha = 0.2f) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(raw(value), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = tint)
            Text(label, fontSize = 11.sp, color = FAINT, maxLines = 1)
        }
    }
}

@Composable
private fun SearchPill(q: String, onChange: (String) -> Unit) {
    val look = LocalLook.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).glass(alpha = look.glassAlpha).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = FAINT)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (q.isEmpty()) Text("Поиск по названию, тексту, категории", fontSize = 14.sp, color = FAINT, maxLines = 1)
            BasicTextField(
                q, onChange, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = TextStyle(color = LocalContentColor.current, fontSize = 15.sp),
                cursorBrush = SolidColor(Color(look.accent)),
            )
        }
        if (q.isNotEmpty()) IconBtn(Icons.Filled.Close, { onChange("") }, size = 28.dp)
    }
}

@Composable
private fun CheckDot(on: Boolean, tint: Color) {
    val look = LocalLook.current
    val fill by animateColorAsState(if (on) tint else Color.Transparent, tween(look.ms(180)), label = "noteDot")
    val s by animateFloatAsState(if (on) 1f else 0f, tween(look.ms(180)), label = "noteCheck")
    Box(
        Modifier.size(24.dp).clip(CircleShape).background(fill)
            .border(1.5.dp, if (on) tint else LocalContentColor.current.copy(alpha = 0.35f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.Check, null, Modifier.size(15.dp).scale(s), tint = Color.White) }
}

// ------------------------------------------------------------------ панель в менеджере плагинов

/** Панель плагина в менеджере плагинов: счётчики и вход в управление заметками. Общие настройки рисует менеджер. */
@Composable
fun NotesPanel() {
    val vm = LocalVM.current
    val look = LocalLook.current
    var open by remember { mutableStateOf(false) }
    val notes = vm.data.notes
    val used = vm.data.plugins[NotesPlugin.ID]?.uses ?: 0
    val cats = notes.map { it.category.trim() }.filter { it.isNotEmpty() }.distinct().size
    Column(Modifier.padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatTile(notes.size.toString(), tr("Заметок"), Color(look.accent), Modifier.weight(1f))
            StatTile(cats.toString(), tr("Категорий"), Color(look.accent2), Modifier.weight(1f))
            StatTile(used.toString(), tr("Использований"), NOTE_GREEN, Modifier.weight(1f))
        }
        OrphanNotesCard()
        GButton("Управление заметками", { open = true }, Modifier.fillMaxWidth().padding(top = 8.dp), primary = true, icon = Icons.Filled.Edit)
    }
    if (open) NotesManager { open = false }
}

// ------------------------------------------------------------------ менеджер

/** Полноэкранное управление: поиск, категории, создание, правка, удаление. */
@Composable
fun NotesManager(onClose: () -> Unit) {
    val vm = LocalVM.current
    val look = LocalLook.current
    var q by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<NoteItem?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<NoteItem?>(null) }
    val notes = vm.data.notes
    val cats = notes.map { it.category.trim() }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }
    // выбранная категория могла исчезнуть после правки или удаления
    val activeCat = cat?.takeIf { it in cats }
    val shown = notes
        .filter { n -> activeCat == null || n.category.trim() == activeCat }
        .filter { n -> q.isBlank() || n.title.contains(q, true) || n.text.contains(q, true) || n.category.contains(q, true) }
        .sortedByDescending { it.updated }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                TopBar("Заметки", onClose) { IconBtn(Icons.Filled.Add, { creating = true }) }
                if (notes.isEmpty()) NotesEmpty { creating = true }
                else {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatTile(notes.size.toString(), tr("Заметок"), Color(look.accent), Modifier.weight(1f))
                            StatTile(cats.size.toString(), tr("Категорий"), Color(look.accent2), Modifier.weight(1f))
                            StatTile(notes.sumOf { it.uses }.toString(), tr("Использований"), NOTE_GREEN, Modifier.weight(1f))
                        }
                        SearchPill(q) { q = it }
                        if (cats.isNotEmpty()) ChipRow {
                            Chip(raw(tr("Все") + " · " + notes.size), activeCat == null) { cat = null }
                            cats.forEach { c -> Chip(raw(c + " · " + notes.count { it.category.trim() == c }), activeCat == c) { cat = c } }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (shown.isEmpty()) {
                            Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                GradBadge(Icons.Filled.Search, 56.dp)
                                Text("Ничего не найдено", Modifier.padding(top = 12.dp), fontWeight = FontWeight.SemiBold)
                            }
                        } else LazyColumn(
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 96.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(shown, key = { it.id }) { n -> NoteCard(n, { editing = n }, { deleting = n }) }
                        }
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(16.dp).size(56.dp).clip(CircleShape)
                                .background(Brush.linearGradient(listOf(Color(look.accent), Color(look.accent2))))
                                .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                                .clickable { creating = true },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Add, null, Modifier.size(28.dp), tint = Color.White) }
                    }
                }
            }
        }
    }
    if (creating) NoteEditorDialog(null, cats, { vm.saveNote(it); creating = false }, { creating = false })
    editing?.let { n -> NoteEditorDialog(n, cats, { vm.saveNote(it); editing = null }, { editing = null }) }
    deleting?.let { n ->
        ConfirmDialog("Удалить заметку?", "Заметка будет удалена безвозвратно.", { vm.deleteNote(n.id); deleting = null }, { deleting = null })
    }
}

@Composable
private fun NotesEmpty(onCreate: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        GradBadge(Icons.Filled.Description, 76.dp)
        Text("Заметок пока нет", Modifier.padding(top = 16.dp), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Text("Заметка — готовый текст (факт, стиль, напоминание), который можно отправить ИИ вместе с сообщением.",
            fontSize = 13.sp, color = FAINT, modifier = Modifier.padding(top = 8.dp, bottom = 18.dp))
        GButton("Создать заметку", onCreate, icon = Icons.Filled.Add, primary = true)
    }
}

@Composable
private fun NoteCard(n: NoteItem, onEdit: () -> Unit, onDelete: () -> Unit) {
    val tint = tintOf(n.category)
    AccentCard(tint, Modifier.fillMaxWidth(), onEdit) {
        Column(Modifier.weight(1f).padding(start = 12.dp, top = 10.dp, bottom = 10.dp)) {
            Text(raw(n.label().ifBlank { "—" }), fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(raw(n.text.trim()), Modifier.padding(top = 3.dp), fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                color = LocalContentColor.current.copy(alpha = 0.8f))
            NotePills(n, tint, Modifier.padding(top = 8.dp))
        }
        IconBtn(Icons.Filled.Delete, onDelete, Modifier.padding(top = 2.dp, end = 2.dp), tint = NOTE_RED.copy(alpha = 0.85f), size = 38.dp)
    }
}

// ------------------------------------------------------------------ редактор

/** Создание и правка заметки. Текст заметки обязателен; название и категория — нет. */
@Composable
fun NoteEditorDialog(initial: NoteItem?, categories: List<String>, onSave: (NoteItem) -> Unit, onDismiss: () -> Unit) {
    val vm = LocalVM.current
    var title by remember { mutableStateOf(initial?.title.orEmpty()) }
    var text by remember { mutableStateOf(initial?.text.orEmpty()) }
    var cat by remember { mutableStateOf(initial?.category.orEmpty()) }
    var chars by remember { mutableStateOf(initial?.characterIds.orEmpty()) }
    var err by remember { mutableStateOf(false) }
    GAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = panelFill(), tonalElevation = 0.dp,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GradBadge(if (initial == null) Icons.Filled.Add else Icons.Filled.Edit, 36.dp)
                Spacer(Modifier.width(12.dp))
                Text(if (initial == null) "Новая заметка" else "Редактирование заметки", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Field("Название (необязательно)", title, { title = it })
                Field("Текст заметки", text, { text = it; err = false }, lines = 5, maxLines = 12)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (err) Text("Текст заметки не может быть пустым", Modifier.weight(1f), color = NOTE_RED, fontSize = 12.sp)
                    else Spacer(Modifier.weight(1f))
                    Text(raw("~" + Tok.est(text) + " " + tr("ток.") + " · " + text.length), fontSize = 11.sp, color = FAINT)
                }
                SectionTitle("Категория")
                Field("Категория (необязательно)", cat, { cat = it })
                if (categories.isNotEmpty()) ChipRow {
                    categories.forEach { c -> Chip(raw(c), cat.trim() == c) { cat = if (cat.trim() == c) "" else c } }
                }
                SectionTitle("Доступна")
                ChipRow {
                    Chip("Всем персонажам", chars.isEmpty()) { chars = emptyList() }
                    vm.data.characters.forEach { c -> Chip(raw(c.name), c.id in chars) { chars = if (c.id in chars) chars - c.id else chars + c.id } }
                }
            }
        },
        confirmButton = {
            GButton("Сохранить", {
                if (text.isBlank()) err = true
                else onSave((initial ?: NoteItem()).copy(title = title.trim(), text = text.trim(), category = cat.trim(), characterIds = chars, updated = System.currentTimeMillis()))
            }, primary = true, icon = Icons.Filled.Check)
        },
        dismissButton = { GButton("Отмена", onDismiss) },
    )
}

// ------------------------------------------------------------------ выбор перед отправкой

/** Одна заметка в списке выбора: анимированная отметка, цвет категории, кнопка правки. */
@Composable
private fun PickRow(n: NoteItem, on: Boolean, onToggle: () -> Unit, onEdit: () -> Unit) {
    val look = LocalLook.current
    val tint = tintOf(n.category)
    val shape = RoundedCornerShape((look.corner * 0.7f).dp)
    val line = if (look.dark) Color.White else Color.Black
    val bg by animateColorAsState(if (on) tint.copy(alpha = 0.18f) else line.copy(alpha = 0.04f), tween(look.ms(200)), label = "noteBg")
    val bd by animateColorAsState(if (on) tint.copy(alpha = 0.85f) else line.copy(alpha = 0.12f), tween(look.ms(200)), label = "noteBd")
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(shape).background(bg).border(1.dp, bd, shape)
            .clickable(onClick = onToggle).padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CheckDot(on, tint)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(raw(n.label().ifBlank { "—" }), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(raw(n.text.trim()), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = FAINT)
            NotePills(n, tint, Modifier.padding(top = 5.dp))
        }
        IconBtn(Icons.Filled.Edit, onEdit, size = 36.dp)
    }
}

/** Выбор заметок перед отправкой (строка в листе плагинов чата). */
@Composable
fun NotesPicker(chatId: String) {
    val vm = LocalVM.current
    val look = LocalLook.current
    val chat = vm.chat(chatId) ?: return
    val avail = vm.data.notes.filter { it.availableFor(chat.characterId) }
    val cats = avail.map { it.category.trim() }.filter { it.isNotEmpty() }.distinct().sortedBy { it.lowercase() }
    var cat by remember { mutableStateOf<String?>(null) }
    var q by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<NoteItem?>(null) }
    var showPrev by remember { mutableStateOf(false) }
    val activeCat = cat?.takeIf { it in cats }
    val sel = PluginPending.notes[chatId].orEmpty()
    val chosen = NotesPlugin.selected(vm, chat.characterId, sel)
    val preview = if (chosen.isEmpty()) "" else NotesPlugin.render(vm, chosen)

    fun toggle(id: String) {
        PluginPending.notes[chatId] = if (id in sel) sel.filter { it != id } else (sel + id).distinct()
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        GradBadge(Icons.Filled.Description, 38.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Заметки для этого сообщения", fontWeight = FontWeight.SemiBold)
            Text("Уйдут ИИ отдельным блоком. Твой текст не меняется.", fontSize = 11.sp, color = FAINT)
        }
        IconBtn(Icons.Filled.Add, { creating = true })
    }
    if (avail.size > 5) SearchPill(q) { q = it }
    if (cats.isNotEmpty()) ChipRow {
        Chip(raw(tr("Все") + " · " + avail.size), activeCat == null) { cat = null }
        cats.forEach { c -> Chip(raw(c + " · " + avail.count { it.category.trim() == c }), activeCat == c) { cat = c } }
    }
    val list = avail
        .filter { activeCat == null || it.category.trim() == activeCat }
        .filter { q.isBlank() || it.title.contains(q, true) || it.text.contains(q, true) || it.category.contains(q, true) }
        .sortedByDescending { it.updated }
    if (avail.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Для этого персонажа заметок нет. Создай новую кнопкой «+» или в менеджере плагинов.", fontSize = 13.sp, color = FAINT)
        }
    }
    list.forEach { n -> PickRow(n, n.id in sel, { toggle(n.id) }, { editing = n }) }
    if (avail.isNotEmpty() && list.isEmpty()) Text("Ничего не найдено", Modifier.padding(vertical = 12.dp), fontSize = 13.sp, color = FAINT)

    if (chosen.isNotEmpty()) {
        val accent = Color(look.accent)
        Glass(Modifier.fillMaxWidth().padding(top = 10.dp), alpha = 0.3f) {
            Column(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 8.dp, end = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pill(raw(tr("Выбрано") + ": " + chosen.size), accent, Icons.Filled.Check)
                    Spacer(Modifier.width(6.dp))
                    Pill(raw("~" + Tok.est(preview) + " " + tr("ток.")), accent)
                    Spacer(Modifier.weight(1f))
                    IconBtn(if (showPrev) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, { showPrev = !showPrev }, size = 34.dp)
                    IconBtn(Icons.Filled.Close, { PluginPending.notes.remove(chatId) }, size = 34.dp)
                }
                AnimatedVisibility(showPrev, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Text(raw(preview), Modifier.padding(top = 4.dp, end = 8.dp, bottom = 4.dp), fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.85f))
                }
            }
        }
    }
    if (creating) NoteEditorDialog(null, cats, { vm.saveNote(it); creating = false }, { creating = false })
    editing?.let { n -> NoteEditorDialog(n, cats, { vm.saveNote(it); editing = null }, { editing = null }) }
}
