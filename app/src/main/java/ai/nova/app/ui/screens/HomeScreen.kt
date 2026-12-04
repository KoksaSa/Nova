package ai.nova.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.ui.components.AssistantOrb
import ai.nova.app.ui.components.OrbMode
import ai.nova.app.ui.components.BackupNudgeCard
import ai.nova.app.ui.components.CrashCard
import ai.nova.app.ui.components.LinkText
import ai.nova.app.ui.components.MarkdownText
import ai.nova.app.ui.components.MemoryBadge
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SetupCard
import ai.nova.app.ui.components.SpeakingWave
import ai.nova.app.ui.components.ThinkingPulse
import ai.nova.app.ui.components.UpdateCard
import ai.nova.app.ui.components.bodySecondaryStyle
import ai.nova.app.ui.components.captionStyle
import ai.nova.app.ui.components.groupColor
import ai.nova.app.ui.components.messageText
import ai.nova.app.ui.components.pressScale
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.app.ui.theme.NovaSize
import ai.nova.app.ui.theme.NovaRadius
import ai.nova.app.ui.theme.NovaSpace
import ai.nova.app.ui.theme.amberColor
import ai.nova.app.ui.theme.successColor
import ai.nova.app.voice.VoiceState
import ai.nova.core.assistant.RuFormat
import ai.nova.core.model.MessageRole
import ai.nova.core.nlp.Money
import java.time.LocalTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Примеры команд: нажатие выполняет команду. Порядок меняется при каждом запуске — так человек узнаёт новое. */
private val suggestionPool = listOf(
    "Какая погода?",
    "Что у меня на сегодня?",
    "Напомни через 10 минут выключить плиту",
    "Расход 500 ₽ на продукты",
    "Курс доллара",
    "Включи радио",
    "Таймер на 5 минут",
    "Добавь в покупки молоко и хлеб",
    "Новости",
    "Давай в города",
    "Расскажи сказку",
    "Кто такой Гагарин?",
    "Что ты умеешь?",
    "Сколько будет 15% от 2000",
    "Ближайшая аптека",
    "Где поесть",
    "Включи песню Queen",
    "Сколько заряда",
    "Время в Токио",
    "Сколько дней до нового года",
    "Подбрось монетку",
    "Что ты обо мне знаешь?",
    "Итоги недели",
    "Сколько я потратила в этом месяце",
    "Купи кроссовки до 5000",
    "Что ты помнишь о покупках?",
)

/** Два ряда по десять подсказок: набор каждый раз новый, но ряды всегда полные. */
private val suggestionRows: List<List<String>> by lazy { suggestionPool.shuffled().chunked(10).take(2) }

/** Короткие примеры для пустого чата — списком, а не чипами. */
private val chatSuggestions = listOf("Что ты умеешь?", "Какая погода?", "Что у меня на сегодня?", "Расход 500 ₽ на продукты")

/**
 * Состояние голосового помощника — то, что видит человек.
 *
 * Шесть состояний вместо одного пульсирующего шара: понятно, слушают вас сейчас,
 * распознают сказанное, думают или уже отвечают.
 */
private enum class VoiceStage { IDLE, LISTENING, RECOGNISING, PROCESSING, ANSWERING, ERROR }

private data class VoiceUi(
    val stage: VoiceStage,
    /** Короткое состояние для шапки чата: «Слушаю», «Думаю». */
    val title: String,
    /** Фраза под сферой на главной — она же подсказка, что делать. */
    val status: String,
    val heard: String,
    val level: Float,
) {
    val active get() = stage == VoiceStage.LISTENING || stage == VoiceStage.RECOGNISING ||
        stage == VoiceStage.PROCESSING || stage == VoiceStage.ANSWERING
}

private fun voiceUi(voice: VoiceState, name: String): VoiceUi {
    val stage = when (voice) {
        VoiceState.Idle -> VoiceStage.IDLE
        is VoiceState.Listening -> if (voice.partial.isBlank()) VoiceStage.LISTENING else VoiceStage.RECOGNISING
        is VoiceState.Thinking -> VoiceStage.PROCESSING
        is VoiceState.Speaking -> VoiceStage.ANSWERING
        is VoiceState.Error -> VoiceStage.ERROR
    }
    val title = when (voice) {
        VoiceState.Idle -> "Готов слушать"
        is VoiceState.Listening -> when {
            voice.followUp -> "Слушаю дальше"
            voice.hint != null -> voice.hint
            else -> "Слушаю"
        }
        is VoiceState.Thinking -> "Думаю"
        is VoiceState.Speaking -> "Говорит"
        is VoiceState.Error -> "Не получилось"
    }
    val status = when (voice) {
        VoiceState.Idle -> "Нажмите на сферу или скажите «$name»"
        is VoiceState.Listening -> voice.hint ?: if (voice.followUp) "Слушаю дальше…" else "Слушаю…"
        is VoiceState.Thinking -> "Думаю…"
        is VoiceState.Speaking -> "Говорю — скажите «стоп», чтобы прервать"
        is VoiceState.Error -> voice.message
    }
    val heard = when (voice) {
        is VoiceState.Listening -> voice.partial
        is VoiceState.Thinking -> voice.heard
        else -> ""
    }
    return VoiceUi(stage, title, status, heard, (voice as? VoiceState.Listening)?.level ?: 0f)
}

/**
 * Главная: приветствие, голос, сводка дня и вход в разговор.
 *
 * Порядок сверху вниз отвечает на три вопроса: кто передо мной, что можно сказать,
 * что у меня сегодня. Всё редкое (обновления, подсказки настройки) появляется только по поводу.
 */
@Composable
fun HomeScreen(
    vm: HomeViewModel,
    onMic: () -> Unit,
    openRecords: (Int) -> Unit,
    openPlans: (Int) -> Unit,
    openExpenses: () -> Unit,
    openSettings: (String?) -> Unit,
    openHistory: () -> Unit,
    openChat: (keyboard: Boolean) -> Unit,
) {
    val voice by vm.voice.collectAsStateWithLifecycle()
    val reply by vm.lastReply.collectAsStateWithLifecycle()
    val history by vm.history.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ui = voiceUi(voice, settings.assistantName)
    var setupShown by remember { mutableStateOf(false) }

    // Клавиатура сжимает весь экран, а не только поле ввода: строка с текстом остаётся над ней,
    // а голосовой блок при этом не уезжает под клавиатуру.
    Column(Modifier.fillMaxSize().imePadding()) {
        HomeHeader(
            name = settings.assistantName,
            cloud = vm.cloudActive(),
            online = online,
            useAI = settings.useAI,
            aiLabel = if (vm.aiConfigured()) settings.primaryProvider?.type?.title ?: "AI" else "AI: нет ключа",
            onMode = { openSettings("settings/ai") },
            onHistory = openHistory,
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val viewport = maxHeight
            // Сфера занимает середину экрана и сама подбирает размер под высоту окна, оставляя место
            // подсказкам и разговору: в обычном состоянии прокрутка не нужна, а с предупреждениями — список листается.
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = viewport),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // Предупреждения — только по факту: восстановление базы, микрофон, сбой, обновление.
                RecoveryCard()
                MicAccessCard(onEnable = onMic)
                CrashCard(settings.assistantName)
                BackupNudgeCard(vm.c, settings.assistantName) { openSettings(SettingsPage.BACKUP.route) }
                UpdateCard(vm.c)
                SetupCard(vm.c, settings.assistantName, onVisible = { setupShown = it })

                OrbPanel(
                    ui = ui,
                    compact = setupShown,
                    viewport = viewport,
                    onTap = { if (ui.active) vm.stop() else onMic() },
                    onClearError = { vm.clearError() },
                )
                // Подсказки — два прокручиваемых ряда сразу над разговором: фраз много, а высоту они почти не занимают.
                SuggestionRows { vm.send(it); openChat(false) }
                // Разговор — заметный блок с заголовком и последними репликами: в чат заходят отсюда.
                if (history.isNotEmpty()) {
                    ConversationTeaser(history, settings.assistantName, onOpen = { openChat(false) })
                }
            }
        }
        SummaryStrip(
            summary = summary,
            onExpenses = openExpenses,
            onTasks = { openPlans(0) },
            onReminders = { openPlans(1) },
        )
        if (reply?.awaitingConfirmation == true) {
            ConfirmPrompt(onConfirm = { vm.confirm(it) })
        }
        HomeInputBar(onSend = { vm.send(it); openChat(false) })
    }
}

/** Верхняя строка: приветствие, имя, режим работы и история запросов. */
@Composable
private fun HomeHeader(
    name: String,
    cloud: Boolean,
    online: Boolean,
    useAI: Boolean,
    aiLabel: String,
    onMode: () -> Unit,
    onHistory: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = NovaSpace.screen, end = NovaSpace.s, top = NovaSpace.s, bottom = NovaSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(greeting(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                name,
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val (icon, label) = when {
            !online && (useAI || cloud) -> Icons.Outlined.CloudOff to "Офлайн"
            cloud -> Icons.Outlined.AutoAwesome to "Облако Нова"
            !useAI -> Icons.Outlined.PhoneAndroid to "На устройстве"
            else -> Icons.Outlined.AutoAwesome to aiLabel
        }
        // Нагрузка на память — рядом с режимом работы: видно, почему офлайн-модель отказалась отвечать.
        MemoryBadge(Modifier.padding(end = 6.dp))
        ModeChip(label, icon, onMode)
        IconButton(onClick = onHistory) {
            Icon(Icons.Outlined.History, contentDescription = "История запросов", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Сфера главной — та же, что была: нажатие слушает или останавливает.
 *
 * Подпись показываем только когда есть что сказать (слушаю, думаю, отвечаю, ошибка).
 * В покое экран молчит: подсказок и так хватает в примерах фраз.
 */
@Composable
private fun OrbPanel(
    ui: VoiceUi,
    compact: Boolean,
    viewport: androidx.compose.ui.unit.Dp,
    onTap: () -> Unit,
    onClearError: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val mode = when (ui.stage) {
        VoiceStage.IDLE -> OrbMode.IDLE
        VoiceStage.LISTENING, VoiceStage.RECOGNISING -> OrbMode.LISTENING
        VoiceStage.PROCESSING -> OrbMode.THINKING
        VoiceStage.ANSWERING -> OrbMode.SPEAKING
        VoiceStage.ERROR -> OrbMode.ERROR
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = NovaSpace.s),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.clip(CircleShape)
                .clickable(interactionSource = interaction, indication = null, onClick = onTap)
                .pressScale(interaction)
                .semantics { contentDescription = if (ui.active) "Остановить" else "Слушать" },
        ) {
            // Размер считается от свободной высоты: сфера никогда не выталкивает остальное за экран.
            val full = (viewport * 0.40f).coerceIn(130.dp, 208.dp)
            AssistantOrb(mode, ui.level, size = if (compact) (full * 0.66f).coerceAtLeast(112.dp) else full)
        }
        if (ui.stage != VoiceStage.IDLE) {
            Text(
                ui.status,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = if (ui.stage == VoiceStage.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = NovaSpace.xl, end = NovaSpace.xl, top = NovaSpace.s)
                    .clickable(enabled = ui.stage == VoiceStage.ERROR, onClick = onClearError),
            )
        }
        AnimatedVisibility(ui.heard.isNotBlank()) {
            Text(
                ui.heard,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = NovaSpace.xl, vertical = NovaSpace.xs),
            )
        }
    }
}

/** Примеры фраз: одно касание — и команда выполнена. Работают и без голоса. */
@Composable
private fun SuggestionRows(onSend: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = NovaSpace.m),
        verticalArrangement = Arrangement.spacedBy(NovaSpace.s),
    ) {
        suggestionRows.forEach { row ->
            LazyRow(
                contentPadding = PaddingValues(horizontal = NovaSpace.screen),
                horizontalArrangement = Arrangement.spacedBy(NovaSpace.s),
            ) {
                items(row) { s -> Suggestion(s) { onSend(s) } }
            }
        }
    }
}

/**
 * Сводка дня одной строкой: деньги, задачи, напоминания.
 *
 * Отдельного заголовка «Сегодня» больше нет, а без данных строки нет совсем — на экране
 * и без неё хватает подсказок.
 */
@Composable
private fun SummaryStrip(
    summary: HomeSummary,
    onExpenses: () -> Unit,
    onTasks: () -> Unit,
    onReminders: () -> Unit,
) {
    val parts = buildList {
        if (summary.todayExpensesMinor > 0) add(SummaryPart(Money.format(summary.todayExpensesMinor, "RUB"), onExpenses, accent = true))
        if (summary.activeTasks > 0) add(SummaryPart(RuFormat.count(summary.activeTasks, "задача", "задачи", "задач"), onTasks))
        if (summary.overdueTasks > 0) add(SummaryPart("просрочено ${summary.overdueTasks}", onTasks, warn = true))
        if (summary.activeReminders > 0) add(SummaryPart(RuFormat.count(summary.activeReminders, "напоминание", "напоминания", "напоминаний"), onReminders))
    }
    if (parts.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = NovaSpace.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        parts.forEachIndexed { i, part ->
            if (i > 0) Text("·", style = bodySecondaryStyle(), modifier = Modifier.padding(horizontal = NovaSpace.s))
            Text(
                part.text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = when {
                    part.warn -> MaterialTheme.colorScheme.error
                    part.accent -> amberColor()
                    else -> MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.clickable(onClick = part.action).heightIn(min = 36.dp).padding(vertical = NovaSpace.s),
            )
        }
    }
}

private data class SummaryPart(val text: String, val action: () -> Unit, val warn: Boolean = false, val accent: Boolean = false)

/**
 * Разговор: заголовок, две последние реплики и явный вход в чат.
 *
 * Это единственный путь в переписку с главной, поэтому блок заметный, а не строкой-подсказкой.
 */
@Composable
private fun ConversationTeaser(history: List<ai.nova.core.model.ConversationMessage>, name: String, onOpen: () -> Unit) {
    Text(
        "Разговор",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(start = NovaSpace.screen, end = NovaSpace.screen, top = NovaSpace.m, bottom = NovaSpace.s),
    )
    Surface(
        shape = RoundedCornerShape(NovaRadius.card),
        color = groupColor(),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen).clickable(onClick = onOpen),
    ) {
        Column(Modifier.padding(NovaSpace.l)) {
            history.takeLast(2).forEach { m ->
                val mine = m.role == MessageRole.USER
                Row(Modifier.padding(bottom = NovaSpace.xs)) {
                    Text(
                        if (mine) "Вы" else name,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (mine) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.widthIn(min = 44.dp),
                    )
                    Text(
                        messageText(m.content),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = NovaSpace.s),
                    )
                }
            }
            Text(
                "Открыть разговор",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = NovaSpace.xs),
            )
        }
    }
}

/** Подтверждение действия до его выполнения: без него Нова не удаляет и не отправляет. */
@Composable
private fun ConfirmPrompt(onConfirm: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.s),
        horizontalArrangement = Arrangement.spacedBy(NovaSpace.s),
    ) {
        PrimaryButton("Да, подтверждаю", { onConfirm(true) }, Modifier.weight(1f))
        SecondaryButton("Отмена", { onConfirm(false) }, Modifier.weight(1f))
    }
}

/** Поле ввода на главной: текст можно отправить сразу, микрофон — один, в голосовом блоке. */
@Composable
private fun HomeInputBar(onSend: (String) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    Row(
        Modifier.fillMaxWidth()
            .padding(start = NovaSpace.screen, end = NovaSpace.screen, top = NovaSpace.s, bottom = NovaSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = NovaSize.field)
                .clip(RoundedCornerShape(NovaRadius.field))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = NovaSpace.l, end = NovaSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (input.isEmpty()) {
                    Text(
                        "Спросите или скажите",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = {
                        if (input.isNotBlank()) { onSend(input.trim()); input = "" }
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            // Одна и та же кнопка: пусто — приглушена, есть текст — отправляет.
            // Историю и чат открывает значок в шапке, второй такой же здесь только путал.
            IconButton(onClick = { if (input.isNotBlank()) { onSend(input.trim()); input = "" } }, enabled = input.isNotBlank()) {
                Icon(
                    Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Отправить",
                    tint = if (input.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
        }
    }
}

/** Чат на весь экран: вся переписка, подтверждения, ввод текстом и голосом. */
@Composable
fun ChatScreen(vm: HomeViewModel, onMic: () -> Unit, onBack: () -> Unit, keyboard: Boolean, onOpenRecord: (ai.nova.core.model.RecordType) -> Unit = {}) {
    val voice by vm.voice.collectAsStateWithLifecycle()
    val reply by vm.lastReply.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val history by vm.fullHistory.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ui = voiceUi(voice, settings.assistantName)
    var input by rememberSaveable { mutableStateOf("") }
    // Ярлык с значка («Расход», «Задача», «Заметка») подставляет начало фразы.
    LaunchedEffect(Unit) { vm.c.quickDraft.value?.let { input = it; vm.c.quickDraft.value = null } }
    val listState = rememberLazyListState()
    val zone = remember { java.time.ZoneId.systemDefault() }
    // Разговоры по дням: над каждым днём — «Сегодня», «Вчера» или дата.
    val byDay = remember(history) { history.groupBy { it.createdAt.atZone(zone).toLocalDate() } }
    val lastId = remember(history) { history.lastOrNull()?.id }
    // Последний ответ всегда внизу: список вырос, поднялась клавиатура, начали печатать.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.totalItemsCount to listState.layoutInfo.viewportSize.height }
            .collectLatest { (count, _) -> if (count > 0) listState.scrollToItem(count - 1) }
    }
    // Ответ печатается на глазах: держим низ списка, пока человек сам не отлистал вверх.
    LaunchedEffect(draft) {
        if (draft.isBlank()) return@LaunchedEffect
        val info = listState.layoutInfo
        val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: return@LaunchedEffect
        if (lastVisible >= info.totalItemsCount - 1 && info.totalItemsCount > 0) {
            listState.scrollToItem(info.totalItemsCount - 1)
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        ChatHeader(settings.assistantName, ui, onBack)
        HorizontalDivider(thickness = 0.6.dp, color = MaterialTheme.colorScheme.outlineVariant)
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(top = NovaSpace.m, bottom = NovaSpace.s),
        ) {
            if (history.isEmpty()) {
                item(key = "empty") { ChatEmpty(settings.assistantName) { vm.send(it) } }
            }
            byDay.forEach { (day, messages) ->
                item(key = "day-$day") { DayHeader(day) }
                items(messages, key = { it.id }) { m ->
                    val z = m.createdAt.atZone(zone)
                    val time = remember(m.id) { "%02d:%02d".format(z.hour, z.minute) }
                    // Волна — только под тем ответом, который Нова произносит прямо сейчас.
                    val reading = ui.stage == VoiceStage.ANSWERING && m.id == lastId && m.role != MessageRole.USER
                    MessageBubble(m.content, m.role == MessageRole.USER, time, fresh = m.id == lastId, reading = reading)
                }
            }
            // Готовый ответ уже в истории — живой пузырь убираем сразу, иначе текст виден дважды
            // и копия пропадает только через мгновение, когда очистится черновик.
            val answered = history.lastOrNull()?.role == MessageRole.ASSISTANT
            // Пока модель молчит — точки: ответ ещё ищется и готовится.
            if (ui.stage == VoiceStage.PROCESSING && draft.isBlank() && !answered) {
                item(key = "thinking") { ThinkingBubble() }
            }
            if (!answered && draft.isNotBlank() &&
                (ui.stage == VoiceStage.PROCESSING || ui.stage == VoiceStage.ANSWERING)
            ) {
                item(key = "live-answer") { LiveAnswerBubble(draft, reading = ui.stage == VoiceStage.ANSWERING) }
            }
            reply?.let { r ->
                val created = r.outcomes.mapNotNull { it.record }.firstOrNull()
                if (r.awaitingConfirmation || r.provider != null || (r.offline && settings.useAI) || created != null) {
                    item(key = "reply-meta") {
                        ReplyMeta(r, settings.useAI, onConfirm = { vm.confirm(it) }, onOpenRecord = onOpenRecord)
                    }
                }
            }
        }
        AnimatedVisibility(ui.heard.isNotBlank()) {
            Text(
                ui.heard,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.xl, vertical = NovaSpace.s),
            )
        }
        ChatInputBar(
            value = input,
            onChange = { input = it },
            active = ui.active,
            autoFocus = keyboard,
            onSend = { if (input.isNotBlank()) { vm.send(input.trim()); input = "" } },
            onMic = { if (ui.active) vm.stop() else onMic() },
        )
    }
}

/** Шапка чата: имя, живой статус и возврат. */
@Composable
private fun ChatHeader(name: String, ui: VoiceUi, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = NovaSpace.xs, end = NovaSpace.l, top = NovaSpace.s, bottom = NovaSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад") }
        val dot = when (ui.stage) {
            VoiceStage.ERROR -> MaterialTheme.colorScheme.error
            VoiceStage.LISTENING, VoiceStage.RECOGNISING, VoiceStage.PROCESSING, VoiceStage.ANSWERING -> amberColor()
            VoiceStage.IDLE -> successColor()
        }
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            // Индикатор говорит сам за себя: вращение — ищет ответ, волна — читает вслух.
            when (ui.stage) {
                VoiceStage.PROCESSING -> ThinkingPulse(color = amberColor(), size = 14.dp)
                VoiceStage.ANSWERING -> SpeakingWave(color = amberColor(), bars = 4, height = 12.dp)
                else -> Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            }
        }
        Column(Modifier.weight(1f).padding(start = NovaSpace.m)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // Слова «Думаю» и «Говорю» не пишем: процесс и так виден по индикатору слева.
            val note = when (ui.stage) {
                VoiceStage.IDLE -> "На связи"
                VoiceStage.LISTENING, VoiceStage.RECOGNISING -> ui.title
                VoiceStage.ERROR -> ui.title
                VoiceStage.PROCESSING, VoiceStage.ANSWERING -> ""
            }
            if (note.isNotBlank()) {
                Text(
                    note,
                    style = captionStyle(),
                    color = if (ui.stage == VoiceStage.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Пустой чат: вместо тишины — готовые фразы. */
@Composable
private fun ChatEmpty(name: String, onSend: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = NovaSpace.xl, vertical = NovaSpace.l)) {
        Text("Разговор с $name", style = MaterialTheme.typography.titleLarge)
        Text(
            "Напишите или скажите, что нужно сделать: «расход 500 ₽ на продукты», «что у меня завтра», «включи радио».",
            style = bodySecondaryStyle(),
            modifier = Modifier.padding(top = NovaSpace.s),
        )
        Column(Modifier.padding(top = NovaSpace.l), verticalArrangement = Arrangement.spacedBy(NovaSpace.s)) {
            chatSuggestions.forEach { s -> Suggestion(s, Modifier.fillMaxWidth()) { onSend(s) } }
        }
    }
}

/** Служебная строка под ответом: что записано, где ответ, можно ли открыть раздел. */
@Composable
private fun ReplyMeta(
    r: ai.nova.core.assistant.AssistantReply,
    useAI: Boolean,
    onConfirm: (Boolean) -> Unit,
    onOpenRecord: (ai.nova.core.model.RecordType) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = NovaSpace.xl, vertical = NovaSpace.s)) {
        if (r.awaitingConfirmation) {
            Row(horizontalArrangement = Arrangement.spacedBy(NovaSpace.s)) {
                PrimaryButton("Да, подтверждаю", { onConfirm(true) })
                SecondaryButton("Отмена", { onConfirm(false) })
            }
        }
        val ok = r.provider != null
        val meta = when {
            r.offline && useAI -> "AI не ответил${r.aiError?.let { " ($it)" } ?: ""} — выполнено на устройстве. Подробности: Настройки → AI"
            ok -> "Ответ: ${r.provider}"
            else -> null
        }
        val created = r.outcomes.mapNotNull { it.record }.firstOrNull()
        if (created != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = NovaSpace.s)) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = successColor(), modifier = Modifier.size(16.dp))
                Text(
                    "Сохранено · ${created.type.titleRu}",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 6.dp).weight(1f),
                )
                TextButton(onClick = { onOpenRecord(created.type) }) { Text("Открыть", style = MaterialTheme.typography.labelLarge) }
            }
        }
        meta?.let { text ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = NovaSpace.xs)) {
                Icon(
                    if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = if (ok) successColor() else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(14.dp),
                )
                Text(text, style = captionStyle(), modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

private fun greeting(): String = when (LocalTime.now().hour) {
    in 5..11 -> "Доброе утро"
    in 12..16 -> "Добрый день"
    in 17..22 -> "Добрый вечер"
    else -> "Доброй ночи"
}

/** Данные вернули из отложенной копии: говорим об этом прямо, а не молчим. */
@Composable
private fun RecoveryCard() {
    val stamp by ai.nova.app.data.DatabaseFactory.recovered.collectAsStateWithLifecycle()
    var hidden by remember { mutableStateOf(false) }
    val at = stamp ?: return
    if (hidden) return
    // «18 ноября, 15:19» — дата по-русски, чтобы не было «18 ноябрь».
    val when_ = remember(at) {
        val zone = java.time.ZoneId.systemDefault()
        val time = java.time.Instant.ofEpochMilli(at.toLong()).atZone(zone)
        RuFormat.dateFull(time.toLocalDate(), java.time.LocalDate.now(zone)).replaceFirstChar { it.uppercase() } +
            ", " + RuFormat.time(time.toLocalTime())
    }
    Surface(
        shape = RoundedCornerShape(NovaRadius.card),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
    ) {
        Column(Modifier.padding(start = NovaSpace.l, end = NovaSpace.s, top = NovaSpace.m, bottom = NovaSpace.xs)) {
            Text("Записи восстановлены", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                "После обновления база не открылась, поэтому Нова вернула данные из копии от $when_.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(top = 2.dp, end = NovaSpace.s),
            )
            TextButton(onClick = { hidden = true }) { Text("Хорошо") }
        }
    }
}

/** Разрешение на микрофон не выдано (например, после переустановки) — предлагаем включить, текст работает всегда. */
@Composable
private fun MicAccessCard(onEnable: () -> Unit) {
    val context = LocalContext.current
    val resume = rememberResumeTick()
    val granted = remember(resume) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    if (granted) return
    Surface(
        shape = RoundedCornerShape(NovaRadius.card),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
    ) {
        Column(Modifier.padding(start = NovaSpace.l, end = NovaSpace.s, top = NovaSpace.m, bottom = NovaSpace.xs)) {
            Text("Микрофон выключен", style = MaterialTheme.typography.titleSmall)
            Text(
                "Разрешение на микрофон не выдано, поэтому голосом Нова не услышит. Написать текстом можно в любой момент.",
                style = captionStyle(),
                modifier = Modifier.padding(top = 2.dp, end = NovaSpace.s),
            )
            TextButton(onClick = onEnable) { Text("Включить микрофон") }
        }
    }
}

/** Индикатор режима работы: «На устройстве», «Облако Нова» — тонкая обводка, без заливки. */
@Composable
private fun ModeChip(text: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).clickable(onClick = onClick)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 124.dp),
        )
    }
}

/** Готовая фраза: нажатие выполняет команду. */
@Composable
private fun Suggestion(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(NovaRadius.pill),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        interactionSource = interaction,
        modifier = modifier.pressScale(interaction),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = NovaSpace.l, vertical = 10.dp).widthIn(max = 260.dp),
        )
    }
}

/** Подпись дня над сообщениями: «Сегодня», «Вчера», «Пятница, 12 сентября». */
@Composable
private fun DayHeader(day: java.time.LocalDate) {
    val today = java.time.LocalDate.now()
    val ru = java.util.Locale("ru")
    val text = when (day) {
        today -> "Сегодня"
        today.minusDays(1) -> "Вчера"
        else -> {
            val pattern = if (day.year == today.year) "EEEE, d MMMM" else "d MMMM yyyy"
            java.time.format.DateTimeFormatter.ofPattern(pattern, ru).format(day).replaceFirstChar { it.uppercase() }
        }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = NovaSpace.m), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Сообщение: свой ответ справа с заливкой, ответ Новы слева на карточке.
 * Ответ Новы разбирается как Markdown, поэтому списки и ссылки приходят читаемыми.
 */
@Composable
private fun MessageBubble(text: String, mine: Boolean, time: String?, fresh: Boolean = false, reading: Boolean = false) {
    // Появление — только прозрачностью и сдвигом: AnimatedVisibility начинает элемент с нулевой высоты,
    // и LazyColumn теряет высоту всего разговора — список не прокручивается к последнему сообщению.
    val appear = remember { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(Unit) { if (appear.value < 1f) appear.animateTo(1f, tween(200)) }
    Box(Modifier.graphicsLayer { alpha = appear.value; translationY = (1f - appear.value) * 24f }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        ) {
            if (mine) {
                LinkText(
                    text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.widthIn(max = 300.dp)
                        .clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, 6.dp, NovaRadius.bubble))
                        .background(MaterialTheme.colorScheme.primary)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                )
            } else {
                // Карточки товаров лежат в истории служебными строками: показываем их отдельно, а из текста убираем.
                val decoded = remember(text) { ai.nova.core.shopping.ShoppingCards.decode(text) }
                Column(horizontalAlignment = Alignment.Start) {
                    MarkdownText(
                        decoded.text,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.widthIn(max = 320.dp)
                            .clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp))
                            .background(groupColor())
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                    if (decoded.products.isNotEmpty()) ProductCards(decoded.products)
                }
            }
            time?.let {
                Text(it, style = captionStyle(), modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
            }
            // Говорит вслух: волна под ответом — единственный признак, слова «говорю» не нужны.
            if (reading) {
                SpeakingWave(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    height = 12.dp,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/**
 * Найденные товары под ответом: номер, название, цена, оценка и площадка.
 * Номер нужен для голоса: «положи второй в корзину». Касание открывает карточку товара.
 */
@Composable
private fun ProductCards(products: List<ai.nova.core.shopping.ShoppingProduct>) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Column(Modifier.padding(top = NovaSpace.s).widthIn(max = 320.dp)) {
        products.forEachIndexed { index, product ->
            Row(
                Modifier.fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(NovaRadius.card))
                    .clickable { runCatching { uri.openUri(product.url) } }
                    .padding(horizontal = NovaSpace.m, vertical = NovaSpace.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${index + 1}",
                    style = captionStyle(),
                    modifier = Modifier.width(20.dp),
                )
                ai.nova.app.ui.components.ProductThumb(
                    url = product.imageUrl,
                    contentDescription = product.title,
                )
                Spacer(Modifier.width(NovaSpace.s))
                Column(Modifier.weight(1f)) {
                    Text(
                        product.title,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(product.priceLabel, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        product.ratingLabel?.let {
                            Text("  $it", style = captionStyle(), maxLines = 1)
                        }
                    }
                }
                Text(product.marketplace.title, style = captionStyle(), maxLines = 1)
            }
        }
    }
}

/**
 * Ответ печатается на глазах, как набранный: текст растёт в пузыре, а волна рядом означает,
 * что Нова его уже читает вслух. Так видно и работу, и речь — без слов «думаю» и «говорю».
 */
@Composable
private fun LiveAnswerBubble(text: String, reading: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
        horizontalArrangement = Arrangement.Start,
    ) {
        Column(horizontalAlignment = Alignment.Start) {
            MarkdownText(
                text,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.widthIn(max = 320.dp)
                    .clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp))
                    .background(groupColor())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
            if (reading) {
                SpeakingWave(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    height = 12.dp,
                    modifier = Modifier.padding(start = 14.dp, top = 4.dp),
                )
            }
        }
    }
}

/**
 * Нова думает: ответ ещё считается, текста нет — в пузыре идут круги, без слов.
 * Волна здесь врала: она означала «говорит», хотя человек слышал тишину.
 */
@Composable
private fun ThinkingBubble() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
        horizontalArrangement = Arrangement.Start,
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(NovaRadius.bubble, NovaRadius.bubble, NovaRadius.bubble, 6.dp))
                .background(groupColor())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThinkingPulse(color = MaterialTheme.colorScheme.onSurfaceVariant, size = 16.dp)
        }
    }
}

@Composable
private fun ChatInputBar(
    value: String,
    onChange: (String) -> Unit,
    active: Boolean,
    autoFocus: Boolean = false,
    onSend: () -> Unit,
    onMic: () -> Unit,
) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            delay(250) // окно чата ещё выезжает
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen).padding(top = NovaSpace.xs, bottom = NovaSpace.m),
        verticalAlignment = Alignment.Bottom,
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = NovaSize.field)
                .clip(RoundedCornerShape(24.dp))
                .background(groupColor())
                .padding(start = NovaSpace.l, end = NovaSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (value.isEmpty()) {
                    Text("Сообщение Нове", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            if (value.isNotBlank()) {
                IconButton(onClick = onSend) { Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Отправить", tint = MaterialTheme.colorScheme.primary) }
            }
        }
        Spacer(Modifier.width(NovaSpace.s))
        RoundButton(if (active) Icons.Rounded.Stop else Icons.Rounded.Mic, if (active) "Остановить" else "Говорить", onMic)
    }
}

@Composable
private fun RoundButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val stop = icon == Icons.Rounded.Stop
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (stop) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (stop) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        interactionSource = interaction,
        modifier = Modifier.size(52.dp).pressScale(interaction),
    ) {
        // Микрофон ↔ стоп — плавная смена значка.
        Crossfade(targetState = icon, label = "mic", modifier = Modifier.fillMaxSize()) { i ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(i, contentDescription = description, modifier = Modifier.size(24.dp))
            }
        }
    }
}
