package com.csqtt.client.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val LightPalette = listOf(
    Color(0xFFFF4D4D), // красный
    Color(0xFFFFD84D), // жёлтый
    Color(0xFF4DA3FF), // синий
    Color(0xFFFF7ACB), // розовый
)

private val Idle = Color(0xFF7C828C)

/** Квадратичная кривая Безье: точка при параметре t. */
private fun bezier(p0: Offset, c: Offset, p2: Offset, t: Float): Offset {
    val u = 1f - t
    return Offset(
        u * u * p0.x + 2f * u * t * c.x + t * t * p2.x,
        u * u * p0.y + 2f * u * t * c.y + t * t * p2.y,
    )
}

/**
 * Ёлочка с шариками и гирляндой вместо логотипа-маяка.
 * При включении лампочки «зажигаются» (вспышка, как фонарь маяка), затем гирлянда мигает, звезда пульсирует;
 * при выключении плавно гаснут, ёлка становится серой и неподвижной.
 * Рисуется в условной сетке 100×100 и масштабируется под размер.
 */
@Composable
fun ChristmasTree(active: Boolean, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "garland")
    val phase = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1600, easing = LinearEasing), RepeatMode.Restart),
        label = "garlandPhase",
    )

    // 0 = погашена, 1 = горит; плавный переход создаёт эффект зажигания
    val power by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = tween(durationMillis = if (active) 650 else 450),
        label = "power",
    )

    Canvas(modifier = modifier) {
        // phase читаем только пока что-то горит: в покое перерисовок нет
        val p = if (power > 0f) phase.value else 0f
        // вспышка в момент зажигания: пик посередине перехода
        val flash = sin(PI.toFloat() * power)
        val s = size.minDimension / 100f
        val ox = (size.width - 100f * s) / 2f
        val oy = (size.height - 100f * s) / 2f
        fun pt(x: Float, y: Float) = Offset(ox + x * s, oy + y * s)
        fun tone(c: Color) = lerp(c, Idle, 0.9f * (1f - power))

        drawTree(::pt, s, ::tone)

        // гирлянды: провисающие дуги по ярусам
        val garlands = listOf(
            Triple(pt(38f, 34f), pt(50f, 42f), pt(62f, 34f)),
            Triple(pt(33f, 50f), pt(50f, 60f), pt(67f, 50f)),
            Triple(pt(26f, 72f), pt(50f, 84f), pt(74f, 72f)),
        )
        val wire = tone(Color(0xFFFFE08A))
        garlands.forEach { (a, c, b) ->
            val path = Path().apply {
                moveTo(a.x, a.y)
                quadraticBezierTo(c.x, c.y, b.x, b.y)
            }
            drawPath(path, wire, style = Stroke(width = 1.1f * s, cap = StrokeCap.Round))
        }

        // шарики
        val balls = listOf(
            Triple(pt(38f, 60f), Color(0xFFE84545), 3.2f),
            Triple(pt(62f, 60f), Color(0xFFFFC83D), 3.2f),
            Triple(pt(33f, 80f), Color(0xFF4DA3FF), 3.4f),
            Triple(pt(50f, 83f), Color(0xFFFF7ACB), 3.2f),
            Triple(pt(67f, 80f), Color(0xFFE84545), 3.4f),
            Triple(pt(50f, 31f), Color(0xFF4DA3FF), 2.4f),
        )
        balls.forEach { (c, color, r) ->
            drawCircle(tone(color), radius = r * s, center = c)
            drawCircle(tone(Color.White).copy(alpha = if (active) 0.55f else 0.25f), radius = r * 0.32f * s, center = Offset(c.x - r * 0.35f * s, c.y - r * 0.35f * s))
        }

        // лампочки гирлянды: бегущее мигание, у каждой свой сдвиг фазы
        var i = 0
        garlands.forEach { (a, c, b) ->
            listOf(0.12f, 0.37f, 0.63f, 0.88f).forEach { t ->
                val pos = bezier(a, c, b, t)
                val base = LightPalette[i % LightPalette.size]
                val twinkle = 0.25f + 0.75f * (0.5f + 0.5f * sin(2f * PI.toFloat() * (p + i * 0.21f)))
                val level = (twinkle * power + flash * 0.6f).coerceIn(0f, 1f)
                if (level > 0f) drawCircle(base.copy(alpha = 0.35f * level), radius = (4.2f + 2f * flash) * s, center = pos)
                drawCircle(
                    color = lerp(tone(base).copy(alpha = 0.55f), base.copy(alpha = 0.35f + 0.65f * level), power),
                    radius = 1.9f * s,
                    center = pos,
                )
                i++
            }
        }

        // звезда на макушке
        val pulse = 0.6f + 0.4f * (0.5f + 0.5f * sin(2f * PI.toFloat() * p))
        val glow = (1f - power) + pulse * power
        if (power > 0f) drawCircle(Color(0xFFFFD84D).copy(alpha = (0.25f * glow + 0.3f * flash).coerceIn(0f, 1f)), radius = (9f + 4f * flash) * s, center = pt(50f, 9f))
        drawPath(starPath(::pt), tone(Color(0xFFFFC83D)).copy(alpha = glow))
    }
}

private fun DrawScope.drawTree(pt: (Float, Float) -> Offset, s: Float, tone: (Color) -> Color) {
    fun tier(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float, color: Color) {
        val path = Path().apply {
            moveTo(pt(x1, y1).x, pt(x1, y1).y)
            lineTo(pt(x2, y2).x, pt(x2, y2).y)
            lineTo(pt(x3, y3).x, pt(x3, y3).y)
            close()
        }
        drawPath(path, tone(color))
    }
    // ствол
    drawRect(
        color = tone(Color(0xFF8B5A2B)),
        topLeft = pt(44f, 86f),
        size = androidx.compose.ui.geometry.Size(12f * s, 9f * s),
    )
    // три яруса снизу вверх — верхние перекрывают нижние
    tier(14f, 86f, 50f, 40f, 86f, 86f, Color(0xFF1F8F4F))
    tier(22f, 64f, 50f, 26f, 78f, 64f, Color(0xFF27A85C))
    tier(30f, 42f, 50f, 14f, 70f, 42f, Color(0xFF31C16B))
}

private fun starPath(pt: (Float, Float) -> Offset): Path {
    val cx = 50f
    val cy = 9f
    val path = Path()
    for (k in 0 until 10) {
        val r = if (k % 2 == 0) 6.5f else 2.8f
        val a = (-90.0 + 36.0 * k) * PI / 180.0
        val o = pt(cx + (r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat())
        if (k == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
    }
    path.close()
    return path
}
