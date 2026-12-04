package ai.nova.desktop.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import ai.nova.core.assistant.RuFormat
import ai.nova.core.model.ConversationMessage
import ai.nova.core.model.MessageRole
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.voice.VoiceController
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@Composable
fun ChatScreen(c: DesktopContainer, onBack: () -> Unit, openSettings: () -> Unit) {
    val p = palette
    val messages by remember { c.store.conversations.observeRecent(400) }.collectAsState(emptyList())
    val busy by c.busy.collectAsState()
    val error by c.error.collectAsState()
    val settings by c.settings.state.collectAsState()
    var input by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    // Подписи дней считаются один раз на новый список, а не при каждой перерисовке.
    val rows = remember(messages) {
        val zone = ZoneId.systemDefault()
        var lastDay: LocalDate? = null
        messages.sortedBy { it.createdAt }.map { m ->
            val day = m.createdAt.atZone(zone).toLocalDate()
            val header = if (day != lastDay) day else null
            lastDay = day
            header to m
        }
    }
    // Новое сообщение или «печатает…» — прокрутка вниз.
    LaunchedEffect(rows.lastOrNull()?.second?.id, busy) {
        val last = rows.size - 1 + (if (busy) 1 else 0)
        if (last >= 0) list.animateScrollToItem(last)
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun send(text: String = input) {
        val t = text.trim()
        if (t.isEmpty() || busy) return
        input = ""
        scope.launch { c.send(t) }
    }

    Column(Modifier.fillMaxSize()) {
        // Шапка
        val cfg = remember(settings) { c.aiConfig(settings) }
        val ai = settings.aiEnabled && cfg.isComplete
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 28.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            IconCircle(Icons.AutoMirrored.Rounded.ArrowBack, "Назад", onBack, size = 40.dp)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Разговор", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (ai) "Облачный AI · ${cfg.model}" else "Работаю без интернета · подключите AI в настройках",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!ai) GhostButton("Подключить AI", openSettings)
            if (rows.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                IconCircle(Icons.Rounded.DeleteSweep, "Очистить чат", { confirmClear = true }, size = 38.dp)
            }
        }
        Divider()
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (rows.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(horizontal = NovaSpace.xxl), contentAlignment = Alignment.Center) {
                    Text(
                        "Начните разговор — напишите или скажите внизу.",
                        style = MaterialTheme.typography.bodyMedium, color = palette.muted, textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    state = list, modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 24.dp),
                ) {
                    items(rows, key = { it.second.id }) { (header, m) ->
                        Column(Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 32.dp)) {
                            if (header != null) DayChip(header)
                            MessageRow(m)
                        }
                    }
                    if (busy) item(key = "typing") {
                        Box(Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 32.dp)) { Typing() }
                    }
                }
                VerticalScrollbar(
                    rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(vertical = 6.dp, horizontal = 4.dp),
                    style = scrollbarStyle(),
                )
            }
        }
        error?.let { e ->
            Row(
                Modifier.padding(horizontal = 32.dp).widthIn(max = 860.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                    .clip(RoundedCornerShape(12.dp)).background(p.danger.copy(alpha = 0.1f)).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(e, style = MaterialTheme.typography.bodySmall.copy(color = p.danger), modifier = Modifier.weight(1f))
                IconCircle(Icons.Rounded.Close, "Скрыть", { c.dismissError() }, size = 26.dp)
            }
        }
        Composer(input, { input = it }, ::send, c.voice.state, busy, focus, onMic = { c.voice.toggle() })
    }
    if (confirmClear) ConfirmDialog(
        "Очистить чат?", "История разговора на этом компьютере удалится. Заметки, задачи, напоминания и траты останутся.", "Очистить",
        onConfirm = { scope.launch { c.clearChat() } }, onDismiss = { confirmClear = false },
    )
}

@Composable
private fun DayChip(day: LocalDate) {
    val today = LocalDate.now()
    val text = when (day) {
        today -> "Сегодня"
        today.minusDays(1) -> "Вчера"
        else -> RuFormat.date(day, today).removePrefix("в ").replaceFirstChar { it.uppercase() }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) { Tag(text) }
}

@Composable
private fun MessageRow(m: ConversationMessage) {
    val p = palette
    val mine = m.role == MessageRole.USER
    val time = RuFormat.time(m.createdAt.atZone(ZoneId.systemDefault()).toLocalTime())
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }
    Row(Modifier.fillMaxWidth().hoverable(src).padding(vertical = 4.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Top) {
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, modifier = Modifier.widthIn(max = 620.dp)) {
            val shape = if (mine) {
                RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, 6.dp, NovaRadius.bubble)
            } else {
                RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp)
            }
            // Ссылки на источники хранятся в тексте сообщения теми же строками, что и на телефоне:
            // показываем их отдельными нажимаемыми строками, а из пузыря убираем.
            val references = remember(m.content) { ai.nova.core.web.CitationManager.parse(m.content) }
            val body = remember(m.content, references) {
                if (references.isEmpty()) m.content else ai.nova.core.web.CitationManager.strip(m.content)
            }
            Box(
                Modifier.clip(shape)
                    .background(if (mine) p.userBubble else p.surface)
                    .then(if (mine) Modifier else Modifier.border(1.dp, p.outline, shape))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                SelectionContainer {
                    Text(
                        remember(body) { markdownAnnotated(body) },
                        style = MaterialTheme.typography.bodyLarge.copy(color = if (mine) p.onUserBubble else p.text),
                    )
                }
            }
            if (references.isNotEmpty()) SourcesList(references)
            Row(Modifier.height(24.dp).padding(top = 4.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(time, style = MaterialTheme.typography.labelSmall)
                if (hovered || copied) Text(
                    if (copied) "Скопировано" else "Копировать",
                    style = MaterialTheme.typography.labelSmall.copy(color = if (copied) p.success else p.accent),
                    modifier = Modifier.padding(start = 10.dp).clip(RoundedCornerShape(4.dp)).clickable {
                        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(m.content), null) }
                        copied = true
                    },
                )
            }
        }
    }
}

/** Источники под ответом: название и сайт нажимаются и открываются в браузере. */
@Composable
private fun SourcesList(references: List<ai.nova.core.web.WebSource>) {
    val p = palette
    Column(Modifier.padding(top = 6.dp, start = 6.dp).widthIn(max = 620.dp)) {
        Text(ai.nova.core.web.CitationManager.HEADER, style = MaterialTheme.typography.labelMedium.copy(color = p.muted))
        references.forEachIndexed { i, ref ->
            val ok = remember(ref.url) { runCatching { java.awt.Desktop.isDesktopSupported() }.getOrDefault(false) }
            Text(
                "${i + 1}. ${ref.title} — ${ref.site}",
                style = MaterialTheme.typography.labelMedium.copy(color = p.accent),
                modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(4.dp)).clickable(enabled = ok) {
                    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(ref.url)) }
                },
            )
        }
    }
}

/**
 * Нова готовит ответ — и это слышно: в пузыре бежит звуковая волна, как эквалайзер речи.
 * Три мигающие точки читались как «печатает», хотя Нова говорит голосом (как и в версии для телефона).
 */
@Composable
private fun Typing() {
    val p = palette
    val t = rememberInfiniteTransition()
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart))
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Orb(30.dp, mode = OrbMode.THINKING)
        Spacer(Modifier.width(12.dp))
        Row(
            Modifier.clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp)).background(p.surface)
                .border(1.dp, p.outline, RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp)).padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(width = 24.dp, height = 16.dp)) {
                val w = 3.dp.toPx()
                val gap = 3.dp.toPx()
                val mid = size.height / 2f
                repeat(5) { i ->
                    val level = kotlin.math.abs(kotlin.math.sin((phase + i * 0.13f) * 2f * kotlin.math.PI.toFloat()))
                    val bar = size.height * (0.22f + 0.78f * level * level)
                    drawRoundRect(
                        color = p.muted,
                        topLeft = Offset(i * (w + gap), mid - bar / 2f),
                        size = Size(w, bar),
                        cornerRadius = CornerRadius(w / 2f, w / 2f),
                    )
                }
            }
            Text("говорит…", style = MaterialTheme.typography.bodySmall, color = p.muted)
        }
    }
}

@Composable
private fun Composer(
    value: String, onChange: (String) -> Unit, onSend: (String) -> Unit, voiceState: StateFlow<VoiceController.State>, busy: Boolean,
    focus: FocusRequester, onMic: () -> Unit,
) {
    val p = palette
    // Состояние голоса меняется 10 раз в секунду, пока слушаем, — перерисовывается только поле ввода, не весь чат.
    val voice = voiceState.collectAsState().value
    val listening = voice is VoiceController.State.Listening
    val speaking = voice is VoiceController.State.Speaking
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // Строка состояния голоса над полем ввода.
        AnimatedVisibility(voice !is VoiceController.State.Idle, enter = fadeIn(), exit = fadeOut()) {
            val text = when (voice) {
                is VoiceController.State.Listening -> voice.partial.ifBlank { "Слушаю… говорите" }
                is VoiceController.State.Thinking -> "«${voice.heard}»"
                is VoiceController.State.Speaking -> "Говорю… Esc — замолчать"
                is VoiceController.State.Preparing -> voice.percent?.let { "Скачиваю распознавание речи… $it% · нажмите ещё раз, чтобы отменить" } ?: "Загружаю распознавание речи…"
                is VoiceController.State.Error -> voice.message
                VoiceController.State.Idle -> ""
            }
            Row(Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (listening || speaking) Orb(
                    22.dp,
                    mode = if (listening) OrbMode.LISTENING else OrbMode.SPEAKING,
                    level = (voice as? VoiceController.State.Listening)?.level ?: 0f,
                )
                Text(
                    text, style = MaterialTheme.typography.bodyMedium.copy(color = if (voice is VoiceController.State.Error) p.danger else p.muted),
                    modifier = Modifier.padding(start = 10.dp), maxLines = 2,
                )
            }
        }
        Row(
            Modifier.widthIn(max = 860.dp).fillMaxWidth().clip(RoundedCornerShape(NovaRadius.field)).background(p.surface)
                .border(1.dp, if (listening) p.accent else p.outline, RoundedCornerShape(NovaRadius.field)).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).heightIn(min = 40.dp).padding(vertical = 9.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(if (busy) "Нова думает…" else "Напишите Нова или нажмите на микрофон", style = MaterialTheme.typography.bodyLarge.copy(color = p.faint))
                BasicTextField(
                    value, onChange, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text), cursorBrush = SolidColor(p.accent), maxLines = 6,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                        // Enter — отправить, Shift+Enter — новая строка.
                        if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isShiftPressed) { onSend(value); true } else false
                    },
                )
            }
            val preparing = voice is VoiceController.State.Preparing
            IconCircle(
                if (listening || speaking || preparing) Icons.Rounded.Stop else Icons.Rounded.Mic, if (listening || speaking || preparing) "Остановить" else "Сказать голосом", onMic, size = 40.dp,
                tint = if (listening) Color.White else p.muted, background = if (listening) p.danger else null,
            )
            Spacer(Modifier.width(6.dp))
            val canSend = value.isNotBlank() && !busy
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(if (canSend) p.accent else p.surfaceHover).clickable(enabled = canSend) { onSend(value) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.AutoMirrored.Rounded.Send, "Отправить", tint = if (canSend) p.onAccent else p.faint, modifier = Modifier.size(18.dp)) }
        }
        Text(
            "Enter — отправить · Shift+Enter — новая строка · Ctrl+Пробел — голос · Ctrl+1…5 — разделы",
            style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 8.dp),
        )
    }
}
