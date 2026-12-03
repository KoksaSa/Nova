package ai.nova.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Нова думает: две дуги медленно идут навстречу друг другу, как круги по воде.
 *
 * Волна в этот момент врала: она означала «говорит», хотя ответ ещё только считается,
 * и человек слышал тишину. Думает — круг, говорит — волна.
 */
@Composable
fun ThinkingPulse(
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    size: Dp = 18.dp,
) {
    val tint = color.takeIf { it != Color.Unspecified } ?: LocalContentColor.current
    val transition = rememberInfiniteTransition(label = "thinking")
    val turn by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "thinking-turn",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
        label = "thinking-breathe",
    )
    Canvas(modifier.size(size)) {
        val stroke = this.size.minDimension * 0.14f
        val outer = this.size.minDimension / 2f - stroke / 2f
        // Внешняя дуга идёт по часовой стрелке, внутренняя — против: круг «думает», а не грузится.
        drawArc(
            color = tint,
            startAngle = turn,
            sweepAngle = 250f,
            useCenter = false,
            topLeft = Offset(center.x - outer, center.y - outer),
            size = Size(outer * 2, outer * 2),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
            alpha = 0.9f,
        )
        val inner = outer * 0.52f
        drawArc(
            color = tint,
            startAngle = -turn * 1.4f,
            sweepAngle = 200f,
            useCenter = false,
            topLeft = Offset(center.x - inner, center.y - inner),
            size = Size(inner * 2, inner * 2),
            style = Stroke(width = stroke * 0.8f, cap = StrokeCap.Round),
            alpha = 0.35f + 0.45f * breathe,
        )
    }
}
