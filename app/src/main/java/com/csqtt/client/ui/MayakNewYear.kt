package com.csqtt.client.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.util.Calendar

/** Тёмная ли сейчас тема приложения (по фону), чтобы цвета читались и в светлой теме. */
@Composable
internal fun mayakDarkUi(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f

/** Золото: яркое на тёмном фоне, тёмное на светлом. */
@Composable
internal fun festiveGold(): Color = if (mayakDarkUi()) Color(0xFFFFD166) else Color(0xFFA86A00)

/** Зелёный «Интернет работает»: читается на обоих фонах. */
@Composable
internal fun festiveGreen(): Color = if (mayakDarkUi()) Color(0xFF7BE495) else Color(0xFF1B8A4C)

/** Новогодний вид: с 1 декабря по 15 января вместо маяка — ёлочка (по времени телефона). */
internal fun isNewYearSeason(now: Calendar = Calendar.getInstance()): Boolean {
    val month = now.get(Calendar.MONTH)
    val day = now.get(Calendar.DAY_OF_MONTH)
    return month == Calendar.DECEMBER || (month == Calendar.JANUARY && day <= 15)
}

private val TreeGreen = Color(0xFF1F8A4C)
private val TreeGreenDark = Color(0xFF17703D)
private val TreeOff = Color(0xFF2C4A3A)
private val TreeOffDark = Color(0xFF253F32)
private val Trunk = Color(0xFF7A4B2A)
private val Gold = Color(0xFFFFD166)
private val LightsOff = Color(0xFF3E4A57)
private val LightColors = listOf(Color(0xFFFF5A5A), Color(0xFFFFD166), Color(0xFF4CC9F0), Color(0xFF7BE495))

private fun tri(u: Float, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) = Path().apply {
    moveTo(x1 * u, y1 * u); lineTo(x2 * u, y2 * u); lineTo(x3 * u, y3 * u); close()
}

/**
 * Ёлочка в той же сетке 108×108, что и маяк. [lit] — горят огоньки и звезда;
 * [twinkle] 0..1 — огоньки по очереди мигают (два набора в противофазе).
 */
internal fun DrawScope.drawNewYearTree(lit: Boolean, twinkle: Float) {
    val u = size.minDimension / 108f
    val green = if (lit) TreeGreen else TreeOff
    val dark = if (lit) TreeGreenDark else TreeOffDark
    // ствол
    drawRect(Trunk, topLeft = Offset(49f * u, 90f * u), size = Size(10f * u, 10f * u))
    // ярусы: левая половина светлее, правая темнее — объём
    for ((top, bottom, half) in listOf(Triple(52f, 92f, 36f), Triple(32f, 70f, 28f), Triple(16f, 48f, 20f))) {
        drawPath(tri(u, 54f, top, 54f - half, bottom, 54f + half, bottom), green)
        drawPath(tri(u, 54f, top, 54f, bottom, 54f + half, bottom), dark)
    }
    // гирлянда-нитки
    val garland = if (lit) Gold.copy(alpha = 0.8f) else Color(0xFF55606B)
    for ((y1, y2, x1, x2) in listOf(listOf(40f, 36f, 38f, 70f), listOf(62f, 56f, 32f, 78f), listOf(84f, 78f, 26f, 84f))) {
        val p = Path().apply {
            moveTo(x1 * u, y2 * u)
            quadraticBezierTo(54f * u, (y1 + 8f) * u, x2 * u, (y2 - 2f) * u)
        }
        drawPath(p, garland, style = Stroke(width = 1.4f * u))
    }
    // огоньки
    val lights = listOf(
        46f to 40f, 62f to 38f, 40f to 60f, 54f to 64f, 68f to 58f,
        34f to 82f, 46f to 86f, 60f to 84f, 74f to 80f, 52f to 30f,
    )
    lights.forEachIndexed { i, (x, y) ->
        val c = LightColors[i % LightColors.size]
        if (lit) {
            val a = if (i % 2 == 0) twinkle else 1.25f - twinkle
            val alpha = a.coerceIn(0.35f, 1f)
            drawCircle(c.copy(alpha = 0.35f * alpha), radius = 5.5f * u, center = Offset(x * u, y * u))
            drawCircle(c.copy(alpha = alpha), radius = 3f * u, center = Offset(x * u, y * u))
        } else {
            drawCircle(LightsOff, radius = 3f * u, center = Offset(x * u, y * u))
        }
    }
    // звезда
    val star = Path()
    for (k in 0 until 10) {
        val r = if (k % 2 == 0) 8f else 3.5f
        val ang = Math.toRadians((-90 + k * 36).toDouble())
        val px = (54f + r * Math.cos(ang).toFloat()) * u
        val py = (12f + r * Math.sin(ang).toFloat()) * u
        if (k == 0) star.moveTo(px, py) else star.lineTo(px, py)
    }
    star.close()
    if (lit) drawCircle(Gold.copy(alpha = 0.3f), radius = 11f * u, center = Offset(54f * u, 12f * u))
    drawPath(star, if (lit) Gold else Color(0xFF5B6470))
}

/** «До Нового года: 26 дн. 05:12:30», с 1 по 15 января — «С Новым годом!». Тикает раз в секунду. */
@Composable
internal fun NewYearCountdown() {
    val now by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1000 - (System.currentTimeMillis() % 1000))
        }
    }
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    val january = cal.get(Calendar.MONTH) == Calendar.JANUARY
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (january) {
            Text(
                "С Новым ${cal.get(Calendar.YEAR)} годом!",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
                color = festiveGold(),
            )
        } else {
            val target = Calendar.getInstance().apply {
                clear()
                set(cal.get(Calendar.YEAR) + 1, Calendar.JANUARY, 1, 0, 0, 0)
            }.timeInMillis
            val left = ((target - now) / 1000).coerceAtLeast(0)
            val days = left / 86400
            val h = (left % 86400) / 3600
            val m = (left % 3600) / 60
            val s = left % 60
            Text(
                "До Нового года: $days ${daysWord(days)} %02d:%02d:%02d".format(h, m, s),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = festiveGold(),
            )
        }
    }
}

private fun daysWord(n: Long): String {
    val n100 = n % 100
    val n10 = n % 10
    return when {
        n100 in 11..14 -> "дней"
        n10 == 1L -> "день"
        n10 in 2..4 -> "дня"
        else -> "дней"
    }
}

/** «С наступающим 2027!» в декабре, «Счастливого 2027 года!» в январе. */
internal fun newYearGreeting(now: Calendar = Calendar.getInstance()): String {
    val year = now.get(Calendar.YEAR)
    return if (now.get(Calendar.MONTH) == Calendar.DECEMBER) "С наступающим ${year + 1}!" else "Счастливого $year года!"
}

/** Неподвижные снежинки на фоне главного экрана (без анимации — не грузит старые телефоны). */
@Composable
internal fun NewYearSnow(modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val color = if (mayakDarkUi()) Color.White.copy(alpha = 0.35f) else Color(0xFF6A8CC7).copy(alpha = 0.35f)
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val flakes = listOf(
            0.08f to 0.05f, 0.88f to 0.09f, 0.20f to 0.16f, 0.70f to 0.22f, 0.05f to 0.36f,
            0.93f to 0.40f, 0.14f to 0.55f, 0.86f to 0.60f, 0.40f to 0.03f, 0.60f to 0.12f,
            0.03f to 0.72f, 0.95f to 0.78f,
        )
        flakes.forEachIndexed { i, (fx, fy) ->
            val c = Offset(size.width * fx, size.height * fy)
            val r = (5 + (i % 3) * 3).dp.toPx()
            for (k in 0 until 3) {
                val ang = Math.toRadians((90 + k * 60).toDouble())
                val dx = (r * Math.cos(ang)).toFloat()
                val dy = (r * Math.sin(ang)).toFloat()
                drawLine(color, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), strokeWidth = 1.4f.dp.toPx())
            }
        }
    }
}
