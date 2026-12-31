package app.glasstavern

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/*
 * Frosted Glass — опциональный редизайн (Look.style = "frost").
 *
 * Сделан так, чтобы работал ТОЛЬКО он один: весь код стиля лежит здесь и подключается ранним возвратом из
 * Modifier.glass()/Backdrop(), поэтому при активном Frosted Glass кисти, градиенты и блики стилей
 * «Минимализм» и «Liquid Glass» вообще не создаются (никакой двойной загрузки оформления).
 * Фон рисуется на пониженной частоте кадров (≈15 к/с): пятна двигаются медленно, а полноэкранные градиенты
 * на 120–144 Гц грели телефон сильнее всего.
 */

/** Активен ли Frosted Glass. */
fun Look.frost(): Boolean = style == "frost"

/** Модификатор «матового стекла»: плотная полупрозрачная плёнка, верхний блик и светящийся кант. */
@Composable
fun Modifier.frostSurface(shape: Shape, alpha: Float, tint: Color): Modifier {
    val look = LocalLook.current
    val dark = look.dark
    val k = if (dark) 1f else 2.1f
    val a = alpha.coerceIn(0f, 1f)
    val depth = look.frostDepth.coerceIn(0f, 1f)
    val glow = look.frostGlow.coerceIn(0f, 1f)
    // основа: свой оттенок (акцент) или холодное молоко
    val base = if (tint != Color.White) tint else if (dark) Color(0xFFB9C4E6) else Color.White
    // матовая трёхступенчатая заливка: плотнее у краёв, прозрачнее в середине
    val fill = remember(base, a, k, dark) {
        val top = (a * (1.55f + depth * 0.55f) * k).coerceAtMost(0.94f)
        val mid = (a * (0.95f + depth * 0.25f) * k).coerceAtMost(0.86f)
        val bot = (a * 1.25f * k).coerceAtMost(0.9f)
        Brush.verticalGradient(listOf(base.copy(alpha = top), base.copy(alpha = mid), base.copy(alpha = bot)))
    }
    // верхний блик («иней» на грани стекла)
    val gloss = remember(dark, depth, glow) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = (if (dark) 0.20f else 0.72f) * depth + glow * 0.06f),
            0.32f to Color.White.copy(alpha = (if (dark) 0.04f else 0.10f) * depth),
            0.55f to Color.Transparent,
        )
    }
    val rim = look.glassBorder.coerceIn(0f, 1f)
    val rimColor = if (dark) Color.White else Color(0xFF8E9BC4)
    val rimBrush = remember(rimColor, rim, glow) {
        Brush.linearGradient(listOf(
            rimColor.copy(alpha = (rim * 0.95f).coerceIn(0f, 1f)),
            rimColor.copy(alpha = (rim * 0.10f + glow * 0.05f).coerceIn(0f, 1f)),
            rimColor.copy(alpha = (rim * (0.45f + glow * 0.25f)).coerceIn(0f, 1f)),
        ))
    }
    return this.clip(shape).background(fill).background(gloss).border(1.5.dp, rimBrush, shape)
}

/** Кнопка-акцент в стиле Frosted Glass. */
@Composable
fun Modifier.frostPrimary(shape: Shape): Modifier {
    val look = LocalLook.current
    val a = Color(look.accent)
    val b = Color(look.accent2)
    val fill = remember(a, b) { Brush.linearGradient(listOf(lerp(a, b, 0.25f), b)) }
    val gloss = remember { Brush.verticalGradient(0f to Color.White.copy(alpha = 0.34f), 0.5f to Color.Transparent) }
    return this.clip(shape).background(fill).background(gloss).border(1.2.dp, Color.White.copy(alpha = 0.4f), shape)
}

/** Чипсы/фильтры в стиле Frosted Glass. */
@Composable
fun Modifier.frostChip(shape: Shape, selected: Boolean): Modifier {
    val look = LocalLook.current
    val acc = Color(look.accent)
    val solid = Color(if (look.dark) 0xFFB9C4E6 else 0xFFFFFFFF)
    val fill = if (selected) acc.copy(alpha = 0.34f) else solid.copy(alpha = if (look.dark) 0.07f else 0.5f)
    val line = if (selected) acc.copy(alpha = 0.85f) else solid.copy(alpha = if (look.dark) 0.20f else 0.35f)
    return this.clip(shape).background(fill).border(1.dp, line, shape)
}

/** Фон Frosted Glass: большие мягкие цветовые пятна и медленно «дышащий» блик. */
@Composable
fun FrostBackdrop(look: Look) {
    val c1 by animateColorAsState(Color(look.accent), tween(700), label = "fc1")
    val c2 by animateColorAsState(Color(look.accent2), tween(700), label = "fc2")
    val dark = look.dark
    val bg = look.baseBg()
    val animated = look.animatedBg
    val t = remember { mutableFloatStateOf(0.1f) }
    LaunchedEffect(animated) {
        if (!animated) { t.floatValue = 0.1f; return@LaunchedEffect }
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now -> t.floatValue = (((now - start) / 1_000_000_000f) % 44f) / 44f }
            delay(64)   // ≈15 к/с: медленное движение, минимум работы GPU
        }
    }
    val strength = if (dark) 0.62f else 0.5f
    val mist = if (dark) Color.White else Color(0xFFF7F9FF)
    Canvas(Modifier.fillMaxSize()) {
        drawRect(bg)
        val w = size.width
        val h = size.height
        val r1 = w * 1.05f
        val p1 = Offset(w * 0.16f, h * 0.10f)
        drawCircle(Brush.radialGradient(listOf(c1.copy(alpha = strength), Color.Transparent), center = p1, radius = r1), radius = r1, center = p1)
        val r2 = w * 1.1f
        val p2 = Offset(w * 0.86f, h * 0.74f)
        drawCircle(Brush.radialGradient(listOf(c2.copy(alpha = strength * 0.92f), Color.Transparent), center = p2, radius = r2), radius = r2, center = p2)
        // «дыхание» блика: t читается только в фазе рисования, перекомпозиции нет
        val a = t.floatValue * 2f * PI.toFloat()
        val r3 = w * 0.78f
        val p3 = Offset(w * (0.52f + 0.14f * cos(a)), h * (0.36f + 0.09f * sin(a)))
        drawCircle(Brush.radialGradient(listOf(mist.copy(alpha = if (dark) 0.06f else 0.30f), Color.Transparent), center = p3, radius = r3), radius = r3, center = p3)
        // лёгкая дымка сверху и затемнение снизу для читаемости
        drawRect(Brush.verticalGradient(listOf(c1.copy(alpha = if (dark) 0.10f else 0.12f), Color.Transparent, Color.Black.copy(alpha = look.bgDim * 0.35f))))
    }
}

