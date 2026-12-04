package ai.nova.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.rememberWindowState
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.voice.VoiceController
import java.awt.GraphicsEnvironment

private const val WIDGET_WIDTH = 176
private const val WIDGET_HEIGHT = 200
private const val ORB_SIZE = 104

/**
 * Плавающий значок Нова на рабочем столе: прозрачный фон, только сфера и подпись.
 *
 * Нажал — Нова слушает, ещё раз — замолчала. Окно программы открывать не нужно: значок висит
 * поверх всех окон. Двойной щелчок открывает саму программу. Фокус значок не забирает,
 * поэтому можно продолжать работать в других окнах.
 */
@Composable
fun DesktopWidget(c: DesktopContainer, dark: Boolean, accent: Accent, onOpen: () -> Unit) {
    val settings by c.settings.state.collectAsState()
    if (!settings.widgetOn) return
    val area = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    val saved = settings.widgetX?.let { x -> settings.widgetY?.let { y -> WindowPosition(x.dp, y.dp) } }
    val state = rememberWindowState(
        size = DpSize(WIDGET_WIDTH.dp, WIDGET_HEIGHT.dp),
        position = saved ?: WindowPosition(
            (area.x + area.width - WIDGET_WIDTH - 24).dp,
            (area.y + area.height - WIDGET_HEIGHT - 24).dp,
        ),
    )
    // Значок перетащили — запоминаем место, чтобы он вернулся туда же после перезапуска.
    DisposableEffect(Unit) {
        onDispose {
            (state.position as? WindowPosition.Absolute)?.let { pos ->
                c.settings.update { it.copy(widgetX = pos.x.value.toInt(), widgetY = pos.y.value.toInt()) }
            }
        }
    }
    Window(
        onCloseRequest = { c.settings.update { it.copy(widgetOn = false) } },
        state = state,
        title = settings.assistantName,
        undecorated = true,
        // Прозрачный фон — значок без рамки: видна только сфера. На части видеокарт Windows
        // прозрачность не рисуется, поэтому у сферы есть своя мягкая подложка.
        transparent = true,
        resizable = false,
        // Фокус не забираем: человек разговаривает, продолжая работать в других программах.
        focusable = false,
        alwaysOnTop = true,
    ) {
        NovaTheme(dark, accent) { WidgetBody(c, onOpen, state) }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun WidgetBody(c: DesktopContainer, onOpen: () -> Unit, state: WindowState) {
    val p = palette
    val voice by c.voice.state.collectAsState()
    val waiting by c.voice.waitingForName.collectAsState()
    var hovered by remember { mutableStateOf(false) }
    val mode = when (voice) {
        is VoiceController.State.Listening -> OrbMode.LISTENING
        is VoiceController.State.Thinking, is VoiceController.State.Preparing -> OrbMode.THINKING
        is VoiceController.State.Speaking -> OrbMode.SPEAKING
        is VoiceController.State.Error -> OrbMode.ERROR
        VoiceController.State.Idle -> OrbMode.IDLE
    }
    val level = (voice as? VoiceController.State.Listening)?.level ?: 0f
    val caption = when (val v = voice) {
        is VoiceController.State.Listening -> v.partial.ifBlank { "Слушаю…" }
        is VoiceController.State.Thinking -> "Думаю…"
        is VoiceController.State.Speaking -> "Говорю…"
        is VoiceController.State.Preparing -> "Готовлю слух…"
        is VoiceController.State.Error -> v.message
        VoiceController.State.Idle -> if (waiting) "Жду имя" else ""
    }
    Column(
        Modifier.fillMaxSize()
            // Значок можно перетащить в любое место экрана: окно без рамки, двигаем сами.
            .pointerInput(Unit) {
                detectDragGestures { change, drag ->
                    change.consume()
                    (state.position as? WindowPosition.Absolute)?.let { pos ->
                        state.position = WindowPosition(pos.x + drag.x.toDp(), pos.y + drag.y.toDp())
                    }
                }
            }
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            // В покое значок полупрозрачный: он не должен заслонять работу.
            .alpha(if (hovered || voice !is VoiceController.State.Idle) 1f else 0.82f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size((ORB_SIZE + 28).dp)
                .clip(CircleShape)
                .background(p.background.copy(alpha = 0.55f))
                .border(1.dp, p.outline.copy(alpha = 0.5f), CircleShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .combinedClickable(
                    onClick = { c.voice.toggle() },
                    onDoubleClick = onOpen,
                )
                .padding(14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Orb(ORB_SIZE.dp, level = level, mode = mode)
        }
        if (caption.isNotBlank()) {
            Text(
                caption,
                style = MaterialTheme.typography.bodySmall,
                color = if (voice is VoiceController.State.Error) p.danger else p.muted,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = (WIDGET_WIDTH - 16).dp)
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(p.background.copy(alpha = 0.66f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
