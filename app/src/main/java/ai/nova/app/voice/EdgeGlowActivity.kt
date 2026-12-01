package ai.nova.app.voice

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
 * Прозрачное окно поверх блокировки: по краям экрана бежит акцентная рамка, пока Нова
 * слушает, думает и отвечает. Окно не забирает касания, поэтому разблокировать телефон можно.
 */
class EdgeGlowActivity : ComponentActivity() {
    private val container: AppContainer get() = (application as NovaApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // «Стоп» мог прозвучать, пока окно запускалось: не будим экран зря.
        if (!container.edgeGlow.active.value) {
            finish()
            return
        }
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
                EdgeGlow(
                    container = container,
                    onFinish = {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        finish()
                    },
                )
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
    val fade by animateFloatAsState(if (active) 1f else 0f, tween(260), label = "edge-fade")
    val pulse by rememberInfiniteTransition(label = "edge-glow").animateFloat(
        0.55f, 1f,
        infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "edge-pulse",
    )
    val accent = MaterialTheme.colorScheme.primary

    // После ответа/«стоп» окно плавно гаснет и закрывается; страховка — две минуты.
    LaunchedEffect(active) {
        if (!active) {
            delay(340)
            onFinish()
        }
    }
    LaunchedEffect(Unit) {
        delay(120_000)
        onFinish()
    }

    Canvas(Modifier.fillMaxSize()) {
        val corner = 30.dp.toPx()
        val glow = fade * pulse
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
