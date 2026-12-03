package ai.nova.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Нова говорит: живая звуковая волна.
 *
 * Раньше в чате мигали три точки — это читалось как «печатает», хотя Нова отвечает голосом.
 * Здесь столбики бегут волной с рассинхроном, как эквалайзер: видно, что она именно говорит.
 * Одна Canvas-отрисовка на кадр, без лишних композиций, — анимация дешёвая на телефоне.
 */
@Composable
fun SpeakingWave(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    active: Boolean = true,
    bars: Int = 5,
    barWidth: Dp = 3.dp,
    barGap: Dp = 3.dp,
    height: Dp = 18.dp,
) {
    val wave = color.takeIf { it != Color.Unspecified } ?: androidx.compose.material3.LocalContentColor.current
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "wave-phase",
    )
    Canvas(modifier.size(width = barWidth * bars + barGap * (bars - 1), height = height)) {
        val w = barWidth.toPx()
        val gap = barGap.toPx()
        val mid = size.height / 2f
        for (i in 0 until bars) {
            // Каждый столбик отстаёт от соседнего: получается речь, а не ровная пульсация.
            val level = if (active) abs(sin((phase + i * 0.13f) * 2f * PI)).toFloat() else 0.4f
            val bar = size.height * (0.22f + 0.78f * level * level)
            drawRoundRect(
                color = wave,
                topLeft = Offset(i * (w + gap), mid - bar / 2f),
                size = Size(w, bar),
                cornerRadius = CornerRadius(w / 2f, w / 2f),
            )
        }
    }
}
