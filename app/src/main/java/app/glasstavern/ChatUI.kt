package app.glasstavern

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Лёгкая разметка: *курсив* и **жирный**, как в SillyTavern. */
fun styled(s: String, italic: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        if (s.startsWith("**", i)) {
            val e = s.indexOf("**", i + 2)
            if (e > 0) { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(i + 2, e)) }; i = e + 2; continue }
        }
        if (s[i] == '*') {
            val e = s.indexOf('*', i + 1)
            if (e > 0) { withStyle(SpanStyle(fontStyle = FontStyle.Italic, color = italic)) { append(s.substring(i + 1, e)) }; i = e + 1; continue }
        }
        append(s[i]); i++
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatScreen(chatId: String, nav: Nav, onBack: () -> Unit) {
    val vm = LocalVM.current
    val look = LocalLook.current
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val chat = vm.chat(chatId)
    val ch = chat?.let { vm.character(it.characterId) }
    if (chat == null || ch == null) { LaunchedEffect(Unit) { onBack() }; return }
    val user = vm.data.personas.firstOrNull { it.id == chat.personaId } ?: vm.persona
    val msgs = chat.messages
    SoundChatHost()   // плагин «Музыка и амбиент»: звук живёт, только пока открыт этот экран
    DisposableEffect(chatId) { vm.chatEntered(chatId); onDispose { vm.chatLeft(chatId) } }

    var input by remember(chatId) { mutableStateOf("") }
    var pending by remember(chatId) { mutableStateOf<List<Attachment>>(emptyList()) }
    var menuFor by remember { mutableStateOf<Message?>(null) }
    var editing by remember { mutableStateOf<Message?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var tailMode by remember { mutableStateOf(true) }   // режим выбора: true = нажатие выбирает это сообщение и всё ниже, false = по одному
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBranches by remember { mutableStateOf(false) }
    var showAttach by remember { mutableStateOf(false) }
    var confirmSel by remember { mutableStateOf(false) }
    var confirmChat by remember { mutableStateOf(false) }
    var viewImage by remember { mutableStateOf<String?>(null) }
    var showImp by remember { mutableStateOf(false) }
    var showPlug by remember { mutableStateOf(false) }
    var showCoin by remember { mutableStateOf(false) }
    var showDevil by remember { mutableStateOf(false) }
    var showDir by remember { mutableStateOf(false) }
    // что реально уходит в модель: старые сообщения вне контекста помечаются в списке, а не пропадают молча.
    // Ключи — только то, от чего зависит сборка: раньше remember(vm.data) пересобирал промпт на любое изменение данных
    // (отметка «прочитано», стриминг, плагины) и это было заметно на длинных чатах.
    val ctxAsm = remember(chatId, chat.messages, chat.note, chat.gen, chat.model, chat.providerId, chat.group, ch,
        vm.data.note, vm.data.look.showEmotions, vm.data.look.emotionMode, vm.data.plugins) { vm.assemble(chatId) }
    val boundary = if (ctxAsm != null && ctxAsm.dropped > 0) ctxAsm.firstIncluded else -1
    // чат открывается сразу на последнем сообщении (а не на его начале и не посередине)
    // лимит показа (как в SillyTavern): рисуются только последние N сообщений, остальные подгружаются кнопкой; модель получает историю как раньше
    val limit = look.msgLimit
    var extra by remember(chatId) { mutableIntStateOf(0) }
    val hidden = if (limit > 0) maxOf(0, msgs.size - limit - extra) else 0
    val lastLazy = maxOf(0, msgs.lastIndex - hidden + (if (hidden > 0) 1 else 0))   // номер последнего сообщения среди элементов списка (кнопка «ещё» занимает первое место)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = lastLazy)
    // сообщения, уже бывшие в чате при открытии, не анимируем: только появившиеся позже
    val seen = remember(chatId) { HashSet<String>().apply { msgs.forEach { add(it.id) } } }

    val pickImages = rememberPickerNamed("image/*", multiple = true) { bytes, name ->
        val a = vm.imageAttachment(bytes, name)
        if (a != null) pending = pending + a else Toast.makeText(ctx, tr("Не удалось открыть картинку"), Toast.LENGTH_SHORT).show()
    }
    val pickFile = rememberPickerNamed("*/*") { bytes, name ->
        val a = vm.fileAttachment(bytes, name)
        if (a != null) pending = pending + a else Toast.makeText(ctx, tr("Поддерживаются только текстовые файлы (txt, md, json, код…)"), Toast.LENGTH_LONG).show()
    }

    BackHandlerCompat(selecting) { selecting = false; selected = emptySet() }

    // открытие: без анимации прыгаем в самый низ (конец последнего сообщения, даже если оно длиннее экрана)
    LaunchedEffect(chatId) { if (msgs.isNotEmpty()) list.toBottom(lastLazy) }
    // новые сообщения: плавно вниз, затем точно к концу последнего (первый запуск пропускаем, им занимается открытие)
    var firstSize by remember(chatId) { mutableStateOf(true) }
    LaunchedEffect(msgs.size) {
        if (firstSize) { firstSize = false; return@LaunchedEffect }
        if (msgs.isNotEmpty()) { list.animateScrollToItem(lastLazy); list.toBottom(lastLazy) }
    }
    // во время стриминга камера следует за текстом, если это не выключено в настройках внешнего вида
    LaunchedEffect(vm.streamText.length / 80) { if (look.streamFollow && vm.genChat == chatId && msgs.isNotEmpty()) list.toBottom(lastLazy) }

    fun rangeTo(idx: Int) {
        val ids = msgs.map { it.id }
        val anchor = selected.map { ids.indexOf(it) }.filter { it >= 0 }.minByOrNull { Math.abs(it - idx) } ?: 0
        val a = minOf(anchor, idx)
        val b = maxOf(anchor, idx)
        selected = selected + ids.subList(a, b + 1)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        if (selecting) {
            TopBar("Выбрано: ${selected.size}", { selecting = false; selected = emptySet() }) {
                IconBtn(Icons.Filled.SelectAll, { selected = msgs.map { it.id }.toSet() })
                IconBtn(Icons.Filled.Delete, { if (selected.isNotEmpty()) confirmSel = true }, tint = Color(0xFFFF5B5B))
            }
            Box(Modifier.padding(horizontal = 12.dp)) {
                ChipRow {
                    Chip("Это и всё ниже", tailMode) { tailMode = true }
                    Chip("По одному", !tailMode) { tailMode = false }
                }
            }
            Text(if (tailMode) "Нажми на сообщение: оно и всё, что ниже него, будет выбрано." else "Нажимай на сообщения. Долгое нажатие выделяет диапазон до этого сообщения.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 11.sp, color = LocalContentColor.current.copy(alpha = 0.55f))
        } else {
            val prot = vm.protectedChat(chat)
            val title = if (chat.isGroupChat()) chat.title + " · " + chat.group.members.count { it.enabled }
            else chat.title.takeIf { it != "Чат" && it != "Chat" && it != ch.name }?.let { "${ch.name} · $it" } ?: ch.name
            TopBar(raw((if (prot) "🔒 " else "") + title), onBack) {
                if (prot) IconBtn(Icons.Filled.Lock, {
                    if (!vm.vaultLock()) Toast.makeText(ctx, tr("Заблокируется, когда закончится генерация"), Toast.LENGTH_LONG).show()
                })
                IconBtn(Icons.Filled.Tune, { nav.push(ScChatSet(chatId)) })
                IconBtn(Icons.Filled.CallSplit, { showBranches = true })
                IconBtn(Icons.Filled.Refresh, { vm.regenerate(chatId) })
                IconBtn(Icons.Filled.Delete, { confirmChat = true })
            }
        }

        Box(Modifier.weight(1f)) {
        LazyColumn(
            Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(look.gap.dp),
        ) {
            if (hidden > 0) item(key = "more-msgs", contentType = "more") {
                val n = minOf(maxOf(limit, 1), hidden)
                Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                    GButton(raw(tr("Показать ещё") + " $n · " + tr("скрыто") + " $hidden"), { extra += maxOf(limit, 1) }, icon = Icons.Filled.ExpandLess)
                }
            }
            itemsIndexed(msgs.subList(hidden, msgs.size), key = { _, m -> m.id }, contentType = { _, m -> m.role }) { i, m ->
                val idx = i + hidden
                val streaming = vm.genTarget == m.id && (vm.genSwipe < 0 || m.swipe == vm.genSwipe)
                val fresh = remember(m.id) { look.msgAnim && seen.add(m.id) }
                val raw = if (streaming) vm.streamText else m.text
                val shown = if (look.showEmotions && look.emotionMode == 1) remember(raw) { Emotions.extract(raw).first } else raw
                if (idx == boundary) Text(
                    "↑ Сообщения выше не отправляются модели (лимит контекста)", Modifier.fillMaxWidth().padding(bottom = 6.dp),
                    fontSize = 11.sp, color = Color(0xFFFFB04D), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                val typed = rememberTypewriter(shown, streaming && look.secret == "matrix")
                // групповой чат: у каждой реплики свой автор (аватарка, имя, цвет)
                val group = chat.isGroupChat()
                val spk = if (group) vm.speakerOf(chat, m) ?: ch else ch
                val nameTint = if (group && m.role != "user") {
                    val mc = chat.group.members.firstOrNull { it.characterId == spk.id }
                    if (mc?.color != null && mc.color != 0L) Color(mc.color) else null
                } else null
                MessageRow(
                    m = m, ch = spk, user = user, shown = typed, isLast = idx == msgs.lastIndex, fresh = fresh,
                    showName = !group || chat.group.showNames, nameTint = nameTint,
                    selecting = selecting, selected = m.id in selected,
                    onClick = {
                        if (selecting) selected =
                            if (tailMode) msgs.subList(idx, msgs.size).map { it.id }.toSet()   // это сообщение и всё ниже
                            else if (m.id in selected) selected - m.id else selected + m.id
                    },
                    onLong = { if (selecting) { if (tailMode) selected = msgs.subList(idx, msgs.size).map { it.id }.toSet() else rangeTo(idx) } else menuFor = m },
                    onSwipe = { d -> vm.swipe(chatId, m.id, d) },
                    onImage = { viewImage = it },
                )
            }
        }
        ChatScrollBar(list, msgs.size - hidden + (if (hidden > 0) 1 else 0), look, Modifier.align(if (look.scrollBarSide == 0) Alignment.CenterStart else Alignment.CenterEnd))
        }

        vm.error?.let { ErrorBanner(it, { vm.error = null }, if (vm.generating) null else ({ vm.retry(chatId) })) }

        if (selecting) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GButton("Отмена", { selecting = false; selected = emptySet() }, Modifier.weight(1f))
                GButton("Удалить (${selected.size})", { if (selected.isNotEmpty()) confirmSel = true }, Modifier.weight(1f), primary = true, icon = Icons.Filled.Delete)
            }
        } else {
            Column(Modifier.navigationBarsPadding()) {
                if (pending.isNotEmpty()) PendingRow(pending) { a -> pending = pending - a }
                if (chat.isGroupChat()) {
                    // индикатор «кто печатает» во время хода участников
                    val typing = vm.typingId.takeIf { it.isNotBlank() }?.let { id -> vm.character(id) }
                    if (vm.groupRunning && typing != null) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Avatar(typing.name, typing.avatar, 24.dp)
                            Text(raw("  " + typing.name + " печатает…"), fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.65f))
                        }
                    }
                    // режим «вручную»: выбор следующего говорящего
                    if (chat.group.mode == "manual" && vm.groupMembers(chat).isNotEmpty()) {
                        ChipRow {
                            Box(Modifier.padding(start = 6.dp)) {
                                Text("Следующий:", Modifier.align(Alignment.Center), fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.6f))
                            }
                            vm.groupMembers(chat).filter { it.first.enabled }.forEach { (gm, gc) ->
                                Chip(raw(gc.name), vm.nextSpeakerId == gc.id) { vm.setNextSpeaker(if (vm.nextSpeakerId == gc.id) "" else gc.id) }
                            }
                        }
                    }
                }
                PendingPluginsRow(chatId, { showPlug = true }, { showCoin = true }, { showDevil = true })
                Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
                    IconBtn(Icons.Filled.AttachFile, { showAttach = true }, Modifier.padding(bottom = 4.dp), size = 40.dp)
                    if (PluginHooks.anyChatTool(vm)) IconBtn(Icons.Filled.Extension, { showPlug = true }, Modifier.padding(bottom = 4.dp), size = 40.dp)
                    if (vm.data.imp.enabled) IconBtn(Icons.Filled.Face, { showImp = true }, Modifier.padding(bottom = 4.dp), size = 40.dp)
                    Box(Modifier.weight(1f).glass(alpha = look.glassAlpha).padding(horizontal = 14.dp, vertical = 10.dp)) {
                        // тема «Калькулятор»: в поле только цифры и знаки, любой текст — «ERROR: TEXT NOT FOUND»
                        var calcErrAt by remember { mutableLongStateOf(0L) }
                        val calcErr = rememberCalcError(calcErrAt)
                        if (calcErr) Text(raw("ERROR: TEXT NOT FOUND"), color = Color(0xFFFF5555), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        else if (input.isEmpty()) Text("Сообщение…", color = LocalContentColor.current.copy(alpha = 0.45f))
                        androidx.compose.foundation.text.BasicTextField(
                            input, { v ->
                                if (look.secret == "calc") {
                                    val f = SecretThemes.calcFilter(v)
                                    if (f.length != v.length) calcErrAt = System.currentTimeMillis()
                                    input = f
                                } else input = v
                            }, Modifier.fillMaxWidth(), maxLines = 6,
                            textStyle = TextStyle(color = LocalContentColor.current, fontSize = 16.sp, fontFamily = fontOf(look)),
                            cursorBrush = SolidColor(Color(look.accent)),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    DirectorToolButton(chatId) { showDir = true }
                    ComposerToolButtons(chatId, { showCoin = true }, { showDevil = true })
                    AnimatedContent(
                        targetState = vm.generating,
                        transitionSpec = { (scaleIn(tween(look.ms(200)), 0.6f) + fadeIn(tween(look.ms(200)))) togetherWith (scaleOut(tween(look.ms(120)), 0.6f) + fadeOut(tween(look.ms(120)))) },
                        label = "sendStop",
                    ) { gen ->
                        if (gen) IconBtn(Icons.Filled.Stop, { vm.stop() }, Modifier.glass(50.dp, 0.3f), size = 46.dp)
                        else SendButton(look) {
                            val text = input
                            val files = pending
                            fun deliver() {
                                if (text.isBlank() && files.isEmpty() && PluginPending.any(chatId)) {
                                    // пустое сообщение с выбранными плагинами не отправляем и ничего не расходуем
                                    Toast.makeText(ctx, tr("Пустое сообщение не отправляется: напиши текст. Выбранные заметки, монетка и сделка сохранены."), Toast.LENGTH_LONG).show()
                                } else if (vm.send(chatId, text, files)) { input = ""; pending = emptyList() }
                            }
                            // секретный код стирания, набранный как сообщение: ничего не отправляется, данные стираются
                            if (vm.panicMayMatch(text)) vm.panicCheck(text) { wiped -> if (wiped) { input = ""; pending = emptyList() } else deliver() }
                            else deliver()
                        }
                    }
                }
            }
        }
    }

    menuFor?.let { m ->
        MessageMenu(
            m = m, who = if (m.role == "user") user.name else ch.name, isLast = m.id == msgs.lastOrNull()?.id,
            onDismiss = { menuFor = null },
            onEdit = { editing = m; menuFor = null },
            onCopy = { clip.setText(AnnotatedString(m.text)); menuFor = null },
            onBranch = {
                menuFor = null
                val id = vm.branch(chatId, m.id)
                if (id.isNotBlank()) nav.stack[nav.stack.lastIndex] = ScChat(id)
            },
            onSelect = { selecting = true; selected = if (tailMode) msgs.subList(maxOf(0, msgs.indexOfFirst { it.id == m.id }), msgs.size).map { it.id }.toSet() else setOf(m.id); menuFor = null },
            onRegen = { menuFor = null; vm.regenerate(chatId) },
        )
    }
    editing?.let { m ->
        EditorDialog(
            title = if (m.role == "user") user.name else ch.name, initial = m.text, canSwipe = !look.editKeep,
            onSave = { vm.editMessage(chatId, m.id, it, asNewSwipe = look.editKeep); editing = null },
            onSaveSwipe = { vm.editMessage(chatId, m.id, it, asNewSwipe = true); editing = null },
            onDismiss = { editing = null },
        )
    }
    if (showBranches) BranchSheet(
        chatId = chatId,
        onOpen = { showBranches = false; nav.stack[nav.stack.lastIndex] = ScChat(it) },
        onNewBranchFromLast = {
            showBranches = false
            msgs.lastOrNull()?.let { last ->
                val id = vm.branch(chatId, last.id)
                if (id.isNotBlank()) nav.stack[nav.stack.lastIndex] = ScChat(id)
            }
        },
        onNewChat = { showBranches = false; nav.stack[nav.stack.lastIndex] = ScChat(vm.newChat(ch.id)) },
        onDismiss = { showBranches = false },
    )
    if (showAttach) Sheet({ showAttach = false }) {
        ActionRow(Icons.Filled.Image, "Картинки") { showAttach = false; pickImages() }
        ActionRow(Icons.Filled.AttachFile, "Файл (txt, md, json, код…)") { showAttach = false; pickFile() }
        if (!vm.provider.vision) Text("В настройках провайдера выключена отправка картинок.", Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            fontSize = 11.sp, color = LocalContentColor.current.copy(alpha = 0.55f))
    }
    if (confirmSel) ConfirmDialog("Удалить сообщения?", "Выбрано: ${selected.size}", {
        vm.deleteMessages(chatId, selected); selected = emptySet(); selecting = false; confirmSel = false
    }, { confirmSel = false })
    if (confirmChat) ConfirmDialog("Удалить этот чат?", "Ветки останутся.", { vm.deleteChat(chatId); onBack() }, { confirmChat = false })
    viewImage?.let { ImageViewer(it) { viewImage = null } }
    if (showPlug) ChatPluginSheet(chatId, { nav.push(ScSummary(chatId)) }, { showCoin = true }, { showDevil = true }, { showDir = true }) { showPlug = false }
    if (showDir && vm.pluginEnabled(DirectorPlugin.ID)) DirectorSheet(chatId) { showDir = false }
    if (showCoin && vm.pluginEnabled(CoinPlugin.ID)) CoinSheet(chatId) { showCoin = false }
    if (showDevil && vm.pluginEnabled(DevilPlugin.ID)) DevilSheet(chatId) { showDevil = false }
    if (showImp) ImpersonationSheet(chatId, onUse = { input = it }, onDismiss = { showImp = false })
}

/** Прокрутка в самый низ списка: если последнее сообщение не на экране — прыжок к нему, затем сдвиг до конца (в пределах списка). */
private suspend fun LazyListState.toBottom(last: Int) {
    if (layoutInfo.visibleItemsInfo.lastOrNull()?.index != last) scrollToItem(last)
    scrollBy(1_000_000f)
}

@Composable
private fun BackHandlerCompat(enabled: Boolean, onBack: () -> Unit) =
    androidx.activity.compose.BackHandler(enabled, onBack)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    m: Message, ch: Character, user: Persona, shown: String, isLast: Boolean, fresh: Boolean,
    showName: Boolean = true, nameTint: Color? = null,
    selecting: Boolean, selected: Boolean,
    onClick: () -> Unit, onLong: () -> Unit, onSwipe: (Int) -> Unit, onImage: (String) -> Unit,
) {
    val look = LocalLook.current
    val isUser = m.role == "user"
    val emo = if (look.showEmotions && !isUser) Emotions.get(m.emotion) else null
    val r = look.bubbleCorner.dp
    val tail = if (look.bubbleTail) 4.dp else r
    val shape = if (isUser) RoundedCornerShape(r, r, tail, r) else RoundedCornerShape(r, r, r, tail)
    val italic = lerp(textColor(look), Color(look.accent), 0.65f)
    val meta = LocalVM.current.data.msgMeta
    val sys24 = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    // появление: всплытие снизу с лёгкой пружиной, от стороны отправителя
    val enter = remember { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(Unit) { if (fresh) enter.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 380f * look.animSpeed)) }
    // свайп пальцем по сообщению (настройка «Жесты»): влево — следующий вариант / новая генерация у последнего ответа, вправо — предыдущий
    val swipeNow by rememberUpdatedState(onSwipe)
    val canDrag = look.swipeGesture && !selecting && (m.swipes.size > 1 || (!isUser && isLast))
    val shift = remember { Animatable(0f) }
    val dragScope = rememberCoroutineScope()

    Row(
        Modifier.fillMaxWidth()
            .graphicsLayer {
                val p = enter.value
                alpha = p.coerceIn(0f, 1f)
                translationY = (1f - p) * 28.dp.toPx()
                scaleX = 0.88f + 0.12f * p
                scaleY = 0.88f + 0.12f * p
                transformOrigin = TransformOrigin(if (isUser) 1f else 0f, 1f)
            }
            .pointerInput(canDrag) {
                if (!canDrag) return@pointerInput
                val trigger = 64.dp.toPx()
                val maxShift = 56.dp.toPx()
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        val t = total; total = 0f
                        dragScope.launch { shift.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
                        if (t <= -trigger) swipeNow(1) else if (t >= trigger) swipeNow(-1)
                    },
                    onDragCancel = { total = 0f; dragScope.launch { shift.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 500f)) } },
                    onHorizontalDrag = { change, dx ->
                        change.consume()
                        total += dx
                        dragScope.launch { shift.snapTo((total * 0.45f).coerceIn(-maxShift, maxShift)) }
                    },
                )
            }
            .graphicsLayer { translationX = shift.value }
            .background(if (selected) Color(look.accent).copy(alpha = 0.14f) else Color.Transparent, RoundedCornerShape(12.dp))
            .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick, onLongClick = onLong)
            .padding(vertical = if (selecting) 2.dp else 0.dp),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (selecting) {
            Icon(if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null,
                Modifier.padding(end = 8.dp, bottom = 8.dp).size(22.dp),
                tint = if (selected) Color(look.accent) else LocalContentColor.current.copy(alpha = 0.4f))
        }
        if (!isUser && look.showAvatars) {
            Avatar(ch.name, ch.avatar, look.avatarSize.dp, ring = emo?.color)
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.weight(1f, fill = false).widthIn(max = look.chatWidth.dp), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
            Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (showName) Text(raw(if (isUser) user.name else ch.name), fontSize = 11.sp,
                    color = nameTint ?: LocalContentColor.current.copy(alpha = 0.6f), fontWeight = if (nameTint != null) FontWeight.SemiBold else FontWeight.Normal)
                val info = listOfNotNull(
                    if (meta.showNum && m.num > 0) "#" + m.num else null,
                    if (look.showTime) MsgFmt.stamp(meta, m.time, sys24) else null,
                ).joinToString(" · ")
                if (info.isNotEmpty()) Text(raw("  $info"), fontSize = 10.sp, color = LocalContentColor.current.copy(alpha = 0.4f))
            }
            if (emo != null) {
                Text(
                    "${emo.emoji} ${tr(emo.label)}", fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 2.dp, bottom = 3.dp)
                        .background(emo.color.copy(alpha = 0.22f), RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                )
            }
            Glass(
                alpha = if (isUser) look.bubbleUserAlpha else look.bubbleBotAlpha,
                tint = if (isUser) Color(look.accent) else Color.White,
                shape = shape,
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    if (m.attachments.isNotEmpty()) AttachmentsView(m.attachments, onImage)
                    if (shown.isNotEmpty() || m.attachments.isEmpty()) {
                        Text(
                            remember(shown, italic) { styled(if (shown.isEmpty()) "…" else shown, italic) },
                            fontSize = look.msgFont.sp, lineHeight = (look.msgFont * 1.42f).sp,
                        )
                    }
                }
            }
            PluginDecorations(m, shown)
            if (isUser) InjectChips(m)
            if (m.swipes.size > 1 || (!isUser && isLast)) {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconBtn(Icons.Filled.KeyboardArrowLeft, { onSwipe(-1) }, size = 32.dp)
                    Text("${m.swipe + 1}/${m.swipes.size}", fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = 0.7f))
                    IconBtn(Icons.Filled.KeyboardArrowRight, { onSwipe(1) }, size = 32.dp)
                }
            }
        }
        if (isUser && look.showAvatars) {
            Spacer(Modifier.width(8.dp))
            Avatar(user.name, user.avatar, look.avatarSize.dp)
        }
    }
}

/** Кнопка отправки: иконка «улетает» вверх-вправо и возвращается с пружиной, кнопка пульсирует. */
@Composable
private fun SendButton(look: Look, onSend: () -> Unit) {
    val fly = remember { Animatable(0f) }
    val pulse = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(46.dp).graphicsLayer { scaleX = pulse.value; scaleY = pulse.value }
            .glass(50.dp, 0.45f, Color(look.accent)).clip(CircleShape)
            .clickable {
                onSend()
                if (look.msgAnim) {
                    scope.launch { fly.animateTo(1f, tween(look.ms(170))); fly.snapTo(-1f); fly.animateTo(0f, spring(0.6f, 300f * look.animSpeed)) }
                    scope.launch { pulse.animateTo(0.86f, tween(look.ms(80))); pulse.animateTo(1f, spring(0.45f, 400f * look.animSpeed)) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.Send, null,
            Modifier.size(25.dp).graphicsLayer {
                translationX = fly.value * 18.dp.toPx()
                translationY = -fly.value * 18.dp.toPx()
                alpha = 1f - kotlin.math.abs(fly.value)
            },
        )
    }
}

/**
 * Индикатор глубины прокрутки у правого края чата. Положение = доля пройденных сообщений, длина = доля видимых.
 * Его можно тянуть (быстрая прокрутка, над пальцем номер сообщения). Настройки: Внешний вид → «Индикатор прокрутки».
 */
@Composable
private fun ChatScrollBar(state: LazyListState, count: Int, look: Look, modifier: Modifier) {
    if (!look.scrollBar || count < 2) return
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val visible by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1) } }
    val pos by remember(count) {
        derivedStateOf {
            val info = state.layoutInfo
            val sz = info.visibleItemsInfo.firstOrNull()?.size?.coerceAtLeast(1) ?: 1
            val room = (count - visible).coerceAtLeast(1)
            ((state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset.toFloat() / sz) / room).coerceIn(0f, 1f)
        }
    }
    val moving = state.isScrollInProgress || dragging
    val alpha by animateFloatAsState(if (!look.scrollBarHide || moving) 1f else 0f, tween(if (moving) 120 else 700), label = "sbAlpha")
    val grow by animateFloatAsState(if (dragging) 2f else 1f, tween(150), label = "sbGrow")
    val color = if (look.scrollBarColor != 0L) Color(look.scrollBarColor) else Color(look.accent)
    val density = androidx.compose.ui.platform.LocalDensity.current
    fun jump(y: Float) {
        if (box.height <= 0) return
        val i = ((y / box.height).coerceIn(0f, 1f) * (count - 1)).toInt().coerceIn(0, count - 1)
        scope.launch { state.scrollToItem(i) }
    }
    Box(
        modifier.fillMaxHeight().width(look.scrollBarZone.coerceIn(16, 48).dp).onSizeChanged { box = it }
            .pointerInput(count) {
                detectDragGestures(onDragStart = { o -> dragging = true; jump(o.y) }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false },
                    onDrag = { ch, _ -> ch.consume(); jump(ch.position.y) })
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (alpha <= 0.01f) return@Canvas
            val w = look.scrollBarWidth.dp.toPx() * grow
            val pad = 6.dp.toPx()
            val trackH = size.height - pad * 2f
            val thumbH = (trackH * visible / count * look.scrollBarLen).coerceAtLeast(28.dp.toPx() * look.scrollBarLen).coerceAtMost(trackH)
            val y = pad + (trackH - thumbH) * pos
            val x = if (look.scrollBarSide == 0) 3.dp.toPx() else size.width - w - 3.dp.toPx()
            drawRoundRect(color.copy(alpha = look.scrollBarAlpha * alpha), Offset(x, y), Size(w, thumbH), CornerRadius(w / 2f))
        }
        if (dragging) {
            val pad = with(density) { 6.dp.toPx() }
            val trackH = box.height - pad * 2f
            val thumbH = (trackH * visible / count * look.scrollBarLen).coerceAtLeast(with(density) { 28.dp.toPx() } * look.scrollBarLen).coerceAtMost(trackH)
            val left = look.scrollBarSide == 0
            val gap = look.scrollBarZone.coerceIn(16, 48) + 4
            val y = (pad + (trackH - thumbH) * pos + thumbH / 2f).toInt()
            Text(
                "${(state.firstVisibleItemIndex + 1).coerceAtMost(count)} / $count",
                Modifier.align(if (left) Alignment.TopStart else Alignment.TopEnd).offset { IntOffset((if (left) gap else -gap).dp.roundToPx(), y - 14.dp.roundToPx()) }
                    .clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.9f)).padding(horizontal = 10.dp, vertical = 5.dp),
                fontSize = 12.sp, color = Color.White, maxLines = 1,
            )
        }
    }
}
