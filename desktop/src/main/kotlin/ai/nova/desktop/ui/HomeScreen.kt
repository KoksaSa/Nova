package ai.nova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ai.nova.core.model.MessageRole
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.UpdateChecker
import ai.nova.desktop.voice.VoiceController
import kotlinx.coroutines.launch
import java.time.LocalTime

private data class Suggestion(val icon: ImageVector, val title: String, val phrase: String)

private val SUGGESTIONS = listOf(
    Suggestion(Icons.Rounded.Today, "План на сегодня", "Что у меня на сегодня"),
    Suggestion(Icons.Rounded.AccountBalanceWallet, "Записать расход", "Потратила 500 на кафе"),
    Suggestion(Icons.Rounded.Alarm, "Напоминание", "Напомни через час позвонить маме"),
    Suggestion(Icons.Rounded.TaskAlt, "Новая задача", "Добавь задачу купить хлеб на завтра"),
    Suggestion(Icons.Rounded.WbSunny, "Погода", "Какая погода завтра"),
    Suggestion(Icons.Rounded.Insights, "Итоги недели", "Итоги недели"),
)

private fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "Доброе утро"
    in 12..17 -> "Добрый день"
    in 18..22 -> "Добрый вечер"
    else -> "Доброй ночи"
}

/** Главная — как на телефоне: сфера, приветствие, поле ввода, разговор и примеры фраз. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(c: DesktopContainer, onOpenChat: () -> Unit, openSettings: (SettingsSection) -> Unit) {
    val p = palette
    val settings by c.settings.state.collectAsState()
    val messages by remember { c.store.conversations.observeRecent(2) }.collectAsState(emptyList())
    val busy by c.busy.collectAsState()
    val update by c.updates.state.collectAsState()
    val voice by c.voice.state.collectAsState()
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }

    fun send(text: String) {
        val t = text.trim()
        if (t.isEmpty() || busy) return
        input = ""
        onOpenChat()
        scope.launch { c.send(t) }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = NovaSpace.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 820.dp).fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.l)) {
            // Шапка: приветствие, имя и режим работы — как на главной телефона.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(greeting(), style = MaterialTheme.typography.labelMedium)
                    Text(
                        settings.assistantName, style = MaterialTheme.typography.headlineMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                val cfg = remember(settings) { c.aiConfig(settings) }
                val ai = settings.aiEnabled && cfg.isComplete
                ModeChip(if (ai) Icons.Outlined.AutoAwesome else Icons.Outlined.PhoneAndroid, if (ai) cfg.type.title else "На устройстве") {
                    openSettings(SettingsSection.AI)
                }
                Spacer(Modifier.width(NovaSpace.s))
                IconCircle(Icons.Rounded.Tune, "Настройки", { openSettings(SettingsSection.PROFILE) }, size = 36.dp)
            }

            OrbPanel(voice, onTap = { c.voice.toggle() })

            HomeInput(input, { input = it }, ::send, voice, busy, onMic = { c.voice.toggle() })

            if (messages.isNotEmpty()) {
                ConversationTeaser(messages, settings.assistantName, onOpenChat)
            }

            (update as? UpdateChecker.State.Available)?.let { u ->
                UpdateCard(u.version) { openSettings(SettingsSection.ABOUT) }
            }

            Text(
                "Примеры фраз",
                style = MaterialTheme.typography.labelMedium,
                color = p.muted,
                modifier = Modifier.padding(start = NovaSpace.xs, top = NovaSpace.xl, bottom = NovaSpace.s),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(NovaSpace.m), verticalArrangement = Arrangement.spacedBy(NovaSpace.m)) {
                SUGGESTIONS.forEach { s -> SuggestionCard(s) { send(s.phrase) } }
            }
        }
    }
}

@Composable
private fun ModeChip(icon: ImageVector, label: String, onClick: () -> Unit) {
    val p = palette
    Row(
        Modifier.clip(RoundedCornerShape(NovaRadius.field)).background(p.surfaceHigh)
            .border(1.dp, p.outline, RoundedCornerShape(NovaRadius.field))
            .clickable(onClick = onClick).padding(horizontal = NovaSpace.m, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = p.muted, modifier = Modifier.size(16.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = p.text, modifier = Modifier.padding(start = 6.dp), maxLines = 1)
    }
}

/** Сфера главной: нажатие слушает или останавливает, подпись — только когда есть что сказать. */
@Composable
private fun OrbPanel(voice: VoiceController.State, onTap: () -> Unit) {
    val p = palette
    val mode = when (voice) {
        is VoiceController.State.Idle -> OrbMode.IDLE
        is VoiceController.State.Preparing, is VoiceController.State.Listening -> OrbMode.LISTENING
        is VoiceController.State.Thinking -> OrbMode.THINKING
        is VoiceController.State.Speaking -> OrbMode.SPEAKING
        is VoiceController.State.Error -> OrbMode.ERROR
    }
    val level = (voice as? VoiceController.State.Listening)?.level ?: 0f
    Column(Modifier.fillMaxWidth().padding(top = NovaSpace.l, bottom = NovaSpace.m), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.clip(CircleShape).clickable(onClick = onTap)) {
            Orb(176.dp, mode = mode, level = level)
        }
        val status = when (voice) {
            is VoiceController.State.Listening -> voice.partial.ifBlank { "Слушаю… говорите" }
            is VoiceController.State.Thinking -> "«${voice.heard}»"
            is VoiceController.State.Speaking -> "Говорю… Esc — замолчать"
            is VoiceController.State.Preparing -> voice.percent?.let { "Скачиваю распознавание речи… $it%" } ?: "Загружаю распознавание речи…"
            is VoiceController.State.Error -> voice.message
            VoiceController.State.Idle -> ""
        }
        if (status.isNotBlank()) {
            Text(
                status,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = if (voice is VoiceController.State.Error) p.danger else p.text,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = NovaSpace.xl, end = NovaSpace.xl, top = NovaSpace.s),
            )
        }
    }
}

@Composable
private fun HomeInput(value: String, onChange: (String) -> Unit, onSend: (String) -> Unit, voice: VoiceController.State, busy: Boolean, onMic: () -> Unit) {
    val p = palette
    val listening = voice is VoiceController.State.Listening
    val speaking = voice is VoiceController.State.Speaking
    val preparing = voice is VoiceController.State.Preparing
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(NovaRadius.field)).background(p.surface)
            .border(1.dp, if (listening) p.accent else p.outline, RoundedCornerShape(NovaRadius.field))
            .padding(start = NovaSpace.l, end = NovaSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
            if (value.isEmpty()) {
                Text(
                    if (busy) "Нова думает…" else "Спросите или скажите",
                    style = MaterialTheme.typography.bodyLarge, color = p.faint, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value, onChange, textStyle = MaterialTheme.typography.bodyLarge.copy(color = p.text), cursorBrush = SolidColor(p.accent),
                maxLines = 4, modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && e.key == Key.Enter) { onSend(value); true } else false
                },
            )
        }
        IconCircle(
            if (listening || speaking || preparing) Icons.Rounded.Stop else Icons.Rounded.Mic,
            if (listening || speaking || preparing) "Остановить" else "Сказать голосом",
            onMic,
            size = 40.dp,
        )
        val canSend = value.isNotBlank() && !busy
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (canSend) p.accent else p.surfaceHigh).clickable(enabled = canSend) { onSend(value) },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.AutoMirrored.Rounded.Send, "Отправить", tint = if (canSend) p.onAccent else p.faint, modifier = Modifier.size(18.dp)) }
    }
}

/** Две последние реплики и явный вход в разговор — единственный путь в переписку с главной. */
@Composable
private fun ConversationTeaser(messages: List<ai.nova.core.model.ConversationMessage>, name: String, onOpen: () -> Unit) {
    val p = palette
    Text(
        "Разговор", style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.padding(start = NovaSpace.xs, top = NovaSpace.xl, bottom = NovaSpace.s),
    )
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(NovaRadius.card)).background(p.surface)
            .border(1.dp, p.outline, RoundedCornerShape(NovaRadius.card)).clickable(onClick = onOpen).padding(NovaSpace.l),
    ) {
        messages.sortedBy { it.createdAt }.takeLast(2).forEach { m ->
            val mine = m.role == MessageRole.USER
            Row(Modifier.padding(bottom = NovaSpace.xs)) {
                Text(
                    if (mine) "Вы" else name, style = MaterialTheme.typography.labelMedium,
                    color = if (mine) p.muted else p.accent, modifier = Modifier.widthIn(min = 52.dp),
                )
                Text(
                    m.content.replace('\n', ' '), style = MaterialTheme.typography.bodyMedium, color = p.text,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = NovaSpace.s),
                )
            }
        }
        Text(
            "Открыть разговор", style = MaterialTheme.typography.labelLarge, color = p.accent,
            modifier = Modifier.padding(top = NovaSpace.xs),
        )
    }
}

@Composable
private fun UpdateCard(version: String, onClick: () -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth().padding(top = NovaSpace.l).clip(RoundedCornerShape(NovaRadius.card))
            .background(p.accent.copy(alpha = if (p.dark) 0.18f else 0.12f))
            .clickable(onClick = onClick).padding(NovaSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Download, null, tint = p.accent, modifier = Modifier.size(18.dp))
        Column(Modifier.padding(start = NovaSpace.s)) {
            Text("Вышла версия $version", style = MaterialTheme.typography.labelLarge, color = p.text)
            Text("Нажмите, чтобы узнать подробности", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SuggestionCard(s: Suggestion, onClick: () -> Unit) {
    val p = palette
    val src = remember { MutableInteractionSource() }
    val hovered by src.collectIsHoveredAsState()
    Column(
        Modifier.width(232.dp).clip(RoundedCornerShape(NovaRadius.card))
            .background(if (hovered) p.surfaceHigh else p.surface)
            .border(1.dp, if (hovered) p.accent.copy(alpha = 0.5f) else p.outline, RoundedCornerShape(NovaRadius.card))
            .hoverable(src).clickable(onClick = onClick).padding(NovaSpace.l),
    ) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(NovaRadius.small)).background(p.accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(s.icon, null, tint = p.accent, modifier = Modifier.size(18.dp))
        }
        Text(s.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = NovaSpace.m))
        Text("«${s.phrase}»", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
    }
}
