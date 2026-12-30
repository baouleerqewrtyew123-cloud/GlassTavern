package app.glasstavern

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.sin

/**
 * Секретные темы 1.9.4 (поверх пользовательских настроек, как и Arch: [Look.secret] включает накладку, сами настройки не меняются).
 * Открываются в «Встроенных темах»: по три раза подряд нажать на КАЖДУЮ тему нужной палитры ([BuiltinTheme.group], логика — [ArchSecret]).
 *
 * | id     | палитра | тема                | пасхалка |
 * | btw    | pink    | I use Arch btw      | обои с Астольфо (assets/astolfo.*), баннер «OPSEC LVL100» |
 * | calc   | orange  | Калькулятор         | в поле ввода чата только цифры и знаки, иначе «ERROR: TEXT NOT FOUND» |
 * | win95  | gray    | Windows 95          | при запуске на 1 с синий экран смерти |
 * | matrix | green   | Матрица             | ответ модели печатается по одной букве |
 */
object SecretThemes {
    class Def(val id: String, val group: String, val title: String, val subtitle: String, val glyph: String, val color: Long)

    val ALL: List<Def> = listOf(
        Def("btw", "pink", "I use Arch btw", "Catppuccin Mocha Pink · OPSEC LVL100", "♡", 0xFFF5C2E7),
        Def("calc", "orange", "Калькулятор", "Casio, оранжевое «равно»", "÷", 0xFFFF9500),
        Def("win95", "gray", "Windows 95", "Серый #C0C0C0, синий #000080", "▣", 0xFF000080),
        Def("matrix", "green", "Матрица", "Зелёный на чёрном, Courier", "01", 0xFF00FF00),
    )

    fun def(id: String) = ALL.firstOrNull { it.id == id }

    /** Допустимые символы в поле ввода темы «Калькулятор». */
    const val CALC_CHARS = "0123456789+-−*/×÷=().,%^ "
    fun calcFilter(s: String): String = s.filter { it in CALC_CHARS }

    /** Накладка темы поверх текущего [Look]. */
    fun look(b: Look): Look = when (b.secret) {
        "btw" -> b.copy(
            dark = true, style = "glass", accent = 0xFFF5C2E7, accent2 = 0xFFCBA6F7, autoGradient = false,
            bgMode = if (b.bgMode == 2) 2 else 1, solidBg = 0xFF1E1E2E, glassAlpha = 0.20f, glassBorder = 0.7f, corner = 26,
            bubbleCorner = 24, bubbleTail = true, bubbleUserAlpha = 0.40f, bubbleBotAlpha = 0.16f, avatarShape = 0,
            bgDim = 0f, sheetColor = 0xFF313244, sheetAlpha = 0.95f, animatedBg = true, dockAlpha = 0.22f,
        )
        "calc" -> b.copy(
            dark = true, style = "minimal", accent = 0xFFFF9500, accent2 = 0xFFFFB340, autoGradient = false,
            bgMode = 1, solidBg = 0xFF2B2B2B, glassAlpha = 0.2f, glassBorder = 0.9f, corner = 4,
            bubbleCorner = 4, bubbleTail = false, bubbleUserAlpha = 0.85f, bubbleBotAlpha = 0.3f, fontFamily = 2, avatarShape = 2,
            bgDim = 0f, sheetColor = 0xFF3A3A3A, sheetAlpha = 1f, dockAlpha = 0.2f, dockIndicator = 1,
        )
        "win95" -> b.copy(
            dark = false, style = "minimal", accent = 0xFF000080, accent2 = 0xFF000080, autoGradient = false,
            bgMode = 1, solidBg = 0xFFC0C0C0, glassAlpha = 1f, glassBorder = 1f, corner = 0,
            bubbleCorner = 0, bubbleTail = false, bubbleUserAlpha = 1f, bubbleBotAlpha = 1f, fontFamily = 0, avatarShape = 2,
            bgDim = 0f, sheetColor = 0xFFC0C0C0, sheetAlpha = 1f, dockAlpha = 1f, dockIndicator = 1, animatedBg = false,
        )
        "matrix" -> b.copy(
            dark = true, style = "minimal", accent = 0xFF00FF00, accent2 = 0xFF00FF00, autoGradient = false,
            bgMode = 1, solidBg = 0xFF000000, glassAlpha = 0.05f, glassBorder = 1f, corner = 4,
            bubbleCorner = 4, bubbleTail = false, bubbleUserAlpha = 0.12f, bubbleBotAlpha = 0.04f, fontFamily = 2, avatarShape = 2,
            bgDim = 0f, sheetColor = 0xFF021002, sheetAlpha = 0.96f, dockAlpha = 0.05f, dockIndicator = 1,
        )
        else -> b
    }

    /** Цвет текста темы (null = обычный). */
    fun ink(l: Look): Color? = when (l.secret) {
        "btw" -> Color(0xFFCDD6F4)
        "calc" -> Color.White
        "win95" -> Color.Black
        "matrix" -> Color(0xFF00FF00)
        else -> null
    }

    /** Цвет текста на кнопке цвета акцента (null = белый). */
    fun onAccent(l: Look): Color? = when (l.secret) {
        "btw" -> Color(0xFF1E1E2E)
        "matrix" -> Color.Black
        else -> null
    }
}

val WIN_GRAY = Color(0xFFC0C0C0)
val WIN_NAVY = Color(0xFF000080)

/** Рамка «Windows 95»: выпуклая ([raised]) или вдавленная, двойная (белая/чёрная снаружи, светло-серая/тёмно-серая внутри). */
fun Modifier.win95Bevel(raised: Boolean = true): Modifier = drawWithContent {
    drawContent()
    val w = size.width
    val h = size.height
    val p = 1.dp.toPx()
    val hi = Color.White
    val lt = Color(0xFFDFDFDF)
    val sh = Color(0xFF808080)
    val dk = Color.Black
    val otl = if (raised) hi else sh
    val obr = if (raised) dk else hi
    val itl = if (raised) lt else dk
    val ibr = if (raised) sh else lt
    fun r(c: Color, x: Float, y: Float, rw: Float, rh: Float) = drawRect(c, Offset(x, y), Size(rw, rh))
    r(obr, 0f, h - p, w, p); r(obr, w - p, 0f, p, h)
    r(otl, 0f, 0f, w, p); r(otl, 0f, 0f, p, h)
    r(ibr, p, h - 2 * p, w - 2 * p, p); r(ibr, w - 2 * p, p, p, h - 2 * p)
    r(itl, p, p, w - 2 * p, p); r(itl, p, p, p, h - 2 * p)
}

// ====================================================================== фоны

private fun loadAstolfo(ctx: Context): ImageBitmap? {
    for (n in listOf("astolfo.jpg", "astolfo.jpeg", "astolfo.png", "astolfo.webp")) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val ok = runCatching { ctx.assets.open(n).use { BitmapFactory.decodeStream(it, null, o) }; o.outWidth > 0 }.getOrDefault(false)
        if (!ok) continue
        var s = 1
        while (o.outWidth / (s * 2) >= 1400 && o.outHeight / (s * 2) >= 1400) s *= 2
        val bmp = runCatching {
            ctx.assets.open(n).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
        }.getOrNull()
        if (bmp != null) return bmp.asImageBitmap()
    }
    return null
}

private fun DrawScope.heart(cx: Float, cy: Float, r: Float, c: Color) {
    val p = Path().apply {
        moveTo(cx, cy + r * 0.9f)
        cubicTo(cx - r * 1.6f, cy - r * 0.1f, cx - r * 0.8f, cy - r * 1.3f, cx, cy - r * 0.45f)
        cubicTo(cx + r * 0.8f, cy - r * 1.3f, cx + r * 1.6f, cy - r * 0.1f, cx, cy + r * 0.9f)
        close()
    }
    drawPath(p, c)
}

/**
 * Фон «I use Arch btw»: Catppuccin Mocha (#1e1e2e), розовое свечение, летящие сердечки.
 * Картинка: свои обои из «Внешнего вида» → файл `assets/astolfo.(jpg|png|webp)` → без картинки (одно свечение и сердечки).
 */
@Composable
private fun BtwBackdrop(look: Look) {
    val ctx = LocalContext.current
    val own = if (look.bgMode == 2) rememberImg(look.wallpaper, 1400) else null
    val packed by produceState<ImageBitmap?>(null) { value = withContext(Dispatchers.IO) { loadAstolfo(ctx) } }
    val pic = own ?: packed
    val inf = rememberInfiniteTransition(label = "btw")
    val t by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(16000, easing = LinearEasing)), label = "btwT")
    val tt = if (look.animatedBg) t else 0.2f
    Canvas(Modifier.fillMaxSize()) {
        val base = Color(0xFF1E1E2E)
        drawRect(base)
        if (pic != null) {
            val sc = max(size.width / pic.width, size.height / pic.height)
            val dw = (pic.width * sc).toInt()
            val dh = (pic.height * sc).toInt()
            drawImage(pic, IntOffset.Zero, IntSize(pic.width, pic.height), IntOffset(((size.width - dw) / 2f).toInt(), ((size.height - dh) / 2f).toInt()),
                IntSize(dw, dh), alpha = 0.62f, filterQuality = FilterQuality.Medium)
            drawRect(Brush.verticalGradient(listOf(base.copy(alpha = 0.25f), base.copy(alpha = 0.55f))))
        } else {
            val c1 = Offset(size.width * 0.25f, size.height * 0.25f)
            val c2 = Offset(size.width * 0.8f, size.height * 0.75f)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFF5C2E7).copy(alpha = 0.30f), Color.Transparent), c1, size.width), size.width, c1)
            drawCircle(Brush.radialGradient(listOf(Color(0xFFCBA6F7).copy(alpha = 0.26f), Color.Transparent), c2, size.width), size.width, c2)
        }
        // сердечки плывут вверх
        val n = 16
        for (i in 0 until n) {
            val sp = 0.6f + (i * 7 % 5) * 0.18f
            val ph = (i * 0.618f) % 1f
            val f = (tt * sp * 2f + ph) % 1f
            val x = size.width * (((i * 0.37f) % 1f) * 0.9f + 0.05f) + sin((f * 6.28f * 2f) + i) * 12.dp.toPx()
            val y = size.height * (1.05f - f * 1.15f)
            val r = (6 + (i * 5 % 9)).dp.toPx()
            val c = if (i % 2 == 0) Color(0xFFF5C2E7) else Color(0xFFF38BA8)
            heart(x, y, r, c.copy(alpha = 0.30f * (1f - kotlin.math.abs(f - 0.5f) * 1.2f).coerceIn(0f, 1f)))
        }
    }
}

private const val GLYPHS = "ｱｲｳｴｵｶｷｸｹｺｻｼｽｾｿﾀﾁﾂﾃﾄﾅﾆﾇﾈﾉ0123456789:.=*+-<>"

/** Фон «Матрицы»: падающие зелёные символы (приглушены, чтобы текст читался). */
@Composable
private fun MatrixBackdrop(animated: Boolean) {
    val inf = rememberInfiniteTransition(label = "mx")
    val t by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(30000, easing = LinearEasing)), label = "mxT")
    val paint = remember { android.graphics.Paint().apply { typeface = Typeface.MONOSPACE; isAntiAlias = true } }
    val glyphs = remember { GLYPHS.toCharArray() }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Color.Black)
        val cell = 15.dp.toPx()
        paint.textSize = cell
        val cols = (size.width / cell).toInt() + 1
        val rows = (size.height / cell).toInt() + 1
        val tt = if (animated) t else 0.3f
        drawIntoCanvas { c ->
            val nc = c.nativeCanvas
            for (i in 0 until cols) {
                val speed = 0.7f + (i * 37 % 7) / 7f
                val len = 7 + (i * 13 % 11)
                val phase = ((i * 53) % 100) / 100f
                val head = ((tt * speed * 6f + phase) % 1f) * (rows + len)
                for (k in 0 until len) {
                    val row = (head - k).toInt()
                    if (row < 0 || row >= rows) continue
                    val a = if (k == 0) 0.55f else 0.38f * (1f - k / len.toFloat())
                    paint.color = if (k == 0) android.graphics.Color.argb((a * 255).toInt(), 190, 255, 190)
                    else android.graphics.Color.argb((a * 255).toInt(), 0, 255, 0)
                    val g = (i * 31 + row * 17 + (if (animated) (tt * 60f).toInt() * (k % 3) else 0)) % glyphs.size
                    nc.drawText(glyphs, g, 1, i * cell, row * cell, paint)
                }
            }
        }
    }
}

/** Фон секретной темы (если у темы он особый). */
@Composable
fun SecretBackdrop(look: Look) {
    when (look.secret) {
        "btw" -> BtwBackdrop(look)
        "matrix" -> MatrixBackdrop(look.animatedBg)
        else -> Unit
    }
}

// ====================================================================== наложения и пасхалки

/** Баннер «OPSEC LVL100» (btw) и синий экран смерти на секунду при запуске (Windows 95). Рисуется поверх всего приложения. */
@Composable
fun SecretOverlays(look: Look) {
    var bsod by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf(false) }
    LaunchedEffect(look.secret) {
        when (look.secret) {
            "win95" -> { bsod = true; delay(1000); bsod = false }
            "btw" -> { banner = true; delay(3600); banner = false }
            else -> { bsod = false; banner = false }
        }
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(
            banner, Modifier.align(Alignment.TopCenter),
            enter = slideInVertically(tween(350)) { -it } + fadeIn(tween(350)), exit = slideOutVertically(tween(300)) { -it } + fadeOut(tween(300)),
        ) {
            val shape = RoundedCornerShape(14.dp)
            Column(
                Modifier.statusBarsPadding().padding(top = 8.dp).clip(shape).background(Color(0xFF11111B).copy(alpha = 0.95f))
                    .border(1.dp, Color(0xFFF5C2E7), shape).clickable { banner = false }.padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(raw("🔒 OPSEC LVL100"), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFFF5C2E7))
                Text(raw("i use arch btw ♡"), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Color(0xFFCDD6F4).copy(alpha = 0.8f))
            }
        }
        if (bsod) Box(Modifier.fillMaxSize().background(Color(0xFF0000AA)).clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { bsod = false }, contentAlignment = Alignment.Center) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(raw(" Windows "), Modifier.background(Color(0xFFAAAAAA)), fontFamily = FontFamily.Monospace, color = Color(0xFF0000AA), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Spacer(Modifier.height(18.dp))
                Text(raw("FATAL ERROR: OMEGAVERSE DETECTED."), fontFamily = FontFamily.Monospace, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(18.dp))
                Text(raw("PRESS ANY KEY TO CONTINUE."), fontFamily = FontFamily.Monospace, color = Color.White, fontSize = 14.sp)
            }
        }
    }
}

/**
 * Печатная машинка для темы «Матрица»: показывает [full] по одной букве. Если поток убежал вперёд, печать ускоряется,
 * чтобы не отставать надолго. При выключенной теме возвращает текст как есть.
 */
@Composable
fun rememberTypewriter(full: String, on: Boolean): String {
    if (!on) return full
    var n by remember { mutableIntStateOf(0) }
    val target = rememberUpdatedState(full)
    LaunchedEffect(Unit) {
        while (true) {
            val len = target.value.length
            if (n < len) n += max(1, (len - n) / 40)
            delay(22)
        }
    }
    return full.take(n.coerceAtMost(full.length))
}

/** Строка ошибки темы «Калькулятор» вместо подсказки поля ввода. Вызывает [onShown] один раз при запуске ошибки. */
@Composable
fun rememberCalcError(trigger: Long): Boolean {
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) { if (trigger != 0L) { show = true; delay(1600); show = false } }
    return show
}

/** Карточка секретной темы в списке: глиф и название в её цветах. */
@Composable
fun SecretCard(def: SecretThemes.Def, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(if (def.id == "win95" || def.id == "calc" || def.id == "matrix") 4.dp else 18.dp)
    val c = Color(def.color)
    val bg = when (def.id) { "win95" -> WIN_GRAY; "btw" -> Color(0xFF1E1E2E); "calc" -> Color(0xFF2B2B2B); else -> Color.Black }
    val ink = when (def.id) { "win95" -> Color.Black; "btw" -> Color(0xFFCDD6F4); else -> Color.White }
    val ring by animateColorAsState(if (selected) c else c.copy(alpha = 0.5f), tween(220), label = "secRing")
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).clip(shape).background(bg).border(if (selected) 2.dp else 1.dp, ring, shape)
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(raw(def.glyph), Modifier.width(52.dp), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = if (def.id == "win95") WIN_NAVY else c)
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(raw(if (def.id == "btw") def.title else tr(def.title)), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = ink)
            Text(raw(tr(def.subtitle)), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = ink.copy(alpha = 0.7f))
        }
        if (selected) Icon(Icons.Filled.CheckCircle, null, tint = if (def.id == "win95") WIN_NAVY else c)
    }
}
