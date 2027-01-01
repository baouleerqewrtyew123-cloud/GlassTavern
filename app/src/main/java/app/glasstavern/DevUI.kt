package app.glasstavern

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MonetizationOn
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.core.animateFloatAsState
import kotlinx.coroutines.launch
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TextButton
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/*
 * Экраны Developer Mode: «Журнал и приватность» (для всех), «Запрос журнала» (согласие пользователя) и панель Developer (после кода на экране FTP).
 * Логика — DevCore.kt и раздел «журнал и Developer Mode» в VM.kt. Панель рисуется в палитре Catppuccin Mocha поверх стекла приложения.
 */

private object Mocha {
    val base = Color(0xFF1E1E2E); val mantle = Color(0xFF181825); val crust = Color(0xFF11111B)
    val surface0 = Color(0xFF313244); val surface1 = Color(0xFF45475A)
    val overlay0 = Color(0xFF6C7086); val subtext = Color(0xFFA6ADC8); val text = Color(0xFFCDD6F4)
    val mauve = Color(0xFFCBA6F7); val blue = Color(0xFF89B4FA); val lavender = Color(0xFFB4BEFE)
    val red = Color(0xFFF38BA8); val peach = Color(0xFFFAB387); val yellow = Color(0xFFF9E2AF)
    val green = Color(0xFFA6E3A1); val teal = Color(0xFF94E2D5); val sapphire = Color(0xFF74C7EC)
}

private val FAINT = 0.6f

// ------------------------------------------------------------------ общие мелочи

private fun stamp(ts: Long) = LogFmt.day(ts) + " " + LogFmt.hm(ts)
private fun short(id: String) = if (id.length > 10) id.take(8) + "…" else id.ifBlank { "—" }
private fun size(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "%.1f KB".format(b / 1024.0)
    else -> "%.1f MB".format(b / 1048576.0)
}

private fun typeColor(t: String): Color = when {
    t == LogT.MSG_SENT -> Mocha.blue
    t == LogT.MSG_RECV -> Mocha.mauve
    LogT.isErr(t) -> Mocha.red
    t.startsWith("FTP_") -> Mocha.sapphire
    t.startsWith("NET_") || t.startsWith("GEN_") -> Mocha.teal
    t.startsWith("DEV_") || t.startsWith("LINK_") -> Mocha.peach
    t.startsWith("UPD_") -> Mocha.green
    else -> Mocha.lavender
}

/** Русский ключ локализации для типа события. */
private fun typeLabel(t: String): String = when (t) {
    LogT.MSG_SENT -> "Отправлено"
    LogT.MSG_RECV -> "Получено"
    LogT.NET_CONNECT -> "Подключение"
    LogT.NET_DISCONNECT -> "Отключение"
    LogT.NET_ERROR -> "Ошибка сети"
    LogT.NET_AVAILABLE -> "Сеть доступна"
    LogT.NET_LOST -> "Сеть потеряна"
    LogT.NET_CHANGE -> "Смена сети"
    LogT.GEN_RETRY -> "Повтор запроса"
    LogT.FTP_OK -> "FTP: успешно"
    LogT.FTP_ERROR -> "FTP: ошибка"
    LogT.DEV_REQUEST -> "Запрос администратора"
    LogT.DEV_SENT -> "Журнал отправлен"
    LogT.DEV_DECLINED -> "Запрос отклонён"
    LogT.DEV_REJECTED -> "Запрос отброшен"
    LogT.LINK_UP -> "Связь установлена"
    LogT.LINK_DOWN -> "Связь потеряна"
    LogT.LINK_ERROR -> "Ошибка связи"
    LogT.DEV_PAIRED -> "Администратор закреплён"
    LogT.DEV_UNPAIRED -> "Администратор отвязан"
    LogT.UPD_AVAILABLE -> "Доступно обновление"
    LogT.UPD_BACKUP -> "Бэкап перед обновлением"
    LogT.UPD_DOWNLOAD -> "Загрузка обновления"
    LogT.UPD_INSTALL -> "Установка обновления"
    LogT.UPD_RESTORED -> "Данные восстановлены"
    LogT.UPD_ERROR -> "Ошибка обновления"
    LogT.APP_START -> "Приложение открыто"
    LogT.APP_STOP -> "Приложение свёрнуто"
    else -> t
}

private fun reqStatus(s: String): Pair<String, Color> = when (s) {
    "received" -> "Получен" to Mocha.green
    "declined" -> "Отклонён" to Mocha.red
    "expired" -> "Истёк" to Mocha.overlay0
    "error" -> "Ошибка" to Mocha.red
    else -> "Ждёт клиента" to Mocha.yellow
}

private fun scopeLabel(s: String) = if (s == "live") "Живой поток" else "История"

@Composable
private fun Dim(text: String, modifier: Modifier = Modifier, size: Int = 12) =
    Text(text, modifier, fontSize = size.sp, color = LocalContentColor.current.copy(alpha = FAINT))

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text, Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.18f)).border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        fontSize = 11.sp, color = color, maxLines = 1,
    )
}

/** Карточка панели: стекло в оттенке Mocha. */
@Composable
private fun DevCard(modifier: Modifier = Modifier, tint: Color = Mocha.surface0, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    if (LocalLiquid.current) {
        val shape = RoundedCornerShape(LocalLook.current.corner.dp)
        Column(modifier.fillMaxWidth().liquidGlass(shape, tint).then(if (onClick != null) Modifier.clip(shape).clickable { onClick() } else Modifier), content = content)
    } else Glass(modifier.fillMaxWidth(), alpha = 0.34f, tint = tint, onClick = onClick, content = content)
}

private val LocalLiquid = compositionLocalOf { false }

/** Liquid Glass: матовая многослойная заливка, световой блик сверху-слева и «кромка» с переходом света в тень. */
private fun Modifier.liquidGlass(shape: androidx.compose.ui.graphics.Shape, tint: Color = Color.White): Modifier =
    this.clip(shape)
        .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.20f), tint.copy(alpha = 0.07f), Color.White.copy(alpha = 0.11f))))
        .drawBehind {
            drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.22f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(size.width * 0.12f, 0f), radius = size.maxDimension * 0.7f))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.16f))))
        }
        .border(1.2.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.70f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.38f))), shape)

/** Плавное появление карточек по очереди. */
@Composable
private fun Appear(index: Int, content: @Composable () -> Unit) {
    val look = LocalLook.current
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(index.coerceAtMost(8) * 45L); shown = true }
    AnimatedVisibility(shown, enter = fadeIn(tween(look.ms(320))) + slideInVertically(tween(look.ms(320))) { it / 6 }) { content() }
}

@Composable
private fun PulseDot(color: Color, pulse: Boolean) {
    val look = LocalLook.current
    val t = rememberInfiniteTransition(label = "pulse")
    val a by t.animateFloat(1f, if (pulse) 0.35f else 1f, infiniteRepeatable(tween(look.ms(1100), easing = LinearEasing), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(9.dp).clip(CircleShape).background(color.copy(alpha = a)))
}

@Composable
private fun EmptyState(title: String, text: String, icon: ImageVector = Icons.Filled.Hub) {
    DevCard {
        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Mocha.mauve, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Dim(text)
        }
    }
}

// ------------------------------------------------------------------ графики

@Composable
private fun BarChart(values: List<Int>, color: Color, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val prog = remember { Animatable(0f) }
    LaunchedEffect(values) { prog.snapTo(0f); prog.animateTo(1f, tween(look.ms(750))) }
    Canvas(modifier.fillMaxWidth().height(112.dp)) {
        val n = values.size.coerceAtLeast(1)
        val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
        val gap = 5.dp.toPx()
        val bw = (size.width - gap * (n - 1)) / n
        val r = CornerRadius(5.dp.toPx())
        // сетка
        for (i in 1..3) drawLine(Mocha.overlay0.copy(alpha = 0.18f), Offset(0f, size.height * i / 4f), Offset(size.width, size.height * i / 4f), 1.dp.toPx())
        values.forEachIndexed { i, v ->
            val h = if (v > 0) (size.height * v / max * prog.value).coerceAtLeast(3.dp.toPx()) else 0f
            drawRoundRect(
                Brush.verticalGradient(listOf(color, color.copy(alpha = 0.35f)), startY = size.height - h, endY = size.height),
                Offset(i * (bw + gap), size.height - h), Size(bw, h), r,
            )
        }
    }
}

@Composable
private fun Donut(slices: List<Pair<Float, Color>>, modifier: Modifier = Modifier, center: String = "") {
    val look = LocalLook.current
    val prog = remember { Animatable(0f) }
    LaunchedEffect(slices) { prog.snapTo(0f); prog.animateTo(1f, tween(look.ms(900))) }
    Box(modifier.size(108.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(6.dp)) {
            val total = slices.sumOf { it.first.toDouble() }.toFloat().coerceAtLeast(0.0001f)
            var start = -90f
            val stroke = Stroke(14.dp.toPx(), cap = StrokeCap.Butt)
            drawArc(Mocha.surface1.copy(alpha = 0.4f), 0f, 360f, false, style = stroke)
            for ((v, c) in slices) {
                val sweep = 360f * v / total * prog.value
                drawArc(c, start, (sweep - 1.5f).coerceAtLeast(0f), false, style = stroke)
                start += sweep
            }
        }
        if (center.isNotEmpty()) Text(raw(center), fontWeight = FontWeight.Bold, fontSize = 18.sp)
    }
}

// ------------------------------------------------------------------ предпросмотр: что именно будет отправлено

/** Поле с Client ID и кнопкой копирования: показывается всем под аватаром/именем персоны, независимо от Developer Mode. */
@Composable
fun ClientIdRow(modifier: Modifier = Modifier) {
    val vm = LocalVM.current
    val clip = LocalClipboardManager.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val id = vm.data.dev.clientId
    if (id.isBlank()) return
    val pretty = DevRules.prettyClientId(id)
    Glass(modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Client ID", fontSize = 11.sp, color = LocalContentColor.current.copy(alpha = FAINT))
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(raw(pretty), fontSize = 14.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                }
            }
            IconBtn(Icons.Filled.ContentCopy, {
                clip.setText(AnnotatedString(pretty))
                android.widget.Toast.makeText(ctx, tr("Скопировано"), android.widget.Toast.LENGTH_SHORT).show()
            })
        }
    }
}

private fun linkLine(vm: VM, kind: String): Pair<Boolean, String>? = vm.link.status["c:$kind"]?.let { it.up to it.detail }

/** Карточка доступного обновления: «Обновить» делает бэкап, загружает файл и открывает системный установщик. */
@Composable
fun UpdateCard() {
    val vm = LocalVM.current
    val u = vm.devState.update ?: return
    if (u.vc <= Ota.versionCode(vm.app)) return
    Glass(Modifier.fillMaxWidth(), tint = Color(0xFFA6E3A1), alpha = 0.28f) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Download, null, tint = Color(0xFFA6E3A1))
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(raw(tr("Доступно обновление") + " " + u.version), fontWeight = FontWeight.SemiBold)
                    Dim(tr("Перед установкой данные, аватарки, персонажи и чаты копируются в папку бэкапа, после запуска новой версии они возвращаются автоматически.") + (if (u.notes.isNotBlank()) "\n" + u.notes else ""))
                }
            }
            if (vm.otaBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            GButton("Обновить", { vm.devInstallUpdate() }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Download)
            if (vm.otaStatus.isNotBlank()) Text(raw(vm.otaStatus), fontSize = 13.sp)
        }
    }
}

@Composable
fun UserLogScreen(nav: Nav, onBack: () -> Unit) {
    val vm = LocalVM.current
    val d = vm.data.dev
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }
    var confirmTrusted by remember { mutableStateOf(false) }
    val export = rememberExporter("glasstavern-log.txt", "text/plain") { UserLog.readText() }
    val recent by produceState(emptyList<LogEvent>(), UserLog.sizeBytes) { value = withContext(Dispatchers.IO) { UserLog.readAll().takeLast(14).asReversed() } }

    Page("Журнал и приватность", onBack) {
        ClientIdRow()
        Dim("Сообщи этот ID разработчику (голосом, в сообщении и т.п.): он введёт его в панели Developer и подключится, даже если вы в разных сетях. ID создаётся один раз и не меняется, пока не очищены данные приложения.", Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(8.dp))
        UpdateCard()

        SectionTitle("СВЯЗЬ С РАЗРАБОТЧИКОМ")
        GSwitch("Принимать подключение разработчика", d.inboxOn) { on -> vm.devListen(on) }
        Dim("Работает в фоне, пока приложение установлено, и не требует ответов на запросы. Пока разработчик не подключился, из телефона ничего не уходит. Подключиться может только тот, кому ты дал ID; после первого подключения принимаются команды только этого разработчика.")
        GSwitch("Фоновая связь с уведомлением", d.linkBg) { on -> vm.devLinkBg(on) }
        Dim("Связь и так работает в фоне, если включён Trusted admin или «Всегда работать в фоне» (ниже), и при этом не показывает уведомлений. Этот переключатель — отдельный явный режим с постоянной связью.")

        SectionTitle("ФОН И ЗАПУСК")
        val trustedNow = d.trustedAdmin
        val bgCfg = vm.data.bg
        val bgOn = bgCfg.always || trustedNow
        val bgSilent = bgCfg.silent || trustedNow
        GSwitch("Всегда работать в фоне", bgOn) { on -> if (!trustedNow) vm.bgSet(on, bgCfg.silent) }
        GSwitch("Без уведомления", bgSilent) { on -> if (!trustedNow) vm.bgSet(bgCfg.always, on) }
        Dim(if (trustedNow) "Trusted admin активен: фоновая работа и скрытые уведомления включены автоматически и не выключаются, пока он активен."
        else "Приложение остаётся в памяти: запуск мгновенный, генерация и связь с разработчиком не обрываются после сворачивания. Уведомление скрыто; система может показывать приложение в списке работающих в фоне.")
        RouteSelector(vm, d.netRoute)
        GSwitch("Видимость в локальной сети (прямое подключение)", d.lanOn) { on -> vm.devLanVisible(on) }
        for ((kind, title) in listOf(DevMode.BRIDGE to "Temporary Bridge", DevMode.LAN to "Direct Local / LAN", DevMode.FTP to "Custom FTP Relay")) {
            val st = linkLine(vm, kind)
            if (st == null && kind != DevMode.BRIDGE) continue
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                PulseDot(if (st?.first == true) Mocha.green else Mocha.overlay0, st?.first == true)
                Text(raw(title), Modifier.padding(start = 8.dp), fontSize = 13.sp)
                Text(raw(" · " + if (st?.first == true) tr("подключено") else (st?.second?.ifBlank { tr("ожидание") } ?: tr("ожидание"))), fontSize = 12.sp, color = LocalContentColor.current.copy(alpha = FAINT), maxLines = 1)
            }
        }
        if (d.adminKey.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(raw(tr("Подключён разработчик") + ": " + d.adminName.ifBlank { "—" }), fontWeight = FontWeight.SemiBold)
            Text(raw(DevCrypto.fingerprint(d.adminKey)), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            GButton("Забыть разработчика", { vm.devForgetAdmin() }, Modifier.fillMaxWidth().padding(top = 6.dp), icon = Icons.Filled.Close)
        } else Dim("Разработчик ещё не подключался.", Modifier.padding(top = 4.dp))
        GSwitch("Trusted admin", d.trustedAdmin) { on -> if (on) confirmTrusted = true else vm.devSet { it.copy(trustedAdmin = false) } }
        Dim("Включение одним нажатием даёт администратору все привилегии: журнал с текстом, фоновая связь, видимость в сети.")
        Dim("Выключено (по умолчанию): подключённый разработчик не получает текст твоих сообщений и ответов, только технические события (подключения, ошибки, время). Включение открывает ему текст переписок в журнале.")
        GButton("Разрешить работу в фоне", {
            runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, Modifier.fillMaxWidth().padding(top = 8.dp), icon = Icons.Filled.Hub)
        Dim("Если система усыпляет приложение, отключи для него оптимизацию батареи: тогда связь не обрывается.")
        Field("Имя для разработчика (необязательно)", d.clientName, { t -> vm.devSet { it.copy(clientName = t) } })

        SectionTitle("ЖУРНАЛ")
        GSwitch("Вести журнал", d.logOn) { on -> vm.devSet { it.copy(logOn = on) } }
        GSwitch("Сохранять текст сообщений", d.logContent) { on -> vm.devSet { it.copy(logContent = on) } }
        Dim("Выключено: пишутся только время, ID чата и отправителя, тип события, подключения и ошибки. Для чатов, защищённых паролем, текст не пишется никогда. Подключённый разработчик видит журнал в реальном времени.")
        GSlider("Максимальный размер", d.logMaxKb.toFloat(), 256f..16384f, { v -> vm.devSet { it.copy(logMaxKb = v.toInt()) } }, { "%.1f MB".format(it / 1024f) })
        Dim("Когда журнал дорастает до лимита, самые старые записи удаляются.")
        Spacer(Modifier.height(6.dp))
        Text(raw(tr("Размер журнала") + ": " + size(UserLog.sizeBytes)), fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GButton("Очистить", { confirmClear = true }, Modifier.weight(1f), icon = Icons.Filled.Delete)
            GButton("Сохранить в файл", export, Modifier.weight(1f), icon = Icons.Filled.Download)
        }

        if (recent.isNotEmpty()) {
            SectionTitle("ПОСЛЕДНИЕ ЗАПИСИ")
            Glass(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (e in recent) Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(typeColor(e.type)))
                        Text(raw(LogFmt.hm(e.ts)), Modifier.padding(horizontal = 6.dp), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        Text(typeLabel(e.type), fontSize = 11.sp, maxLines = 1)
                        if (e.text.isNotBlank()) Text(raw(" · " + e.text), fontSize = 11.sp, maxLines = 1, color = LocalContentColor.current.copy(alpha = FAINT))
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        GButton("Скрыть Developer Mode и этот раздел", { vm.devLock(); onBack() }, Modifier.fillMaxWidth(), icon = Icons.Filled.Close)
        Dim("Журнал и связь продолжат работать, просто пропадут из настроек. Чтобы вернуть, введи служебный код вместо порта на экране FTP и нажми «Проверить».")
    }

    if (confirmTrusted) ConfirmDialog(
        "Включить Trusted admin?",
        "Предупреждение: разработчик сможет читать текст твоих сообщений и ответов персонажей в журнале, в реальном времени и за прошлое время. Включай, только если лично знаешь этого человека и доверяешь ему. Текст чатов, защищённых паролем, не передаётся никогда. Выключить можно в любой момент; при смене разработчика переключатель сбрасывается.",
        { vm.devTrustAll(); confirmTrusted = false }, { confirmTrusted = false },
    )
    if (confirmClear) ConfirmDialog("Очистить журнал?", "Все записи будут удалены с телефона. Это нельзя отменить.", { UserLog.clear(); confirmClear = false }, { confirmClear = false })
}

/** Плашка поверх приложения, пока есть неустановленное обновление. */
@Composable
fun DevBanner(nav: Nav, top: Screen?) {
    val vm = LocalVM.current
    val u = vm.devState.update?.takeIf { it.vc > Ota.versionCode(vm.app) }
    val last = remember { mutableStateOf<UpdateInfo?>(null) }
    LaunchedEffect(u) { if (u != null) last.value = u }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            u != null && top !is ScUpdate,
            enter = fadeIn() + slideInVertically { -it }, exit = fadeOut() + slideOutVertically { -it },
        ) {
            last.value?.let { r ->
                Glass(Modifier.statusBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth(), tint = Color(0xFFA6E3A1), alpha = 0.42f, onClick = { nav.push(ScUpdate) }) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Download, null, tint = Color.White)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Text(raw(tr("Доступно обновление") + " " + r.version), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Color.White)
                            Text("Нажми, чтобы обновить", fontSize = 12.sp, color = Color.White.copy(alpha = 0.85f))
                        }
                    }
                }
            }
        }
    }
}

/** Экран обновления (открывается с плашки, не зависит от Developer Mode). */
@Composable
fun UpdateScreen(onBack: () -> Unit) {
    Page("Обновление", onBack) {
        UpdateCard()
        Dim("Android попросит подтвердить установку в системном окне: молча ставить приложения система не разрешает. После запуска новой версии данные сверяются с бэкапом и недостающее возвращается автоматически.", Modifier.padding(top = 8.dp))
    }
}

// ------------------------------------------------------------------ панель Developer

/** Полноэкранный режим чата во вкладке «Чаты»: прячет верхнюю панель и меню вкладок. */
private var devFull by mutableStateOf(false)

private val ACCENTS = listOf(0xFFCBA6F7L to 0xFF89B4FAL, 0xFF89B4FAL to 0xFF94E2D5L, 0xFFA6E3A1L to 0xFF89DCEBL, 0xFFFAB387L to 0xFFF9E2AFL, 0xFFF38BA8L to 0xFFCBA6F7L, 0xFFF5C2E7L to 0xFF89B4FAL)

/** Аватарка из присланной миниатюры (base64 JPEG); нет картинки — буква на градиенте, как у обычных чатов. */
@Composable
private fun ThumbAvatar(name: String, b64: String, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val bmp = remember(b64) {
        if (b64.isBlank()) null else runCatching {
            val b = java.util.Base64.getDecoder().decode(b64)
            android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()
        }.getOrNull()
    }
    if (bmp == null) { Avatar(name, "", size, modifier); return }
    val look = LocalLook.current
    val shape = avatarShape(look)
    androidx.compose.foundation.Image(bmp, null, modifier.size(size).clip(shape).border(1.dp, Color.White.copy(alpha = 0.3f), shape), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
}

private enum class DevTab(val title: String, val icon: ImageVector) {
    OVERVIEW("Обзор", Icons.Filled.Dashboard),
    CLIENTS("Клиенты", Icons.Filled.Group),
    LIVE("Live", Icons.Filled.Timeline),
    UPDATES("Обновления", Icons.Filled.Download),
    LOGS("Журналы", Icons.Filled.Description),
    SEARCH("Поиск", Icons.Filled.Search),
    TIMELINE("Шкала", Icons.Filled.Timeline),
    NETWORK("Сеть", Icons.Filled.Hub),
    CHATS("Чаты", Icons.Filled.Chat),
    EXPORT("Экспорт", Icons.Filled.Archive),
}

@Composable
private fun PanelScroll(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content,
    )
}

@Composable
private fun Rail(tab: DevTab, tabs: List<DevTab>, labels: Boolean = true, right: Boolean = false, badges: Map<DevTab, Int> = emptyMap(), onTab: (DevTab) -> Unit) {
    val look = LocalLook.current
    val acc = Color(look.accent); val acc2 = Color(look.accent2)
    Column(
        Modifier.width(if (labels) 76.dp else 56.dp).fillMaxHeight().padding(start = if (right) 0.dp else 8.dp, end = if (right) 8.dp else 0.dp, top = 8.dp, bottom = 8.dp)
            .then(if (LocalLiquid.current) Modifier.liquidGlass(RoundedCornerShape(24.dp)) else Modifier.glass(corner = 24.dp, alpha = 0.32f, tint = Mocha.surface0)).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (t in tabs) {
            val sel = t == tab
            val k by animateFloatAsState(if (sel) 1f else 0f, tween(look.ms(240)), label = "railsel")
            val fg by animateColorAsState(if (sel) Color.White else Mocha.subtext, tween(look.ms(220)), label = "railfg")
            val pill = RoundedCornerShape(18.dp)
            Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().clip(pill)
                        .background(Brush.verticalGradient(listOf(acc.copy(alpha = 0.55f * k), acc2.copy(alpha = 0.30f * k))))
                        .border(1.dp, Color.White.copy(alpha = 0.28f * k), pill)
                        .clickable { onTab(t) }.padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(t.icon, null, tint = fg, modifier = Modifier.size(22.dp))
                    if (labels) Text(t.title, fontSize = 10.sp, color = fg, maxLines = 1)
                }
                val n = badges[t] ?: 0
                if (n > 0) Text(raw(if (n > 99) "99+" else n.toString()), Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp).clip(CircleShape).background(Mocha.red)
                    .padding(horizontal = 5.dp, vertical = 1.dp), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Mocha.crust)
            }
        }
    }
}

@Composable
fun DevDashboard(onBack: () -> Unit) {
    val vm = LocalVM.current
    if (!vm.data.dev.unlocked) { LaunchedEffect(Unit) { onBack() }; return }
    val base = LocalLook.current
    val cfg = vm.data.dev
    val pal = ACCENTS[cfg.uiAccent.coerceIn(0, ACCENTS.lastIndex)]
    val look = remember(base, pal) { base.copy(dark = true, accent = pal.first, accent2 = pal.second) }
    val dens = androidx.compose.ui.platform.LocalDensity.current
    CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(dens.density, dens.fontScale * cfg.uiScale.coerceIn(0.8f, 1.4f))) {
    AppTheme(look) {
        var tab by rememberSaveable { mutableStateOf(DevTab.OVERVIEW) }
        // вкладка «Чаты» есть, пока открыт Developer; какие чаты придут, решает клиент (его Trusted admin)
        val chatsOn = vm.data.dev.unlocked
        val hidden = cfg.uiHidden.split(',').toSet()
        val tabs = DevTab.entries.filter { (it != DevTab.CHATS || chatsOn) && (it.name !in hidden || it == DevTab.OVERVIEW) }
        val cur = if (tab !in tabs) DevTab.OVERVIEW else tab
        LaunchedEffect(chatsOn) { if (!chatsOn) vm.adminChatsClear() }
        DisposableEffect(Unit) { onDispose { vm.adminChatsClear(); devFull = false } }
        val full = devFull && cur == DevTab.CHATS
        val st = vm.adminState
        val badges = mapOf(DevTab.CHATS to vm.adminChats.got.values.sumOf { it.size })
        val inbox by produceState(emptyList<SrcEvent>(), st.recvs) { value = withContext(Dispatchers.IO) { DevStore.loadInbox(st.recvs) } }
        LaunchedEffect(Unit) { vm.linkEnsure() }
        val bgImg = if (cfg.uiBg.isNotBlank()) rememberImg(cfg.uiBg, 1400) else null
        CompositionLocalProvider(LocalLiquid provides cfg.uiLiquid) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Mocha.crust.copy(alpha = cfg.uiDim.coerceIn(0.4f, 1f) + 0.05f), Mocha.base.copy(alpha = cfg.uiDim.coerceIn(0.4f, 1f)), Mocha.mantle.copy(alpha = cfg.uiDim.coerceIn(0.4f, 1f) + 0.05f))))) {
            if (bgImg != null) androidx.compose.foundation.Image(bgImg, null,
                Modifier.fillMaxSize().then(if (cfg.uiLiquid) Modifier.blur((cfg.uiBgBlur * 24f).dp) else Modifier), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            if (bgImg != null) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (cfg.uiDim * 0.55f).coerceIn(0.15f, 0.6f))))
            Column(Modifier.fillMaxSize()) {
                if (!full) TopBar("Developer", onBack) {
                    if (vm.adminBusy) CircularLoader()
                }
                Row(Modifier.weight(1f)) {
                    if (!full && !cfg.uiRailRight) Rail(cur, tabs, cfg.uiRailLabels, false, badges) { tab = it }
                    AnimatedContent(
                        cur, Modifier.weight(1f).fillMaxHeight(),
                        transitionSpec = { fadeIn(tween(look.ms(260), delayMillis = look.ms(50))) + slideInVertically(tween(look.ms(300))) { it / 14 } togetherWith fadeOut(tween(look.ms(120))) },
                        label = "devtab",
                    ) { t ->
                        when (t) {
                            DevTab.OVERVIEW -> OverviewPanel(vm, st, inbox) { tab = it }
                            DevTab.CLIENTS -> ClientsPanel(vm, st)
                            DevTab.LIVE -> LivePanel(vm, st)
                            DevTab.CHATS -> ChatsPanel(vm, st, base)
                            DevTab.UPDATES -> UpdatesPanel(vm, st)
                            DevTab.LOGS -> LogsPanel(vm, st)
                            DevTab.SEARCH -> SearchPanel(vm, st, inbox)
                            DevTab.TIMELINE -> TimelinePanel(st, inbox)
                            DevTab.NETWORK -> NetworkPanel(vm, onBack)
                            DevTab.EXPORT -> ExportPanel(st, inbox)
                        }
                    }
                    if (!full && cfg.uiRailRight) Rail(cur, tabs, cfg.uiRailLabels, true, badges) { tab = it }
                }
            }
        }
        }
    }
    }
}

/** Маршрут связи при VPN. Нужен и администратору, и клиенту: VPN может быть у любого из них, у одного или у обоих. */
@Composable
private fun RouteSelector(vm: VM, route: String) {
    Dim("Маршрут при VPN: «Авто» — как решит система, «Мимо VPN» — родной IP (помогает, если у VPN общий IP и мост отвечает «HTTP 429»), «Через VPN» — внутри туннеля (адреса вида 10.x). Настраивается отдельно на каждом телефоне.")
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((k, t) in listOf(LinkNet.AUTO to "Авто", LinkNet.DIRECT to "Мимо VPN", LinkNet.VPN to "Через VPN"))
            GButton(t, { vm.devNetRoute(k) }, Modifier.weight(1f), primary = route == k)
    }
    val addrs = remember(route) { LinkNet.localAddrs() }
    if (addrs.isNotEmpty()) Dim(raw("Мои адреса: " + addrs.joinToString(", ") + if (LinkNet.vpnActive()) " · VPN активен" else ""))
}

@Composable
private fun CircularLoader() {
    androidx.compose.material3.CircularProgressIndicator(Modifier.padding(10.dp).size(22.dp), strokeWidth = 2.dp, color = Mocha.mauve)
}

@Composable
private fun StatTile(label: String, value: String, color: Color, icon: ImageVector, modifier: Modifier) {
    DevCard(modifier, tint = color) {
        Box {
            Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(color.copy(alpha = 0.24f), Color.Transparent))))
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clip(CircleShape).background(color.copy(alpha = 0.20f)).border(1.dp, color.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.padding(start = 10.dp)) {
                    Text(raw(value), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = color)
                    Dim(label, size = 11)
                }
            }
        }
    }
}

/** Шапка «Обзора»: статус ключа и связи, быстрые переходы. */
@Composable
private fun CommandCenter(vm: VM, st: DevAdminState, online: Int, onTab: (DevTab) -> Unit) {
    val look = LocalLook.current
    val a1 = Color(look.accent); val a2 = Color(look.accent2)
    val connected = st.clients.count { vm.link.adminConnected(it.id) }
    DevCard(tint = a1) {
        Box {
            Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(a1.copy(alpha = 0.34f), Color.Transparent, a2.copy(alpha = 0.26f)))))
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(50.dp).clip(CircleShape).background(Brush.linearGradient(listOf(a1, a2))), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Hub, null, tint = Color.White, modifier = Modifier.size(26.dp))
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("Командный центр", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                        Dim(raw(tr(if (vm.adminKeyPub.isBlank()) "Ключ не создан" else "Ключ активен") + " · " + tr("В сети") + ": $online/${st.clients.size}"))
                    }
                    PulseDot(if (connected > 0) Mocha.green else Mocha.overlay0, connected > 0)
                }
                ChipRow {
                    Chip("Клиенты", false) { onTab(DevTab.CLIENTS) }
                    Chip("Чаты", false) { onTab(DevTab.CHATS) }
                    Chip("Live", false) { onTab(DevTab.LIVE) }
                    Chip("Обновления", false) { onTab(DevTab.UPDATES) }
                }
            }
        }
    }
}

@Composable
private fun OverviewPanel(vm: VM, st: DevAdminState, inbox: List<SrcEvent>, onTab: (DevTab) -> Unit) {
    val now = System.currentTimeMillis()
    val online = st.clients.count { vm.link.adminConnected(it.id) || DevRules.presence(it.lastSeen, vm.data.dev.onlineMin, now) == 0 }
    val ev = remember(inbox) { inbox.map { it.e } }
    val week = remember(ev) { LogStats.buckets(ev, now - 14 * DevRules.DAY, now, 14).toList() }
    val types = remember(ev) { LogStats.byType(ev).take(5) }
    PanelScroll {
        Appear(0) { CommandCenter(vm, st, online, onTab) }
        if (vm.adminKeyPub.isBlank()) Appear(0) {
            DevCard(tint = Mocha.mauve) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.VpnKey, null, tint = Mocha.mauve)
                        Text("Начало работы", Modifier.padding(start = 8.dp), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    }
                    Dim("Создай ключ администратора: им подписываются твои команды клиентам. Закрытая часть хранится в защищённом виде и не попадает в бэкап. Затем добавь клиента по его Client ID.")
                    GButton("Создать ключ администратора", { vm.adminEnsureKey() }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.VpnKey)
                }
            }
        }
        Appear(1) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("В сети", "$online / ${st.clients.size}", Mocha.green, Icons.Filled.Group, Modifier.weight(1f))
                    StatTile("Журналов", "${st.recvs.size}", Mocha.blue, Icons.Filled.Description, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatTile("Событий", "${ev.size}", Mocha.mauve, Icons.Filled.Timeline, Modifier.weight(1f))
                    StatTile("Подключено", "${st.clients.count { vm.link.adminConnected(it.id) }}", Mocha.yellow, Icons.Filled.Hub, Modifier.weight(1f))
                }
            }
        }
        Appear(2) {
            DevCard {
                Column(Modifier.padding(14.dp)) {
                    Text("Активность за 14 дней", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    if (ev.isEmpty()) Dim("Пока нет принятых событий.") else BarChart(week, Mocha.mauve)
                }
            }
        }
        if (types.isNotEmpty()) Appear(3) {
            val colors = listOf(Mocha.mauve, Mocha.blue, Mocha.teal, Mocha.peach, Mocha.green)
            DevCard {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Donut(types.mapIndexed { i, p -> p.second.toFloat() to colors[i % colors.size] }, center = "${ev.size}")
                    Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        types.forEachIndexed { i, p ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(9.dp).clip(CircleShape).background(colors[i % colors.size]))
                                Text(typeLabel(p.first), Modifier.padding(start = 8.dp), fontSize = 12.sp)
                                Dim(" ${p.second}", size = 12)
                            }
                        }
                    }
                }
            }
        }
        if (st.lastError.isNotBlank()) Text(raw(tr("Последняя ошибка") + ": " + st.lastError), fontSize = 12.sp, color = Mocha.red)
        if (vm.adminStatus.isNotBlank()) Dim(vm.adminStatus)
        PanelStyleCard(vm)
    }
}

@Composable
private fun PanelStyleCard(vm: VM) {
    val d = vm.data.dev
    val hidden = d.uiHidden.split(',').toSet()
    DevCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Оформление панели", fontWeight = FontWeight.SemiBold)
            Dim("Акцент")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ACCENTS.forEachIndexed { i, p ->
                    Box(Modifier.size(32.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Brush.linearGradient(listOf(Color(p.first), Color(p.second))))
                        .border(if (i == d.uiAccent) 3.dp else 1.dp, if (i == d.uiAccent) Color.White else Color.White.copy(alpha = 0.3f), androidx.compose.foundation.shape.CircleShape)
                        .clickable { vm.devSet { it.copy(uiAccent = i) } })
                }
            }
            GSwitch("Liquid Glass", d.uiLiquid) { on -> vm.devSet { it.copy(uiLiquid = on) } }
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val pickBg = rememberPickerUri("image/*") { uri ->
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching
                    val name = vm.store.saveImage(bytes, "jpg")
                    vm.devSet { it.copy(uiBg = name) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GButton("Свой фон", pickBg, Modifier.weight(1f), icon = Icons.Filled.Download)
                if (d.uiBg.isNotBlank()) GButton("Убрать фон", { vm.devSet { it.copy(uiBg = "") } }, Modifier.weight(1f), icon = Icons.Filled.Close)
            }
            if (d.uiBg.isNotBlank() && d.uiLiquid) GSlider("Размытие фона", d.uiBgBlur, 0f..1f, { v -> vm.devSet { it.copy(uiBgBlur = v) } }, { "%d%%".format((it * 100).toInt()) })
            GSwitch("Меню вкладок справа", d.uiRailRight) { on -> vm.devSet { it.copy(uiRailRight = on) } }
            GSwitch("Подписи под иконками", d.uiRailLabels) { on -> vm.devSet { it.copy(uiRailLabels = on) } }
            GSwitch("Чат сразу на весь экран", d.uiFullDefault) { on -> vm.devSet { it.copy(uiFullDefault = on) } }
            GSlider("Плотность фона", d.uiDim, 0.4f..0.95f, { v -> vm.devSet { it.copy(uiDim = v) } }, { "%d%%".format((it * 100).toInt()) })
            GSlider("Размер текста", d.uiScale, 0.8f..1.4f, { v -> vm.devSet { it.copy(uiScale = v) } }, { "%d%%".format((it * 100).toInt()) })
            Dim("Вкладки в меню")
            ChipRow {
                DevTab.entries.filter { it != DevTab.OVERVIEW }.forEach { t ->
                    Chip(t.title, t.name !in hidden) { vm.devSet { c -> c.copy(uiHidden = (if (t.name in hidden) hidden - t.name else hidden + t.name).filter { it.isNotBlank() }.joinToString(",")) } }
                }
            }
            GButton("Сбросить оформление", { vm.devSet { it.copy(uiAccent = 0, uiRailRight = false, uiRailLabels = true, uiDim = 0.9f, uiScale = 1f, uiHidden = "", uiFullDefault = false, uiBg = "", uiLiquid = false, uiBgBlur = 0.5f) } }, Modifier.fillMaxWidth(), icon = Icons.Filled.Refresh)
        }
    }
}

@Composable
private fun ModeChips(vm: VM, c: DevClientRec) {
    ChipRow {
        Chip("Temporary Bridge", c.mode == DevMode.BRIDGE) { vm.adminSetMode(c.id, DevMode.BRIDGE) }
        Chip("Custom FTP Relay", c.mode == DevMode.FTP) { vm.adminSetMode(c.id, DevMode.FTP) }
        Chip("Direct Local / LAN", c.mode == DevMode.LAN) { vm.adminSetMode(c.id, DevMode.LAN) }
    }
}

@Composable
private fun ClientsPanel(vm: VM, st: DevAdminState) {
    var addDialog by remember { mutableStateOf(false) }
    var pull by remember { mutableStateOf<DevClientRec?>(null) }
    val now = System.currentTimeMillis()
    PanelScroll {
        GButton("Добавить клиента по ID", { addDialog = true }, Modifier.fillMaxWidth(), icon = Icons.Filled.PersonAdd)
        Dim("Введи Client ID человека (он виден ему под аватаром) и выбери способ подключения. Клиент отвечает сам, подтверждений от него не нужно; соединение держится в фоне, даже если панель закрыта.")
        if (vm.adminKeyPub.isBlank()) EmptyState("Нужен ключ администратора", "Создай его на вкладке «Обзор».", Icons.Filled.VpnKey)
        else if (st.clients.isEmpty()) EmptyState("Клиентов пока нет", "Добавь клиента по ID кнопкой выше.")
        st.clients.sortedByDescending { it.lastSeen }.forEachIndexed { i, c ->
            Appear(i) {
                val ls = vm.link.status["a:" + c.id]
                val sameVer = DevRules.sameVersion(c.vc, Ota.versionCode(vm.app))
                val pr = if (ls?.up == true) 0 else DevRules.presence(c.lastSeen, vm.data.dev.onlineMin, now).coerceAtLeast(1)
                val col = when (pr) { 0 -> Mocha.green; 1 -> Mocha.yellow; else -> Mocha.overlay0 }
                DevCard {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(c.name.ifBlank { c.id }, "", 48.dp, ring = col)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(raw(c.name.ifBlank { short(c.id) }), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1)
                                Text(raw(DevRules.prettyClientId(c.id)), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Mocha.subtext, maxLines = 1)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    PulseDot(col, pr == 0)
                                    Text(when (pr) { 0 -> "В сети"; 1 -> "Давно не выходил на связь"; else -> "Не отвечает" }, Modifier.padding(start = 6.dp), fontSize = 12.sp, color = col)
                                }
                            }
                            androidx.compose.material3.Switch(c.watch, { on -> vm.adminWatch(c.id, on) })
                        }
                        ModeChips(vm, c)
                        if (c.mode == DevMode.LAN) Field("IP клиента (необязательно: иначе поиск по сети)", c.lanHost, { t -> vm.adminSetLan(c.id, t.filter { ch -> !ch.isWhitespace() }) })
                        if (c.watch) {
                            val txt = if (ls == null) tr("Подключение…") else if (ls.up) tr("Канал открыт") + (if (c.door.isNotBlank()) " · " + c.door else "") + (if (ls.detail.isNotBlank()) " · " + ls.detail else "") else ls.detail.ifBlank { tr("Подключение…") }
                            Text(raw(txt), fontSize = 12.sp, color = if (ls?.up == true) Mocha.green else Mocha.subtext)
                        } else Dim("Соединение выключено: включи переключатель справа.")
                        if (c.vc > 0) {
                            val vtxt = if (sameVer) tr("Та же версия приложения") + " · " + c.ver.ifBlank { c.vc.toString() } else
                                tr("Версия не совпадает") + ": " + c.ver.ifBlank { c.vc.toString() } + " ≠ " + APP_VERSION + ". " + tr("Обнови оба телефона")
                            Text(raw(vtxt), fontSize = 12.sp, color = if (sameVer) Mocha.green else Mocha.yellow)
                        }
                        Dim(tr("Журнал на устройстве") + ": " + size(c.logBytes) + (if (c.net.isNotBlank()) " · " + c.net else "") + (if (c.proto > 0) " · proto ${c.proto}" else ""))
                        Dim(tr("Последний выход на связь") + ": " + (if (c.lastSeen > 0) stamp(c.lastSeen) else "—"))
                        if (c.err.isNotBlank()) Text(raw(tr("Последняя ошибка") + ": " + c.err), fontSize = 12.sp, color = Mocha.red)
                        if (c.updState.isNotBlank()) Dim(tr("Обновление") + ": " + c.updState)
                        if (c.keyChanged) {
                            Text("Ключ клиента изменился: сообщения не принимаются. Если клиент переустанавливал приложение, прими новый ключ.", fontSize = 12.sp, color = Mocha.red)
                            GButton("Принять новый ключ", { vm.adminAcceptNewKey(c.id) }, Modifier.fillMaxWidth(), icon = Icons.Filled.VpnKey)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            GButton("Запросить историю", { pull = c }, Modifier.weight(1f), primary = true, icon = Icons.AutoMirrored.Filled.Send)
                            IconBtn(Icons.Filled.Delete, { vm.adminForget(c.id) })
                        }
                    }
                }
            }
        }
        if (vm.adminStatus.isNotBlank()) Dim(vm.adminStatus)
    }
    pull?.let { c -> PullDialog(vm, c) { pull = null } }
    if (addDialog) AddClientDialog(vm, onClose = { addDialog = false })
}

@Composable
private fun AddClientDialog(vm: VM, onClose: () -> Unit) {
    var id by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    GAlertDialog(
        onDismissRequest = onClose, containerColor = panelFill(), tonalElevation = 0.dp,
        title = { Text("Добавить клиента") },
        text = {
            Column {
                Dim("Client ID виден человеку под аватаром, кнопка рядом копирует его.")
                Field("ID клиента", id, { id = it; err = null })
                Field("Имя (необязательно)", name, { name = it })
                err?.let { Text(it, fontSize = 13.sp, color = Color(0xFFFF5B5B)) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (!vm.adminAddManual(id, name)) { err = tr("Неверный формат ID"); return@TextButton }
                onClose()
            }) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Отмена") } },
    )
}

@Composable
private fun PullDialog(vm: VM, c: DevClientRec, onClose: () -> Unit) {
    var period by remember { mutableIntStateOf(1) }
    GAlertDialog(
        onDismissRequest = onClose, containerColor = panelFill(), tonalElevation = 0.dp,
        title = { Text("Запрос истории") },
        text = {
            Column {
                Text(raw(c.name.ifBlank { short(c.id) }), fontWeight = FontWeight.SemiBold)
                ChipRow {
                    Chip("Сутки", period == 1) { period = 1 }
                    Chip("Неделя", period == 2) { period = 2 }
                    Chip("Месяц", period == 3) { period = 3 }
                    Chip("Всё", period == 0) { period = 0 }
                }
                Dim("Живой журнал идёт сам. Здесь можно дополнительно выгрузить сохранённую на телефоне историю: она придёт отдельным файлом. Через мост передаётся не больше последних 1000 записей.")
            }
        },
        confirmButton = {
            TextButton(enabled = !vm.adminBusy, onClick = {
                val span = when (period) { 1 -> DevRules.DAY; 2 -> 7 * DevRules.DAY; 3 -> 30 * DevRules.DAY; else -> 0L }
                vm.adminPull(c.id, if (span == 0L) 0L else System.currentTimeMillis() - span)
                onClose()
            }) { Text("Запросить") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Отмена") } },
    )
}

private fun clientName(st: DevAdminState, cid: String): String = st.clients.firstOrNull { it.id == cid }?.name?.ifBlank { null } ?: short(cid)

/** Корневые чаты по свежести; ветки сразу под своим родителем. Ветки, чей родитель не пришёл, идут как обычные чаты. */
private fun treeOrder(l: List<SharedChat>): List<SharedChat> {
    val ids = l.map { it.id }.toSet()
    val kids = l.filter { it.parentId.isNotBlank() && it.parentId in ids }.groupBy { it.parentId }
    val out = ArrayList<SharedChat>()
    fun add(c: SharedChat, depth: Int) { out.add(c); if (depth < 8) kids[c.id]?.sortedBy { it.branchFrom }?.forEach { add(it, depth + 1) } }
    l.filter { it.parentId.isBlank() || it.parentId !in ids }.sortedByDescending { it.updated }.forEach { add(it, 0) }
    return out
}

// ------------------------------------------------------------------ вкладка «Чаты»

private fun hhmm(ts: Long): String = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).format(java.util.Date(ts))

/** «5 мин назад», «вчера 14:02», иначе дата. Русские слова — ключи перевода. */
/** Статус чата у юзера: «сейчас в чате» / «заходил: …» / «не заходил». На этом же телефоне берётся вживую, иначе — на момент запроса. */
private fun seenText(open: Boolean, seen: Long): String = when {
    open -> tr("сейчас в чате")
    seen > 0 -> tr("заходил") + ": " + rel(seen)
    else -> tr("не заходил")
}

private fun rel(ts: Long): String {
    if (ts <= 0) return ""
    val d = System.currentTimeMillis() - ts
    return when {
        d < 60_000 -> tr("сейчас")
        d < 3_600_000 -> (d / 60_000).toString() + " " + tr("мин назад")
        d < 86_400_000 -> (d / 3_600_000).toString() + " " + tr("ч назад")
        d < 172_800_000 -> tr("вчера") + " " + hhmm(ts)
        else -> LogFmt.day(ts)
    }
}

private fun chatTokens(c: SharedChat): Int = c.messages.sumOf { Tok.est(it.text) }
private fun fmtK(n: Int): String = if (n >= 1000) "%.1fk".format(n / 1000.0) else n.toString()

private fun chatMatches(c: SharedChat, q: String): Boolean =
    q.isEmpty() || c.character.contains(q, true) || c.persona.contains(q, true) || c.title.contains(q, true) || c.messages.any { it.text.contains(q, true) }

/** Что скачиваем: один чат, все чаты клиента или вообще все. */
private class ExportTarget(val chat: SharedChat? = null, val cid: String? = null)

/** Вкладка «Чаты»: список и чтение переписки клиентов с Trusted admin, в теме самого администратора (как обычные чаты приложения). */
@Composable
private fun ChatsPanel(vm: VM, st: DevAdminState, base: Look) {
    val v = vm.adminChats
    var open by remember { mutableStateOf<Pair<String, String>?>(null) }
    var export by remember { mutableStateOf<ExportTarget?>(null) }
    CompositionLocalProvider(LocalLook provides base, LocalContentColor provides textColor(base)) {
        Box(Modifier.fillMaxSize()) {
            Backdrop(base)
            val sel = open?.let { (cid, id) -> v.got[cid]?.firstOrNull { it.id == id }?.let { cid to it } }
            LaunchedEffect(sel == null) { if (sel == null) devFull = false }
            if (sel != null) {
                val all = v.got[sel.first].orEmpty()
                val ct = all.firstOrNull { it.characterId == sel.second.characterId && it.charAvatar.isNotBlank() }?.charAvatar.orEmpty()
                val pt = all.firstOrNull { it.personaId == sel.second.personaId && it.personaAvatar.isNotBlank() }?.personaAvatar.orEmpty()
                SharedChatView(
                    vm, sel.first, sel.second, ct, pt,
                    onExport = { export = ExportTarget(chat = sel.second) },
                    onBack = { open = null; devFull = false },
                )
            } else ChatsList(vm, st, v, onOpen = { cid, id -> open = cid to id; devFull = vm.data.dev.uiFullDefault }, onExport = { export = it })
            export?.let { ExportSheet(it, st, v) { export = null } }
        }
    }
}

@Composable
private fun ChatsList(vm: VM, st: DevAdminState, v: AdminChatsView, onOpen: (String, String) -> Unit, onExport: (ExportTarget) -> Unit) {
    var query by remember { mutableStateOf("") }
    val q = query.trim()
    val answered = v.asked.count { v.got[it] != null }
    val total = v.got.values.sumOf { it.size }
    val msgs = v.got.values.sumOf { l -> l.sumOf { it.messages.size } }
    LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "hero") { ChatsHero(vm, v, answered, total, msgs, onExport) }
        if (total > 0) item(key = "search") { Field("Поиск по чатам и сообщениям", query, { query = it }) }
        if (v.asked.isEmpty()) item(key = "empty") {
            EmptyState("Чаты не запрошены", "Нажми «Запросить чаты»: клиент с включённым Trusted admin пришлёт свои переписки.", Icons.Filled.Chat)
        }
        for (cid in v.asked) {
            val chats = v.got[cid]
            item(key = "h$cid") { ClientHeader(st, v, cid, chats, onExport) }
            if (chats != null) {
                val shown = treeOrder(chats).filter { chatMatches(it, q) }
                if (shown.isEmpty() && chats.isNotEmpty()) item(key = "n$cid") { Dim("Ничего не найдено") }
                items(shown, key = { cid + it.id }) { c ->
                    val thumb = chats.firstOrNull { it.characterId == c.characterId && it.charAvatar.isNotBlank() }?.charAvatar.orEmpty()
                    val live = vm.adminSelf(cid)
                    val isOpen = if (live) vm.openChatId == c.id else c.open
                    val seen = if (live) vm.chat(c.id)?.seen ?: c.seen else c.seen
                    ChatCard(c, thumb, isOpen, seen, nested = c.parentId.isNotBlank() && chats.any { it.id == c.parentId },
                        onOpen = { onOpen(cid, c.id) }, onExport = { onExport(ExportTarget(chat = c)) })
                }
            }
        }
        item(key = "pad") { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun ChatsHero(vm: VM, v: AdminChatsView, answered: Int, total: Int, msgs: Int, onExport: (ExportTarget) -> Unit) {
    val look = LocalLook.current
    val a1 = Color(look.accent); val a2 = Color(look.accent2)
    val faint = LocalContentColor.current.copy(alpha = 0.62f)
    Glass(Modifier.fillMaxWidth(), tint = a1, alpha = 0.30f) {
        Box {
            Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(a1.copy(alpha = 0.34f), Color.Transparent, a2.copy(alpha = 0.26f)))))
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).clip(CircleShape).background(Brush.linearGradient(listOf(a1, a2))), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Chat, null, tint = Color.White)
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("Чаты клиентов", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        Text(raw(tr("Клиентов") + ": $answered/${v.asked.size} · " + tr("Чатов") + ": $total · " + tr("Сообщений") + ": $msgs"), fontSize = 12.sp, color = faint)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GButton("Запросить чаты", { vm.adminRequestChats() }, Modifier.weight(1f), primary = true, icon = Icons.AutoMirrored.Filled.Send)
                    if (total > 0) GButton("Скачать всё", { onExport(ExportTarget()) }, Modifier.weight(1f), icon = Icons.Filled.Download)
                }
                if (vm.adminStatus.isNotBlank()) Text(raw(vm.adminStatus), fontSize = 12.sp, color = faint)
            }
        }
    }
}

@Composable
private fun ClientHeader(st: DevAdminState, v: AdminChatsView, cid: String, chats: List<SharedChat>?, onExport: (ExportTarget) -> Unit) {
    val name = clientName(st, cid)
    val denied = cid in v.denied
    val late = chats == null && !denied && System.currentTimeMillis() - v.ts > 45_000
    val (label, col) = when {
        denied -> raw(tr("Отказ")) to Mocha.red
        late -> raw(tr("Нет ответа")) to Mocha.red
        chats == null -> raw(tr("Ожидание")) to Mocha.yellow
        chats.isEmpty() -> raw(tr("Пусто")) to Mocha.overlay0
        else -> raw(tr("Чатов") + ": " + chats.size) to Mocha.green
    }
    val msg = when {
        denied -> when (v.reasons[cid]) {
            "pinned" -> "Клиент закреплён за другим администратором (другой ключ): отвяжи его у клиента и подключись заново"
            "key" -> "Ключ администратора не закреплён у клиента: подключись заново"
            else -> "У клиента выключен Trusted admin: чаты не переданы"
        }
        late -> "Клиент не ответил за 45 с: нужен включённый Trusted admin и связь (при VPN смени маршрут в настройках связи клиента)"
        chats == null -> "Ожидание ответа…"
        chats.isEmpty() -> "Нет доступных чатов"
        else -> ""
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(name, "", 38.dp, ring = col)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(raw(name), fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (msg.isNotEmpty()) Text(msg, fontSize = 11.sp, color = LocalContentColor.current.copy(alpha = 0.6f))
        }
        if (chats == null && !denied && !late) CircularLoader()
        Tag(label, col)
        if (!chats.isNullOrEmpty()) IconBtn(Icons.Filled.Download, { onExport(ExportTarget(cid = cid)) }, size = 36.dp)
    }
}

@Composable
private fun ChatCard(c: SharedChat, thumb: String, open: Boolean, seen: Long, nested: Boolean, onOpen: () -> Unit, onExport: () -> Unit) {
    val look = LocalLook.current
    val acc = Color(look.accent)
    val tokens = remember(c) { chatTokens(c) }
    val last = c.messages.lastOrNull()
    Box(
        Modifier.fillMaxWidth()
            .then(if (nested) Modifier.drawBehind { drawLine(acc.copy(alpha = 0.55f), Offset(8.dp.toPx(), 0f), Offset(8.dp.toPx(), size.height), 2.dp.toPx(), StrokeCap.Round) } else Modifier)
            .padding(start = if (nested) 20.dp else 0.dp),
    ) {
        Glass(Modifier.fillMaxWidth(), alpha = 0.32f, onClick = onOpen) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                ThumbAvatar(c.character.ifBlank { "?" }, thumb, 54.dp, Modifier.padding(end = 12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(raw(c.character.ifBlank { c.title }), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(raw(rel(c.updated)), fontSize = 11.sp, color = LocalContentColor.current.copy(alpha = 0.55f))
                    }
                    if (c.persona.isNotBlank()) Text(raw("× " + c.persona), fontSize = 12.sp, color = acc, maxLines = 1)
                    Text(raw(last?.text.orEmpty().replace('\n', ' ').ifBlank { "…" }), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        fontSize = 13.sp, color = LocalContentColor.current.copy(alpha = 0.7f))
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Tag(raw(c.messages.size.toString() + " " + tr("сообщ.")), Mocha.blue)
                        Tag(raw("≈" + fmtK(tokens) + " " + tr("ток.")), Mocha.teal)
                        if (c.parentId.isNotBlank()) Tag(raw(tr("ветка") + (if (c.branchFrom >= 0) " #${c.branchFrom}" else "")), Mocha.peach)
                    }
                    Text(raw((if (open) "● " else "") + seenText(open, seen)), fontSize = 11.sp, color = if (open) Mocha.green else LocalContentColor.current.copy(alpha = 0.55f))
                }
                IconBtn(Icons.Filled.Download, onExport, size = 38.dp)
            }
        }
    }
}

// ------------------------------------------------------------------ скачивание чатов

@Composable
private fun ExportSheet(target: ExportTarget, st: DevAdminState, v: AdminChatsView, onDismiss: () -> Unit) {
    var fmt by remember { mutableStateOf(ChatExport.Fmt.TXT) }
    val single = target.chat
    val groups: List<Pair<String, List<SharedChat>>> = when {
        single != null -> emptyList()
        target.cid != null -> listOf(clientName(st, target.cid) to v.got[target.cid].orEmpty())
        else -> v.got.entries.map { (cid, l) -> clientName(st, cid) to l }
    }
    val count = if (single != null) 1 else groups.sumOf { it.second.size }
    val save = rememberExporter(single?.let { ChatExport.fileName(it, fmt) } ?: "chat.txt", fmt.mime) { single?.let { ChatExport.render(it, fmt) }.orEmpty() }
    val zipName = ChatExport.safeName(if (target.cid != null) groups.firstOrNull()?.first.orEmpty() else "glasstavern-chats") + "-" + fmt.ext + ".zip"
    val zip = rememberStreamExporter(zipName) { out -> ChatExport.zip(out, groups.ifEmpty { listOf("" to listOfNotNull(single)) }, fmt) }
    val look = LocalLook.current
    Sheet(onDismiss) {
        Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Color(look.accent), Color(look.accent2)))), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Download, null, tint = Color.White)
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text("Скачать чаты", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Dim(raw(tr("Чатов") + ": $count"))
                }
            }
            Dim("Формат")
            ChipRow { ChatExport.Fmt.entries.forEach { f -> Chip(f.title, fmt == f) { fmt = f } } }
            Dim(when (fmt) {
                ChatExport.Fmt.TXT -> "Простой текст: имена, номера, время и текст сообщений."
                ChatExport.Fmt.MD -> "Markdown: заголовок, имена жирным, удобно открывать в заметках."
                ChatExport.Fmt.JSON -> "Все поля как пришли от клиента (id, номера, время, ветки). Без аватарок и карточки."
                ChatExport.Fmt.ST -> "JSONL SillyTavern: этот файл можно импортировать обратно кнопкой «Импорт чата»."
            })
            if (single != null) {
                val preview = remember(single, fmt) { ChatExport.render(single, fmt).take(420) }
                Glass(Modifier.fillMaxWidth(), alpha = 0.18f) {
                    Text(raw(preview + if (preview.length >= 420) "…" else ""), Modifier.padding(12.dp), fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        color = LocalContentColor.current.copy(alpha = 0.75f), maxLines = 9, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                GButton("Сохранить файл", save, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Download)
                GButton("ZIP из одного чата", zip, Modifier.fillMaxWidth(), icon = Icons.Filled.Archive)
            } else {
                Dim(raw(tr("Каждый чат — отдельным файлом внутри ZIP") + (if (groups.count { it.second.isNotEmpty() } > 1) tr(", по папкам клиентов.") else ".")))
                GButton("Скачать ZIP", zip, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Archive)
            }
            Dim("Файлы расшифрованы и лежат у тебя открытым текстом: храни их осторожно.")
        }
    }
}

// ------------------------------------------------------------------ чат клиента

@Composable
private fun PluginPlaque(mi: MsgInject) {
    val (icon, col) = when (mi.plugin) {
        CoinPlugin.ID -> Icons.Filled.MonetizationOn to Color(0xFFE0A93B)
        DevilPlugin.ID -> Icons.Filled.LocalFireDepartment to Color(0xFFFF6A3D)
        DirectorPlugin.ID -> Icons.Filled.Movie to Mocha.mauve
        NotesPlugin.ID -> Icons.Filled.Description to Mocha.blue
        else -> Icons.Filled.Extension to Mocha.lavender
    }
    val label = if (mi.label.isBlank()) tr(PluginRegistry.manifest(mi.plugin)?.name ?: mi.plugin) else injectLabel(mi.label)
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.clip(shape).background(col.copy(alpha = 0.16f)).border(1.dp, col.copy(alpha = 0.5f), shape).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = col, modifier = Modifier.size(13.dp))
        Text(raw(label), Modifier.padding(start = 4.dp), fontSize = 11.sp, color = col, maxLines = 1)
    }
}

@Composable
private fun DayPill(day: String) {
    val shape = RoundedCornerShape(50)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(raw(day), Modifier.clip(shape).background(Color.White.copy(alpha = 0.08f)).border(1.dp, Color.White.copy(alpha = 0.14f), shape).padding(horizontal = 12.dp, vertical = 3.dp),
            fontSize = 11.sp, color = LocalContentColor.current.copy(alpha = 0.6f))
    }
}

@Composable
private fun TypingBubble(name: String, thumb: String) {
    val look = LocalLook.current
    val t = rememberInfiniteTransition(label = "typing")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        if (look.showAvatars) { ThumbAvatar(name, thumb, look.avatarSize.dp); Spacer(Modifier.width(8.dp)) }
        Glass(shape = RoundedCornerShape(look.bubbleCorner.dp), alpha = look.bubbleBotAlpha) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (i in 0 until 3) {
                    val a by t.animateFloat(0.2f, 1f, infiniteRepeatable(tween(560, delayMillis = i * 150, easing = LinearEasing), RepeatMode.Reverse), label = "dot$i")
                    Box(Modifier.size(7.dp).clip(CircleShape).background(LocalContentColor.current.copy(alpha = a)))
                }
            }
        }
    }
}

/** Плашка сообщения: градиент у юзера, стекло у бота, номер и время в шапке, плашки плагинов под сообщением, длинный текст сворачивается. */
@Composable
private fun AdminBubble(c: SharedChat, m: SharedMsg, thumb: String, inj: List<MsgInject>, onClick: () -> Unit) {
    val look = LocalLook.current
    val isUser = m.role == "user"
    val acc = Color(look.accent); val acc2 = Color(look.accent2)
    val r = look.bubbleCorner.dp
    val tail = if (look.bubbleTail) 4.dp else r
    val shape = if (isUser) RoundedCornerShape(r, r, tail, r) else RoundedCornerShape(r, r, r, tail)
    val italic = lerp(textColor(look), acc, 0.65f)
    val faint = LocalContentColor.current.copy(alpha = 0.55f)
    val name = if (isUser) c.persona.ifBlank { "User" } else c.character.ifBlank { "Bot" }
    var expanded by remember(m.id, m.num) { mutableStateOf(false) }
    val long = m.text.length > 700
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom,
    ) {
        if (!isUser && look.showAvatars) { ThumbAvatar(name, thumb, look.avatarSize.dp); Spacer(Modifier.width(8.dp)) }
        Column(Modifier.weight(1f, fill = false).widthIn(max = look.chatWidth.dp), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
            Row(Modifier.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(raw(name), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (isUser) acc else faint, maxLines = 1)
                if (m.num > 0) Text(raw("#" + m.num), Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f)).padding(horizontal = 6.dp, vertical = 1.dp), fontSize = 10.sp, color = faint)
                if (look.showTime && m.time > 0) Text(raw(hhmm(m.time)), fontSize = 10.sp, color = faint)
            }
            Glass(alpha = if (isUser) look.bubbleUserAlpha else look.bubbleBotAlpha, tint = if (isUser) acc else Color.White, shape = shape, onClick = onClick) {
                Column(
                    Modifier.then(if (isUser) Modifier.background(Brush.linearGradient(listOf(acc.copy(alpha = 0.26f), acc2.copy(alpha = 0.12f)))) else Modifier)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    androidx.compose.material3.Text(
                        remember(m.text, italic) { styled(m.text.ifEmpty { "…" }, italic) }, fontSize = look.msgFont.sp, lineHeight = (look.msgFont * 1.42f).sp,
                        maxLines = if (long && !expanded) 12 else Int.MAX_VALUE, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    if (long) Text(if (expanded) "Свернуть" else "Показать полностью", Modifier.padding(top = 6.dp).clickable { expanded = !expanded }, fontSize = 12.sp, color = acc)
                }
            }
            if (inj.isNotEmpty()) Row(Modifier.padding(top = 5.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                inj.forEach { PluginPlaque(it) }
            }
        }
        if (isUser && look.showAvatars) { Spacer(Modifier.width(8.dp)); ThumbAvatar(name, thumb, look.avatarSize.dp) }
    }
}

@Composable
private fun SharedChatView(
    vm: VM, cid: String, c: SharedChat, charThumb: String, personaThumb: String,
    onExport: () -> Unit, onBack: () -> Unit,
) {
    val look = LocalLook.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val busy = vm.adminGenBusy == c.id
    val error = vm.adminGenError
    var draft by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf<SharedMsg?>(null) }
    var editing by remember { mutableStateOf<SharedMsg?>(null) }
    var editText by remember { mutableStateOf("") }
    var del by remember { mutableStateOf<Set<Int>?>(null) }
    var showPlug by remember { mutableStateOf(false) }
    var showCoin by remember { mutableStateOf(false) }
    var showDevil by remember { mutableStateOf(false) }
    var showDir by remember { mutableStateOf(false) }
    // плагины админа работают с «теневой» копией этого чата (VM.adminShadow); ключ нужен листам плагинов вместо chatId
    val key = remember(c) { vm.adminShadow(cid, c) }
    DisposableEffect(cid, c.id) { onDispose { vm.adminShadowDrop(cid, c.id) } }
    BackHandler { if (devFull) devFull = false else onBack() }
    SoundChatHost()
    val faint = LocalContentColor.current.copy(alpha = 0.6f)
    val who = c.character.ifBlank { c.title }
    val tokens = remember(c) { chatTokens(c) }
    val live = vm.adminSelf(cid)
    val status = seenText(if (live) vm.openChatId == c.id else c.open, if (live) vm.chat(c.id)?.seen ?: c.seen else c.seen)
    val rows = remember(c.messages) {
        buildList<Any> {
            var last = ""
            for (m in c.messages) {
                val d = if (m.time > 0) LogFmt.day(m.time) else ""
                if (d.isNotEmpty() && d != last) { add(d); last = d }
                add(m)
            }
        }
    }
    val state = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(c.id, rows.size, busy) { if (rows.isNotEmpty()) state.scrollToItem(if (busy) rows.size else rows.lastIndex) }
    val atBottom by remember { derivedStateOf { val li = state.layoutInfo; li.totalItemsCount == 0 || (li.visibleItemsInfo.lastOrNull()?.index ?: 0) >= li.totalItemsCount - 2 } }

    Column(Modifier.fillMaxSize().then(if (devFull) Modifier.statusBarsPadding() else Modifier)) {
        // шапка
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).glass(alpha = look.glassAlpha).padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(Icons.AutoMirrored.Filled.ArrowBack, { if (devFull) devFull = false else onBack() })
            ThumbAvatar(who, charThumb, 38.dp)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(raw(who + if (c.parentId.isNotBlank()) " · " + tr("ветка") else ""), fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(raw((if (c.persona.isNotBlank()) c.persona + " · " else "") + c.messages.size + " " + tr("сообщ.") + " · ≈" + fmtK(tokens) + " " + tr("ток.") + " · " + status), fontSize = 11.sp, color = faint, maxLines = 1)
            }
            IconBtn(Icons.Filled.Download, onExport)
            IconBtn(if (devFull) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen, { devFull = !devFull })
            if (devFull) IconBtn(Icons.Filled.Close, { devFull = false; onBack() })
        }
        Box(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(look.gap.dp)) {
                items(rows) { r ->
                    if (r is String) DayPill(r)
                    else if (r is SharedMsg) AdminBubble(c, r, if (r.role == "user") personaThumb else charThumb, vm.adminInjectsOf(r.id)) { menu = r }
                }
                if (busy) item { TypingBubble(who, charThumb) }
            }
            if (!atBottom) Box(
                Modifier.align(Alignment.BottomEnd).padding(14.dp).size(42.dp).clip(CircleShape)
                    .background(Brush.linearGradient(listOf(Color(look.accent), Color(look.accent2)))).clickable { scope.launch { state.animateScrollToItem((rows.size - 1).coerceAtLeast(0)) } },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.KeyboardArrowDown, null, tint = Color.White) }
        }
        Column(Modifier.navigationBarsPadding().imePadding()) {
            Text("Правки и ответы ИИ уходят клиенту в его чат, если у него включён Trusted admin", Modifier.padding(horizontal = 14.dp), fontSize = 11.sp,
                color = LocalContentColor.current.copy(alpha = 0.5f))
            if (error.isNotBlank()) ErrorBanner(error, {}, null)
            PendingPluginsRow(key, { showPlug = true }, { showCoin = true }, { showDevil = true })
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
                IconBtn(Icons.Filled.Extension, { showPlug = true }, Modifier.padding(bottom = 4.dp), size = 40.dp)
                Box(Modifier.weight(1f).glass(alpha = look.glassAlpha).padding(horizontal = 14.dp, vertical = 10.dp)) {
                    if (draft.isEmpty()) Text("Сообщение от лица юзера", color = LocalContentColor.current.copy(alpha = 0.45f))
                    androidx.compose.foundation.text.BasicTextField(
                        draft, { draft = it }, Modifier.fillMaxWidth(), maxLines = 6,
                        textStyle = androidx.compose.ui.text.TextStyle(color = LocalContentColor.current, fontSize = 16.sp, fontFamily = fontOf(look)),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(look.accent)),
                    )
                }
                Spacer(Modifier.width(8.dp))
                DirectorToolButton(key) { showDir = true }
                ComposerToolButtons(key, { showCoin = true }, { showDevil = true })
                if (busy) IconBtn(Icons.Filled.Close, { vm.adminChatStop() }, Modifier.padding(bottom = 2.dp), size = 44.dp)
                else {
                    IconBtn(Icons.AutoMirrored.Filled.Send, { val t = draft.trim(); if (t.isNotEmpty()) { vm.adminSend(cid, c.id, t); draft = "" } }, Modifier.padding(bottom = 2.dp), size = 44.dp)
                    Box(
                        Modifier.padding(start = 2.dp, bottom = 2.dp).size(44.dp).clip(CircleShape)
                            .background(Brush.linearGradient(listOf(Color(look.accent), Color(look.accent2)))).clickable { vm.adminChatReply(cid, c.id) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
                }
            }
        }
    }

    if (showPlug) ChatPluginSheet(key, null, { showCoin = true }, { showDevil = true }, { showDir = true }) { showPlug = false }
    if (showDir && vm.pluginEnabled(DirectorPlugin.ID)) DirectorSheet(key) { showDir = false }
    if (showCoin && vm.pluginEnabled(CoinPlugin.ID)) CoinSheet(key) { showCoin = false }
    if (showDevil && vm.pluginEnabled(DevilPlugin.ID)) DevilSheet(key) { showDevil = false }

    menu?.let { m ->
        Sheet({ menu = null }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(raw("#" + m.num + " · " + if (m.role == "user") c.persona.ifBlank { "User" } else c.character.ifBlank { "Bot" }), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(raw("≈" + Tok.est(m.text) + " " + tr("ток.")), fontSize = 12.sp, color = faint)
            }
            ActionRow(Icons.Filled.ContentCopy, "Копировать") {
                clip.setText(AnnotatedString(m.text)); menu = null
                android.widget.Toast.makeText(ctx, tr("Скопировано"), android.widget.Toast.LENGTH_SHORT).show()
            }
            ActionRow(Icons.Filled.Edit, "Редактировать") { editing = m; editText = m.text; menu = null }
            ActionRow(Icons.Filled.Delete, "Удалить", danger = true) { del = setOf(m.num); menu = null }
            ActionRow(Icons.Filled.DeleteSweep, "Удалить это и все ниже", danger = true) { del = c.messages.filter { it.num >= m.num }.map { it.num }.toSet(); menu = null }
        }
    }
    editing?.let { m ->
        GAlertDialog(
            onDismissRequest = { editing = null }, containerColor = panelFill(), tonalElevation = 0.dp,
            title = { Text(raw("#" + m.num)) },
            text = { Field("Сообщение", editText, { editText = it }, lines = 6, maxLines = 14) },
            confirmButton = { TextButton({ vm.adminChatEdit(cid, c.id, m.num, editText); editing = null }) { Text("Сохранить") } },
            dismissButton = { TextButton({ editing = null }) { Text("Отмена") } },
        )
    }
    del?.let { ns -> ConfirmDialog("Удалить сообщения?", raw("" + ns.size), { vm.adminChatDelete(cid, c.id, ns); del = null }, { del = null }) }
}

@Composable
private fun LivePanel(vm: VM, st: DevAdminState) {
    var openRec by remember { mutableStateOf<DevRecv?>(null) }
    var delRec by remember { mutableStateOf<DevRecv?>(null) }
    BackHandler(openRec != null) { openRec = null }
    openRec?.let { LogViewer(st, it) { openRec = null }; return }
    var client by remember { mutableStateOf("") }
    var cats by remember { mutableStateOf(emptySet<String>()) }
    val feed = vm.link.liveFeed
    val rows = feed.filter { (client.isBlank() || it.cid == client) && catMatch(cats, it.e.type) }.takeLast(200).asReversed()
    PanelScroll {
        ChipRow { listOf(CAT_MSG, CAT_NET, CAT_APP, CAT_DEV, CAT_ERR).forEach { c -> Chip(catLabel(c), c in cats) { cats = if (c in cats) cats - c else cats + c } } }
        if (st.clients.isNotEmpty()) ChipRow {
            Chip("Все клиенты", client.isBlank()) { client = "" }
            st.clients.forEach { c -> Chip(raw(c.name.ifBlank { short(c.id) }), client == c.id) { client = if (client == c.id) "" else c.id } }
        }
        if (rows.isEmpty()) EmptyState("Пока тихо", "Живые события появятся здесь, как только подключённый клиент что-нибудь сделает. Всё сохраняется и доступно во вкладках «Журналы», «Поиск» и «Шкала».", Icons.Filled.Timeline)
        for (s in rows) EventRow(s, st.clients.firstOrNull { it.id == s.cid }?.name.orEmpty().ifBlank { short(s.cid) })
        val rec = st.recvs.filter { it.scope == "live" }.sortedByDescending { it.ts }
        if (rec.isNotEmpty()) {
            SectionTitle("ЗАПИСАННЫЕ СЕССИИ")
            for (r in rec) DevCard(onClick = { openRec = r }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(raw(st.clients.firstOrNull { it.id == r.cid }?.name.orEmpty().ifBlank { short(r.cid) }), fontWeight = FontWeight.SemiBold)
                        Dim(stamp(r.ts) + " · " + tr("Записей") + ": ${r.events} · " + size(r.bytes.toLong()))
                    }
                    IconBtn(Icons.Filled.Delete, { delRec = r })
                }
            }
        }
    }
    delRec?.let { r -> ConfirmDialog("Удалить запись?", "Файл будет удалён с этого устройства.", { vm.adminDeleteRecv(r.cid, r.id); delRec = null }, { delRec = null }) }
}

@Composable
private fun UpdatesPanel(vm: VM, st: DevAdminState) {
    var notes by remember { mutableStateOf("") }
    val pick = rememberPickerUri("*/*") { uri -> vm.adminPublishUpdate(uri, notes.trim()) }
    val u = st.update
    PanelScroll {
        DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Новая версия приложения", fontWeight = FontWeight.SemiBold)
                Dim("Загрузи .apk этого же приложения (тот же ключ подписи, версия выше установленной). Подключённые клиенты получат уведомление; по нажатию они сделают бэкап, установят версию и сами восстановят данные.")
                Field("Что нового (необязательно)", notes, { notes = it.take(300) })
                GButton("Выбрать APK и разослать", pick, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Download)
                if (vm.adminBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (vm.adminStatus.isNotBlank()) Text(raw(vm.adminStatus), fontSize = 13.sp)
            }
        }
        if (u != null) DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(raw(tr("Выложено") + ": " + u.version + " (" + u.vc + ")"), fontWeight = FontWeight.SemiBold)
                Dim(size(u.size) + " · " + stamp(u.ts) + " · SHA-256 " + u.sha.take(12))
                st.clients.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(raw(c.name.ifBlank { short(c.id) }), fontSize = 13.sp, maxLines = 1)
                            Dim(tr("Версия") + ": " + c.ver.ifBlank { "—" } + (if (c.updState.isNotBlank()) " · " + c.updState else ""), size = 11)
                        }
                        if (vm.link.adminConnected(c.id)) TextButton(onClick = { vm.adminAnnounce(c.id) }) { Text("Отправить") }
                    }
                }
                GButton("Снять обновление", { vm.adminClearUpdate() }, Modifier.fillMaxWidth(), icon = Icons.Filled.Delete)
            }
        }
        Dim("LAN и FTP передают любые файлы. Через Temporary Bridge файл уходит вложением: публичный ntfy.sh пропускает только небольшие, для больших укажи свой мост или выбери FTP / LAN.")
    }
}

@Composable
private fun LogsPanel(vm: VM, st: DevAdminState) {
    var open by remember { mutableStateOf<DevRecv?>(null) }
    var del by remember { mutableStateOf<DevRecv?>(null) }
    BackHandler(open != null) { open = null }
    val o = open
    if (o != null) { LogViewer(st, o) { open = null }; return }
    PanelScroll {
        val hist = st.recvs.filter { it.scope != "live" }
        if (hist.isEmpty()) EmptyState("Журналов пока нет", "Здесь лежит история, запрошенная у клиентов. Записи живого потока — на вкладке Live.", Icons.Filled.Description)
        hist.sortedByDescending { it.ts }.forEachIndexed { i, r ->
            Appear(i) {
                val name = st.clients.firstOrNull { it.id == r.cid }?.name.orEmpty().ifBlank { short(r.cid) }
                DevCard(onClick = { open = r }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(raw(name), fontWeight = FontWeight.SemiBold)
                            Dim(stamp(r.ts) + " · " + tr("Записей") + ": ${r.events} · " + size(r.bytes.toLong()))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Tag(tr(scopeLabel(r.scope)), Mocha.blue)
                                if (r.withContent) Tag(tr("Есть текст"), Mocha.peach)
                                if (r.selfInitiated) Tag(tr("По инициативе пользователя"), Mocha.teal)
                            }
                        }
                        IconBtn(Icons.Filled.Delete, { del = r })
                    }
                }
            }
        }
    }
    del?.let { r -> ConfirmDialog("Удалить журнал?", "Файл будет удалён с этого устройства.", { vm.adminDeleteRecv(r.cid, r.id); del = null }, { del = null }) }
}

@Composable
private fun LogViewer(st: DevAdminState, r: DevRecv, onClose: () -> Unit) {
    val events by produceState(emptyList<LogEvent>(), r) {
        value = withContext(Dispatchers.IO) { runCatching { LogFmt.parseAll(DevStore.inboxFile(r.cid, r.id).readText()) }.getOrDefault(emptyList()) }
    }
    var chat by remember { mutableStateOf("") }
    var tech by remember { mutableStateOf(false) }
    val chats = remember(events) { events.filter { LogT.isMsg(it.type) && it.chat.isNotBlank() }.groupingBy { it.chat }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key } }
    val shown = remember(events, chat, tech) { events.filter { e -> (chat.isBlank() || e.chat == chat || !LogT.isMsg(e.type) && e.chat.isBlank()) && (tech || LogT.isMsg(e.type)) } }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Filled.Close, onClose)
            Column(Modifier.padding(start = 6.dp)) {
                Text(raw(st.clients.firstOrNull { it.id == r.cid }?.name.orEmpty().ifBlank { short(r.cid) }), fontWeight = FontWeight.SemiBold)
                Dim(stamp(r.ts) + " · " + tr(scopeLabel(r.scope)), size = 11)
            }
        }
        ChipRow {
            Chip("Все чаты", chat.isBlank()) { chat = "" }
            chats.forEach { c -> Chip(raw(short(c)), chat == c) { chat = c } }
            Chip("Тех. события", tech) { tech = !tech }
        }
        if (shown.isEmpty()) Dim("Нет событий для показа.", Modifier.padding(top = 12.dp))
        LazyColumn(contentPadding = PaddingValues(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown.size.coerceAtMost(600)) { i ->
                val e = shown[i]
                if (LogT.isMsg(e.type)) Bubble(e) else TechLine(e)
            }
        }
    }
}

@Composable
private fun Bubble(e: LogEvent) {
    val mine = e.type == LogT.MSG_SENT
    val col = if (mine) Mocha.blue else Mocha.mauve
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(16.dp)).background(col.copy(alpha = 0.18f)).border(1.dp, col.copy(alpha = 0.4f), RoundedCornerShape(16.dp)).padding(10.dp),
        ) {
            if (e.text.isBlank()) Text("Текст не передан", fontSize = 12.sp, fontStyle = FontStyle.Italic, color = Mocha.subtext)
            else Text(raw(e.text), fontSize = 14.sp)
            Text(raw(LogFmt.hm(e.ts) + " · " + short(e.from)), fontSize = 10.sp, color = Mocha.subtext)
        }
    }
}

@Composable
private fun TechLine(e: LogEvent) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(typeColor(e.type)))
        Text(typeLabel(e.type), Modifier.padding(start = 6.dp), fontSize = 11.sp, color = typeColor(e.type))
        Text(raw(" · " + LogFmt.hm(e.ts) + (if (e.text.isNotBlank()) " · " + e.text else "")), fontSize = 11.sp, color = Mocha.subtext, maxLines = 1)
    }
}

private const val CAT_MSG = "msg"
private const val CAT_NET = "net"
private const val CAT_APP = "app"
private const val CAT_DEV = "dev"
private const val CAT_ERR = "err"

private fun catLabel(c: String) = when (c) { CAT_MSG -> "Сообщения"; CAT_NET -> "Сеть"; CAT_APP -> "Приложение"; CAT_DEV -> "Администратор"; else -> "Ошибки" }

private fun catMatch(cats: Set<String>, type: String): Boolean = cats.isEmpty() || LogT.category(type) in cats || (CAT_ERR in cats && LogT.isErr(type))

@Composable
private fun EventRow(s: SrcEvent, name: String) {
    DevCard {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(typeColor(s.e.type)))
                Text(typeLabel(s.e.type), Modifier.padding(start = 6.dp).weight(1f), fontSize = 12.sp, color = typeColor(s.e.type), maxLines = 1)
                Text(raw(stamp(s.e.ts)), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = Mocha.subtext)
            }
            if (s.e.text.isNotBlank()) Text(raw(s.e.text), fontSize = 13.sp, maxLines = 6)
            Text(raw(name + (if (s.e.chat.isNotBlank()) " · " + tr("чат") + " " + short(s.e.chat) else "") + (if (s.e.from.isNotBlank() && s.e.from != "system") " · " + short(s.e.from) else "")), fontSize = 10.sp, color = Mocha.subtext, maxLines = 1)
        }
    }
}

@Composable
private fun SearchPanel(vm: VM, st: DevAdminState, inbox: List<SrcEvent>) {
    var q by remember { mutableStateOf("") }
    var client by remember { mutableStateOf("") }
    var chat by remember { mutableStateOf("") }
    var from by remember { mutableStateOf("") }
    var period by remember { mutableIntStateOf(0) }
    var cats by remember { mutableStateOf(emptySet<String>()) }
    val now = System.currentTimeMillis()
    val chats = remember(inbox) { inbox.filter { it.e.chat.isNotBlank() }.groupingBy { it.e.chat }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key } }
    val senders = remember(inbox) { inbox.filter { it.e.from.isNotBlank() && it.e.from != "system" }.groupingBy { it.e.from }.eachCount().entries.sortedByDescending { it.value }.take(8).map { it.key } }
    val result = remember(inbox, q, client, chat, from, period, cats) {
        val span = when (period) { 1 -> DevRules.DAY; 2 -> 7 * DevRules.DAY; 3 -> 30 * DevRules.DAY; else -> 0L }
        val query = LogQuery(text = q.trim(), client = client, chat = chat, from = from, fromTs = if (span == 0L) 0L else now - span)
        query.apply(inbox).filter { catMatch(cats, it.e.type) }.asReversed()
    }
    PanelScroll {
        Field("Поиск по сообщениям и событиям", q, { q = it })
        Dim("Тексты есть, если у клиента включено «Сохранять текст сообщений».")
        ChipRow {
            Chip("Всё время", period == 0) { period = 0 }
            Chip("Сутки", period == 1) { period = 1 }
            Chip("Неделя", period == 2) { period = 2 }
            Chip("Месяц", period == 3) { period = 3 }
        }
        ChipRow {
            listOf(CAT_MSG, CAT_NET, CAT_APP, CAT_DEV, CAT_ERR).forEach { c -> Chip(catLabel(c), c in cats) { cats = if (c in cats) cats - c else cats + c } }
        }
        if (st.clients.isNotEmpty()) ChipRow {
            Chip("Все клиенты", client.isBlank()) { client = "" }
            st.clients.forEach { c -> Chip(raw(c.name.ifBlank { short(c.id) }), client == c.id) { client = if (client == c.id) "" else c.id } }
        }
        if (chats.isNotEmpty()) ChipRow {
            Chip("Все чаты", chat.isBlank()) { chat = "" }
            chats.forEach { c -> Chip(raw(short(c)), chat == c) { chat = if (chat == c) "" else c } }
        }
        if (senders.isNotEmpty()) ChipRow {
            Chip("Все отправители", from.isBlank()) { from = "" }
            senders.forEach { c -> Chip(raw(short(c)), from == c) { from = if (from == c) "" else c } }
        }
        Text(raw(tr("Найдено") + ": ${result.size}"), fontWeight = FontWeight.SemiBold)
        if (inbox.isEmpty()) EmptyState("Нечего искать", "Здесь появятся события из присланных журналов.", Icons.Filled.Search)
        for (s in result.take(250)) EventRow(s, st.clients.firstOrNull { it.id == s.cid }?.name.orEmpty().ifBlank { short(s.cid) })
        if (result.size > 250) Dim(tr("Показаны первые 250. Уточни поиск."))
    }
}

@Composable
private fun TimelinePanel(st: DevAdminState, inbox: List<SrcEvent>) {
    var client by remember { mutableStateOf("") }
    var cats by remember { mutableStateOf(emptySet<String>()) }
    val rows = remember(inbox, client, cats) { inbox.filter { (client.isBlank() || it.cid == client) && catMatch(cats, it.e.type) }.asReversed().take(400) }
    val byDay = remember(rows) { rows.groupBy { LogFmt.day(it.e.ts) } }
    PanelScroll {
        ChipRow {
            listOf(CAT_MSG, CAT_NET, CAT_APP, CAT_DEV, CAT_ERR).forEach { c -> Chip(catLabel(c), c in cats) { cats = if (c in cats) cats - c else cats + c } }
        }
        if (st.clients.isNotEmpty()) ChipRow {
            Chip("Все клиенты", client.isBlank()) { client = "" }
            st.clients.forEach { c -> Chip(raw(c.name.ifBlank { short(c.id) }), client == c.id) { client = if (client == c.id) "" else c.id } }
        }
        if (rows.isEmpty()) EmptyState("Событий нет", "Временная шкала строится по присланным журналам.", Icons.Filled.Timeline)
        byDay.forEach { (day, list) ->
            Text(raw(day), Modifier.padding(top = 6.dp), fontWeight = FontWeight.SemiBold, color = Mocha.mauve)
            list.forEach { s ->
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Column(Modifier.width(22.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(typeColor(s.e.type)))
                        Box(Modifier.width(2.dp).weight(1f).background(Mocha.surface1.copy(alpha = 0.7f)))
                    }
                    Column(Modifier.padding(start = 6.dp, bottom = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(raw(LogFmt.hm(s.e.ts)), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Mocha.subtext)
                            Text(typeLabel(s.e.type), Modifier.padding(start = 8.dp), fontSize = 13.sp, color = typeColor(s.e.type), fontWeight = FontWeight.SemiBold)
                        }
                        if (s.e.text.isNotBlank()) Text(raw(s.e.text), fontSize = 12.sp, maxLines = 3)
                        Text(raw(st.clients.firstOrNull { it.id == s.cid }?.name.orEmpty().ifBlank { short(s.cid) } + (if (s.e.chat.isNotBlank()) " · " + short(s.e.chat) else "")), fontSize = 10.sp, color = Mocha.subtext)
                    }
                }
            }
        }
    }
}

@Composable
private fun NetworkPanel(vm: VM, onBack: () -> Unit) {
    val d = vm.data.dev
    val r = vm.adminState.relay
    var portText by remember { mutableStateOf(r.ftp.port.toString()) }
    var confirmOff by remember { mutableStateOf(false) }
    PanelScroll {
        DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Маршрут и VPN", fontWeight = FontWeight.SemiBold)
                RouteSelector(vm, d.netRoute)
            }
        }
        DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Temporary Bridge", fontWeight = FontWeight.SemiBold)
                Dim("Публичная очередь сообщений (ntfy-совместимая). Видит только шифротекст и хэш от Client ID. Можно указать свой сервер: клиенты по умолчанию используют https://ntfy.sh.")
                Field("Адрес моста", r.bridgeUrl, { t -> vm.adminSetRelay { it.copy(bridgeUrl = t.filter { c -> !c.isWhitespace() }) } })
                if (!DevRules.bridgeOk(r.bridgeUrl)) Text("Недопустимый адрес: будет использован ntfy.sh", fontSize = 12.sp, color = Mocha.red)
                GButton("Проверить мост", { vm.adminTestBridge() }, Modifier.fillMaxWidth(), icon = Icons.Filled.Cloud)
            }
        }
        DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Custom FTP Relay", fontWeight = FontWeight.SemiBold)
                Dim("Твой FTP-сервер. Клиент получает адрес и вход зашифрованной командой по мосту и дальше подключается сам. Нужна запись в папку.")
                Field("Адрес (IP или хост)", r.ftp.host, { t -> vm.adminSetRelay { it.copy(ftp = it.ftp.copy(host = t.filter { c -> !c.isWhitespace() })) } })
                if (!DevRules.validHost(r.ftp.host)) Text("Недопустимый адрес", fontSize = 12.sp, color = Mocha.red)
                Field("Порт", portText, { t -> portText = t.filter { c -> c.isDigit() }.take(5); portText.toIntOrNull()?.let { p -> vm.adminSetRelay { it.copy(ftp = it.ftp.copy(port = p.coerceIn(1, 65535))) } } }, number = true)
                Field("Логин", r.ftp.user, { t -> vm.adminSetRelay { it.copy(ftp = it.ftp.copy(user = t)) } })
                Field("Пароль", r.ftp.pass, { t -> vm.adminSetRelay { it.copy(ftp = it.ftp.copy(pass = t)) } })
                Field("Папка", r.ftp.dir, { t -> vm.adminSetRelay { it.copy(ftp = it.ftp.copy(dir = t)) } })
                GSwitch("Шифрование FTPS (AUTH TLS)", r.ftp.tls == 1) { on -> vm.adminSetRelay { it.copy(ftp = it.ftp.copy(tls = if (on) 1 else 0)) } }
                GButton("Проверить FTP", { vm.adminTestFtp() }, Modifier.fillMaxWidth(), icon = Icons.Filled.Cloud)
            }
        }
        DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Direct Local / LAN", fontWeight = FontWeight.SemiBold)
                Dim("Без серверов и настроек роутера: клиент находит тебя по UDP broadcast / mDNS в одной сети, либо введи его IP вручную на вкладке «Клиенты». Телефоны должны быть в одной Wi-Fi сети без изоляции клиентов.")
            }
        }
        DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Надёжность", fontWeight = FontWeight.SemiBold)
                GSlider("Клиент «в сети», если выходил на связь не позже", d.onlineMin.toFloat(), 1f..120f, { v -> vm.devSet { it.copy(onlineMin = v.toInt()) } }, { "${it.toInt()} мин" })
                Dim("Переподключение идёт само, с нарастающей паузой. Режим выбирает администратор для каждого клиента: автоматически он не меняется.")
            }
        }
        DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Ключ администратора", fontWeight = FontWeight.SemiBold)
                if (vm.adminKeyPub.isBlank()) {
                    Dim("Ключа ещё нет.")
                    GButton("Создать ключ администратора", { vm.adminEnsureKey() }, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.VpnKey)
                } else {
                    Text(raw(DevCrypto.fingerprint(vm.adminKeyPub)), fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Mocha.mauve)
                    Dim("Клиент закрепляет тебя по этому ключу при первом подключении и принимает команды только от него.")
                }
            }
        }
        if (vm.adminBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (vm.adminStatus.isNotBlank()) Text(raw(vm.adminStatus), fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        GButton("Выключить Developer Mode", { confirmOff = true }, Modifier.fillMaxWidth(), icon = Icons.Filled.Close)
        Dim("Раздел скроется. Принятые журналы и ключ останутся; включить снова можно кодом на экране FTP.")
    }
    if (confirmOff) ConfirmDialog("Выключить Developer Mode?", "Раздел Developer скроется из настроек.", { confirmOff = false; vm.devLock(); onBack() }, { confirmOff = false })
}

@Composable
private fun ExportPanel(st: DevAdminState, inbox: List<SrcEvent>) {
    val zip = rememberStreamExporter("glasstavern-dev-export.zip") { out -> DevStore.exportZip(out, st.recvs) }
    val txt = rememberExporter("glasstavern-dev-events.txt", "text/plain") {
        inbox.joinToString("\n") { "[" + it.cid + "] " + LogFmt.line(it.e) }
    }
    PanelScroll {
        DevCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Экспорт архивов", fontWeight = FontWeight.SemiBold)
                Dim(tr("Журналов") + ": ${st.recvs.size} · " + tr("Событий") + ": ${inbox.size}")
                Dim("ZIP содержит каждый журнал отдельным файлом и manifest.txt. TXT: все события одним файлом, с id клиента в начале строки. Экспорт расшифрован: храни его осторожно.")
                GButton("Скачать ZIP", zip, Modifier.fillMaxWidth(), primary = true, icon = Icons.Filled.Archive)
                GButton("Сохранить все события в TXT", txt, Modifier.fillMaxWidth(), icon = Icons.Filled.Download)
            }
        }
    }
}
