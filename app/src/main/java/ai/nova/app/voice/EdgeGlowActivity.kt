package ai.nova.app.voice

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.NovaApp
import ai.nova.app.ui.theme.NovaTheme
import kotlinx.coroutines.delay

/**
 * Прозрачное окно поверх блокировки: короткая вспышка по краям, когда Нова услышала
 * обращение, и мерцание, пока она думает. Пока отвечает — рамка не отвлекает.
 * Окно не забирает касания, поэтому разблокировать телефон можно.
 */
class EdgeGlowActivity : ComponentActivity() {
    private val container: AppContainer get() = (application as NovaApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        enableEdgeToEdge()
        // Пока идёт прослушивание/ответ, экран не должен гаснуть; касания проходят к блокировке.
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        )
        container.edgeGlow.onActivityCreated()
        setContent {
            val s by container.settings.settings.collectAsStateWithLifecycle()
            NovaTheme(s.themeMode, s.dynamicColor, s.accent) {
                EdgeGlow(container = container, onFinish = { finish() })
            }
        }
    }

    override fun onDestroy() {
        container.edgeGlow.onActivityDestroyed()
        super.onDestroy()
    }
}

@Composable
private fun EdgeGlow(container: AppContainer, onFinish: () -> Unit) {
    val active by container.edgeGlow.active.collectAsState()
    val heardAt by container.edgeGlow.heardAt.collectAsState()
    val voice by container.voice.state.collectAsState()
    val fade by animateFloatAsState(if (active) 1f else 0f, tween(220), label = "edge-fade")
    val flash = remember { Animatable(0f) }
    val blink by rememberInfiniteTransition(label = "edge-thinking").animateFloat(
        0.15f, 0.95f,
        infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "edge-blink",
    )
    val accent = MaterialTheme.colorScheme.primary

    // «Услышала»: две короткие вспышки, потом рамка гаснет.
    LaunchedEffect(heardAt) {
        if (heardAt <= 0L) return@LaunchedEffect
        flash.snapTo(0f)
        repeat(2) {
            flash.animateTo(1f, tween(130))
            flash.animateTo(0.12f, tween(170))
        }
        flash.animateTo(0f, tween(220))
    }

    // Пока думает — мягко мерцает; во время ответа не отвлекает.
    val alpha = when {
        // Вспышку «услышала» не обрываем даже очень быстрым ответом.
        flash.value > 0.01f -> flash.value
        voice is VoiceState.Speaking -> 0f
        voice is VoiceState.Thinking -> blink
        else -> 0f
    }

    // После ответа/«стоп» окно плавно гаснет и закрывается; страховка — две минуты.
    LaunchedEffect(active) {
        if (!active) {
            delay(300)
            onFinish()
        }
    }
    LaunchedEffect(Unit) {
        delay(120_000)
        onFinish()
    }

    Canvas(Modifier.fillMaxSize()) {
        val corner = 30.dp.toPx()
        val glow = fade * alpha
        // Несколько полупрозрачных контуров дают мягкое свечение без размытия.
        for (i in 0..4) {
            val inset = (i * 2).dp.toPx()
            val width = (12 - i * 2).dp.toPx()
            drawRoundRect(
                color = accent.copy(alpha = (0.10f - i * 0.015f).coerceAtLeast(0.03f) * glow),
                topLeft = Offset(inset, inset),
                size = Size(size.width - inset * 2, size.height - inset * 2),
                cornerRadius = CornerRadius(corner),
                style = Stroke(width = width),
            )
        }
        // Чёткая тонкая линия по самому краю — её видно на чёрном экране.
        drawRoundRect(
            color = accent.copy(alpha = 0.9f * glow),
            topLeft = Offset(1.5.dp.toPx(), 1.5.dp.toPx()),
            size = Size(size.width - 3.dp.toPx(), size.height - 3.dp.toPx()),
            cornerRadius = CornerRadius(corner),
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}
