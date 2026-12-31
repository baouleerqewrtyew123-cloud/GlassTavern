package app.glasstavern

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

val LocalLook = compositionLocalOf { Look() }
val LocalVM = staticCompositionLocalOf<VM> { error("VM not provided") }

fun textColor(l: Look) = SecretThemes.ink(l) ?: if (l.dark) Color(0xFFF2F3FF) else Color(0xFF14152A)
fun Look.minimal() = style == "minimal"
// Look.frost() определён в Frost.kt: активен ровно один стиль — minimal, glass или frost
fun Look.baseBg(): Color = if (solidBg != 0L) Color(solidBg) else if (dark) Color(0xFF0B0B10) else Color(0xFFF3F4F8)

fun fontOf(l: Look): FontFamily = when (l.fontFamily) {
    1 -> FontFamily.Serif
    2 -> FontFamily.Monospace
    3 -> Fonts.family(l.fontId) ?: FontFamily.Default   // свой импортированный шрифт; нет файла — системный
    else -> FontFamily.Default
}

@Composable
fun AppTheme(look: Look, content: @Composable () -> Unit) {
    val scheme = if (look.dark) darkColorScheme(
        primary = Color(look.accent), secondary = Color(look.accent2),
        background = look.baseBg(), surface = Color(0xFF16161D), onSurface = textColor(look),
        surfaceContainerHigh = Color(0xFF1C1C25),
    ) else lightColorScheme(
        primary = Color(look.accent), secondary = Color(look.accent2),
        background = look.baseBg(), surface = Color.White, onSurface = textColor(look),
        surfaceContainerHigh = Color.White,
    )
    val d = LocalDensity.current
    CompositionLocalProvider(
        LocalLook provides look,
        LocalContentColor provides textColor(look),
        LocalDensity provides Density(d.density, d.fontScale * look.fontScale),
    ) {
        MaterialTheme(colorScheme = scheme) {
            // нажатие: мягкая вспышка в цвет акцента вместо белого прямоугольника
            CompositionLocalProvider(LocalIndication provides ripple(color = Color(look.accent)), LocalTextStyle provides LocalTextStyle.current.merge(TextStyle(fontFamily = fontOf(look)))) {
                content()
            }
        }
    }
}

// ---------------------------------------------------------------- картинки

object Img {
    // кеш ограничен объёмом (1/8 кучи, 8–96 МБ): 32 обоев по 8 МБ раньше могли съесть почти всю память
    private val cache = object : LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 8).toInt().coerceIn(8 shl 20, 96 shl 20)) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    fun cached(key: String): ImageBitmap? = cache.get(key)
    fun load(vm: VM, name: String, max: Int): ImageBitmap? {
        val key = "$name@$max"
        cache.get(key)?.let { return it }
        val f = vm.store.imageFile(name) ?: return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= max && o.outHeight / (s * 2) >= max) s *= 2
        val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        return bmp.asImageBitmap().also { cache.put(key, it) }
    }
}

@Composable
fun rememberImg(name: String, max: Int = 640): ImageBitmap? {
    val vm = LocalVM.current
    var bmp by remember(name, max) { mutableStateOf(Img.cached("$name@$max")) }
    LaunchedEffect(name, max) {
        if (name.isNotBlank() && bmp == null) bmp = withContext(Dispatchers.IO) { Img.load(vm, name, max) }
    }
    return if (name.isBlank()) null else bmp
}

// ---------------------------------------------------------------- фон

@Composable
fun Backdrop(look: Look) {
    val wall = if (look.bgMode == 2) rememberImg(look.wallpaper, 1400) else null
    Box(Modifier.fillMaxSize().clipToBounds().background(look.baseBg())) {
        if (look.secret.isNotBlank()) {
            SecretBackdrop(look)
        } else if (look.arch) {
            ArchBackdrop(look.animatedBg)
        } else if (wall != null) {
            Image(
                wall, null,
                if (look.bgBlur > 0) Modifier.fillMaxSize().blur(look.bgBlur.dp, BlurredEdgeTreatment.Unbounded) else Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = look.bgDim)))
        } else if (look.bgMode == 0) {
            if (look.frost()) FrostBackdrop(look) else {
                Blobs(look)
                if (!look.minimal()) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = look.bgDim * 0.6f)))
            }
        }
    }
}

@Composable
private fun Blobs(look: Look) {
    // ВАЖНО: без бесконечной анимации на каждый кадр. Раньше Canvas перерисовывался на 120–144 Гц
    // (полноэкранные радиальные градиенты ×3) и это было главной причиной лагов и нагрева.
    // Теперь значение обновляется ≈15 раз в секунду: движение пятен медленное, разницы не видно.
    val t = remember { mutableFloatStateOf(0.15f) }
    val animated = look.animatedBg
    LaunchedEffect(animated) {
        if (!animated) { t.floatValue = 0.15f; return@LaunchedEffect }
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now -> t.floatValue = (((now - start) / 1_000_000_000f) % 32f) / 32f }
            kotlinx.coroutines.delay(64)
        }
    }
    // плавная смена цветов при переходе между персонажами
    val c1 by animateColorAsState(Color(look.accent), tween(700), label = "c1")
    val c2 by animateColorAsState(Color(look.accent2), tween(700), label = "c2")
    val strength = if (look.minimal()) (if (look.dark) 0.32f else 0.26f) else (if (look.dark) 0.85f else 0.6f)
    Canvas(Modifier.fillMaxSize()) {
        // t читается только в фазе рисования — перекомпозиции нет
        val a = t.floatValue * 2f * PI.toFloat()
        val w = size.width
        val h = size.height
        fun blob(c: Color, x: Float, y: Float, r: Float) {
            val o = Offset(x, y)
            drawCircle(Brush.radialGradient(listOf(c.copy(alpha = strength), Color.Transparent), center = o, radius = r), radius = r, center = o)
        }
        blob(c1, w * (0.30f + 0.25f * cos(a)), h * (0.22f + 0.14f * sin(a)), w * 0.95f)
        blob(c2, w * (0.75f + 0.20f * sin(a)), h * (0.62f + 0.18f * cos(a)), w * 1.05f)
        if (!look.minimal()) blob(Color(0xFF3AD1C8), w * (0.20f + 0.18f * sin(a * 2)), h * (0.88f + 0.08f * cos(a)), w * 0.7f)
    }
}

// ---------------------------------------------------------------- поверхности

/** Единая «панель»: в стиле Liquid Glass — стекло с бликом и краем, в стиле Минимализм — плоская подложка с тонкой линией. */
@Composable
fun Modifier.glass(corner: Dp? = null, alpha: Float? = null, tint: Color = Color.White, shape0: Shape? = null): Modifier {
    val look = LocalLook.current
    val shape: Shape = shape0 ?: RoundedCornerShape(corner ?: look.corner.dp)
    val a = alpha ?: look.glassAlpha
    val tinted = tint != Color.White
    // Windows 95: никакой прозрачности и скруглений, выпуклая двойная рамка
    if (look.secret == "win95") {
        val fill = if (tinted) androidx.compose.ui.graphics.lerp(WIN_GRAY, tint, 0.28f) else WIN_GRAY
        return this.background(fill).win95Bevel(true)
    }
    // Frosted Glass — ранний возврат: код остальных стилей (кисти, блики, градиенты) не выполняется вовсе
    if (look.frost()) return this.frostSurface(shape, a, tint)
    if (look.minimal()) {
        val base = if (look.dark) Color.White else Color.Black
        var fill = if (tinted) tint.copy(alpha = (a * 1.15f).coerceAtMost(0.9f)) else base.copy(alpha = (0.03f + a * 0.34f).coerceAtMost(0.5f))
        var line = (if (look.dark) Color.White else Color.Black).copy(alpha = 0.08f + look.glassBorder * 0.08f)
        when (look.secret) {
            // Матрица: прозрачные плашки с зелёной рамкой
            "matrix" -> { fill = if (tinted) tint.copy(alpha = 0.12f) else Color(0xFF00FF00).copy(alpha = 0.04f); line = Color(0xFF00FF00).copy(alpha = 0.85f) }
            // Калькулятор: тёмно-серый корпус, светлый кант
            "calc" -> { fill = if (tinted) tint.copy(alpha = 0.85f) else Color(0xFF3A3A3A); line = Color(0xFF8C8C8C) }
        }
        return this.clip(shape).background(fill).border(1.dp, line, shape)
    }
    val k = if (look.dark) 1f else 2.4f
    val rim = look.glassBorder
    val rimColor = if (look.dark) Color.White else Color(0xFF8A93B8)
    // кисти зависят только от этих значений: пересоздавать их на каждую перекомпозицию (а плашек на экране десятки) незачем
    val fillBrush = remember(tint, a, k) { Brush.verticalGradient(listOf(tint.copy(alpha = (a * 1.6f * k).coerceAtMost(0.95f)), tint.copy(alpha = (a * 0.75f * k).coerceAtMost(0.95f)))) }
    val gloss = remember(look.dark) { Brush.verticalGradient(0f to Color.White.copy(alpha = if (look.dark) 0.16f else 0.5f), 0.4f to Color.Transparent) }
    val rimBrush = remember(rimColor, rim) { Brush.linearGradient(listOf(rimColor.copy(alpha = rim), rimColor.copy(alpha = 0.03f), rimColor.copy(alpha = rim * 0.55f))) }
    return this
        .clip(shape)
        .background(fillBrush)
        .background(gloss)
        .border(1.dp, rimBrush, shape)
}

@Composable
fun Glass(
    modifier: Modifier = Modifier,
    corner: Dp? = null,
    alpha: Float? = null,
    tint: Color = Color.White,
    shape: Shape? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val m = modifier.glass(corner, alpha, tint, shape).let { if (onClick != null) it.clickable(onClick = onClick) else it }
    Column(m, content = content)
}

fun avatarShape(l: Look): Shape = when (l.avatarShape) {
    1 -> RoundedCornerShape(28)
    2 -> RoundedCornerShape(6.dp)
    else -> CircleShape
}

@Composable
fun Avatar(name: String, file: String, size: Dp, modifier: Modifier = Modifier, ring: Color? = null) {
    val look = LocalLook.current
    val img = rememberImg(file, 256)
    val shape = avatarShape(look)
    // тема Arch: у всех аватарок вместо фото и буквы — логотип Arch Linux
    val fill = if (look.arch) Brush.linearGradient(listOf(Color(0xFF0E141A), Color(0xFF0A0A0A)))
    else Brush.linearGradient(listOf(Color(look.accent), Color(look.accent2)))
    Box(
        modifier.size(size).clip(shape)
            .background(fill)
            .border(if (ring != null) 2.dp else 1.dp, ring ?: (if (look.arch) Color(ARCH_BLUE).copy(alpha = 0.7f) else Color.White.copy(alpha = 0.3f)), shape),
        contentAlignment = Alignment.Center,
    ) {
        if (look.arch) ArchLogo(Modifier.fillMaxSize().padding(size * 0.14f))
        else if (img != null) Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(raw(name.take(1).uppercase()), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp)
    }
}

@Composable
fun GButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, icon: ImageVector? = null) {
    val look = LocalLook.current
    val shape = RoundedCornerShape((look.corner * 0.8f).dp)
    val win = look.secret == "win95"
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val onAcc = SecretThemes.onAccent(look)
    val bg = if (win) {
        // кнопка Windows 95: при нажатии рамка «вдавливается»
        Modifier.background(if (primary) WIN_NAVY else WIN_GRAY).win95Bevel(!pressed)
    } else if (primary) {
        if (look.frost()) Modifier.frostPrimary(shape)
        else {
            val fill = if (look.minimal()) Brush.linearGradient(listOf(Color(look.accent), Color(look.accent)))
            else Brush.linearGradient(listOf(Color(look.accent), Color(look.accent2)))
            Modifier.clip(shape).background(fill).then(if (look.minimal()) Modifier else Modifier.border(1.dp, Color.White.copy(0.5f), shape))
        }
    } else Modifier.glass(corner = (look.corner * 0.8f).dp, alpha = look.glassAlpha * 0.8f)
    Row(
        modifier.then(bg).clickable(interactionSource = src, indication = if (win) null else LocalIndication.current, onClick = onClick)
            .padding(start = if (win && pressed) 17.dp else 16.dp, top = if (win && pressed) 12.dp else 11.dp, end = 16.dp, bottom = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = if (primary) onAcc ?: Color.White else LocalContentColor.current); Spacer(Modifier.width(8.dp)) }
        Text(text, color = if (primary) onAcc ?: Color.White else LocalContentColor.current, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
fun IconBtn(icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current, size: Dp = 40.dp) {
    Box(modifier.size(size).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val look = LocalLook.current
    val base = Modifier.fillMaxWidth().statusBarsPadding()
    val win = look.secret == "win95"
    val m = if (win) base.background(WIN_NAVY).padding(horizontal = 6.dp, vertical = 4.dp)
    else if (look.minimal()) base.drawBehind {
        drawLine(Color.Gray.copy(alpha = 0.18f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    }.padding(horizontal = 6.dp, vertical = 4.dp)
    else base.padding(horizontal = 10.dp, vertical = 6.dp).glass(alpha = look.glassAlpha).padding(horizontal = 6.dp, vertical = 4.dp)
    // заголовок по теме: Arch — «$ имя», секретные темы — свой стиль (Windows 95: белый текст на синей полосе)
    val head = when {
        look.arch -> "\$ " + title.lowercase()
        look.secret == "btw" -> raw("♡ " + tr(title) + " ♡")
        look.secret == "calc" -> raw(tr(title).uppercase())
        look.secret == "matrix" -> raw("> " + tr(title).lowercase() + "_")
        else -> title
    }
    CompositionLocalProvider(LocalContentColor provides if (win) Color.White else LocalContentColor.current) {
        Row(m, verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconBtn(Icons.AutoMirrored.Filled.ArrowBack, onBack) else Spacer(Modifier.width(10.dp))
            if (look.arch) ArchLogo(Modifier.size(22.dp))
            Text(head, Modifier.weight(1f).padding(horizontal = 6.dp), fontWeight = FontWeight.SemiBold, fontSize = 18.sp, maxLines = 1)
            actions()
        }
    }
}

@Composable
fun Field(
    label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
    lines: Int = 1, maxLines: Int = if (lines > 1) 12 else 1, password: Boolean = false, number: Boolean = false,
) {
    val look = LocalLook.current
    val tc = textColor(look)
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        label = { Text(label) }, minLines = lines, maxLines = maxLines, singleLine = lines == 1 && maxLines == 1,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        shape = RoundedCornerShape((look.corner * 0.7f).dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = tc, unfocusedTextColor = tc,
            focusedBorderColor = Color(look.accent), unfocusedBorderColor = tc.copy(alpha = 0.22f),
            focusedLabelColor = Color(look.accent), unfocusedLabelColor = tc.copy(alpha = 0.6f),
            focusedContainerColor = tc.copy(alpha = 0.04f), unfocusedContainerColor = tc.copy(alpha = 0.03f),
            cursorColor = Color(look.accent),
        ),
    )
}

@Composable
fun GSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit, fmt: (Float) -> String = { "%.2f".format(it) }) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row {
            Text(label, Modifier.weight(1f), fontSize = 14.sp)
            Text(fmt(value), fontSize = 14.sp, color = LocalContentColor.current.copy(alpha = 0.7f))
        }
        Slider(value, onChange, valueRange = range)
    }
}

@Composable
fun GSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, Modifier.padding(top = 14.dp, bottom = 4.dp, start = 4.dp), fontWeight = FontWeight.SemiBold,
        color = Color(LocalLook.current.accent), fontSize = 13.sp)
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(50)
    val line = if (look.dark) Color.White else Color.Black
    val m = if (look.frost()) Modifier.frostChip(shape, selected) else Modifier.clip(shape)
        .background(if (selected) Color(look.accent).copy(alpha = if (look.minimal()) 0.30f else 0.55f) else line.copy(alpha = 0.06f))
        .border(1.dp, if (selected) Color(look.accent).copy(alpha = 0.8f) else line.copy(alpha = 0.14f), shape)
    Text(
        text,
        m.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
        fontSize = 13.sp, maxLines = 1,
    )
}

/**
 * Заливка меню, листов и диалогов. Настраивается отдельно: Внешний вид → «Непрозрачность меню» (1 = глухая, текст не сливается с фоном)
 * и «Подложка меню в цвет акцента».
 */
@Composable
fun panelFill(): Color {
    val look = LocalLook.current
    val base = if (look.sheetColor != 0L) Color(look.sheetColor) else MaterialTheme.colorScheme.surfaceContainerHigh
    val tone = if (look.sheetAccent) androidx.compose.ui.graphics.lerp(base, Color(look.accent), 0.30f) else base
    return tone.copy(alpha = look.sheetAlpha.coerceIn(0.3f, 1f))
}

@Composable
fun ConfirmDialog(title: String, text: String, onYes: () -> Unit, onNo: () -> Unit) {
    GAlertDialog(
        onDismissRequest = onNo, title = { Text(title) }, text = { Text(text) },
        containerColor = panelFill(), tonalElevation = 0.dp,
        confirmButton = { TextButton(onYes) { Text("Да") } },
        dismissButton = { TextButton(onNo) { Text("Отмена") } },
    )
}

@Composable
fun ErrorBanner(msg: String, onClose: () -> Unit, onRetry: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .glass(alpha = 0.3f, tint = Color(0xFFFF4D4D)).padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(raw(msg), Modifier.weight(1f), fontSize = 13.sp, maxLines = 4)
        if (onRetry != null) TextButton(onRetry) { Text("Повторить") }
        IconBtn(Icons.Filled.Close, onClose, size = 34.dp)
    }
}
