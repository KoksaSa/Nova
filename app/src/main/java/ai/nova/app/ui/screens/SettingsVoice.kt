package ai.nova.app.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.R
import ai.nova.app.settings.SttMode
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.MoreToggle
import ai.nova.app.ui.components.Pills
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.app.voice.AndroidTtsProvider
import ai.nova.app.voice.VoskModelManager
import ai.nova.app.voice.WakeWordService
import kotlinx.coroutines.launch
import ai.nova.app.ui.components.captionStyle

/**
 * «Голос и речь»: сверху — то, что меняют обычно (кто говорит и каким голосом);
 * синтезатор телефона, скорость, распознавание и офлайн-модель — в свёрнутом «Дополнительно».
 */
@Composable
internal fun VoiceSpeechPage(c: AppContainer, onBack: () -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val model by c.voskModels.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resume = rememberResumeTick()
    var advanced by rememberSaveable { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    if (guide) AssistantGuideDialog(s.assistantName) { guide = false }
    val systemMode = s.voiceMode == "system" || (s.voiceMode == "auto" && !c.novaVoiceModels.isReady(c.novaVoiceModels.effective(s.novaVoice)))
    var voices by remember { mutableStateOf<List<AndroidTtsProvider.VoiceOption>?>(null) }
    var engines by remember { mutableStateOf<List<AndroidTtsProvider.EngineOption>>(emptyList()) }
    val overlayAllowed = remember(resume, s.edgeGlow) { Settings.canDrawOverlays(context) }
    val canSleepScreen = remember(resume, s.edgeGlow) {
        ai.nova.app.device.NovaAccessibilityService.isEnabled || c.systemAccess.shizukuGranted()
    }
    // Синтезатор телефона проверяем, только если он сейчас говорит или открыт «Дополнительно».
    LaunchedEffect(s.ttsEngine, resume, advanced, systemMode) {
        if (systemMode || advanced) { voices = null; c.tts.recheck(); engines = c.tts.engines(); voices = c.tts.russianVoices() }
    }
    val ru by c.tts.russianStatus.collectAsStateWithLifecycle()
    val engineLabel by c.tts.engineLabel.collectAsStateWithLifecycle()
    val sample = "Привет! Я ${s.assistantName}. Так звучит мой голос."
    val isAssistant = remember(resume) { isDefaultAssistant(context) }
    val services = remember(resume, advanced) { if (advanced) c.systemStt.services().map { c.systemStt.serviceLabel(it) }.distinct() else emptyList() }
    LaunchedEffect(Unit) { if (c.voskModels.isBundled) c.voskModels.ensureReady() }

    NovaScreen(title = "Голос и речь", onBack = onBack) {
        if (!s.ttsEnabled) item(key = "off") {
            Group(Modifier.padding(top = 4.dp)) {
                SwitchItem("Отвечать голосом", "Сейчас ${s.assistantName} отвечает только текстом", false, icon = Icons.Rounded.RecordVoiceOver) { v ->
                    scope.launch { c.settings.setTts(v) }
                }
            }
        }
        if (s.ttsEnabled) item(key = "barge-in") {
            Group(Modifier.padding(top = 4.dp)) {
                SwitchItem(
                    "Перебивать голосом",
                    "Начните говорить — ${s.assistantName} сразу замолчит и станет слушать. Слово «стоп» работает всегда",
                    s.bargeIn,
                ) { v -> scope.launch { c.settings.setBargeIn(v) } }
            }
            Group(Modifier.padding(top = 12.dp)) {
                // Щелчок микрофона сбивал и разговор, и песню: теперь его можно выключить совсем.
                SwitchItem(
                    "Звук микрофона",
                    if (s.micSound) "Короткий щелчок, когда ${s.assistantName} начинает слушать"
                    else "Тихо: ${s.assistantName} слушает без щелчка",
                    s.micSound, icon = Icons.Rounded.Mic,
                ) { v -> scope.launch { c.settings.setMicSound(v) } }
            }
        }
        item(key = "edge-glow") {
            SectionLabel("Подсветка на блокировке")
            Group {
                SwitchItem(
                    "Подсветка краёв экрана",
                    "Края экрана светятся, пока ${s.assistantName} слушает, думает и отвечает. Только на заблокированном экране; экран на это время включится",
                    s.edgeGlow, icon = Icons.Rounded.LightMode,
                ) { v -> scope.launch { c.settings.setEdgeGlow(v) } }
                if (s.edgeGlow && !overlayAllowed) {
                    GroupDivider(inset = 66.dp)
                    RowItem(
                        title = "Нужно разрешение «Поверх других приложений»",
                        subtitle = "Без него Android не даст показать подсветку на заблокированном экране",
                        trailing = {
                            TextButton(onClick = {
                                context.startActivity(ai.nova.app.device.BackgroundLauncher.overlaySettings(context))
                            }) { Text("Разрешить") }
                        },
                    )
                }
            }
            if (s.edgeGlow && !canSleepScreen) {
                Hint(
                    "После «стоп» экран погаснет только при включённых спецвозможностях Нова или Shizuku — " +
                        "Android не даёт обычному приложению погасить экран. Иначе рамка просто исчезнет.",
                    Modifier.padding(top = 4.dp),
                )
            }
        }
        if (s.ttsEnabled) item(key = "reminder-speech") {
            SectionLabel(stringResource(R.string.speak_reminders_section))
            Group {
                SwitchItem(
                    stringResource(R.string.speak_reminders),
                    stringResource(R.string.speak_reminders_hint),
                    s.speakReminders,
                    icon = Icons.Rounded.NotificationsActive,
                ) { v -> scope.launch { c.settings.setSpeakReminders(v) } }
                GroupDivider(inset = 66.dp)
                SwitchItem(
                    stringResource(R.string.speak_reminders_headphones_only),
                    stringResource(R.string.speak_reminders_headphones_only_hint),
                    s.speakRemindersHeadphonesOnly,
                    enabled = s.speakReminders,
                    icon = Icons.Rounded.Headset,
                ) { v -> scope.launch { c.settings.setSpeakRemindersHeadphonesOnly(v) } }
                GroupDivider(inset = 66.dp)
                SwitchItem(
                    stringResource(R.string.speak_reminders_when_locked),
                    stringResource(R.string.speak_reminders_when_locked_hint),
                    s.speakRemindersWhenLocked,
                    enabled = s.speakReminders,
                    icon = Icons.Rounded.Lock,
                ) { v -> scope.launch { c.settings.setSpeakRemindersWhenLocked(v) } }
            }
        }
        if (s.ttsEnabled) item(key = "nova-voice") { NovaVoiceSection(c) }
        if (s.ttsEnabled) item(key = "style") {
            if (systemMode && (ru == AndroidTtsProvider.RuStatus.NO_RUSSIAN || ru == AndroidTtsProvider.RuStatus.MISSING_DATA)) {
                Surface(
                    onClick = { ai.nova.app.voice.RussianVoiceHelp.act(context, ru, c.tts.activeEngine()) },
                    shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(ai.nova.app.voice.RussianVoiceHelp.title(ru), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                        Text(ai.nova.app.voice.RussianVoiceHelp.hint(ru), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
            SectionLabel("Интонация голоса")
            Group {
                VOICE_STYLES.forEachIndexed { i, st ->
                    if (i > 0) GroupDivider(inset = 52.dp)
                    val selected = kotlin.math.abs(s.speechPitch - st.pitch) < 0.03f && kotlin.math.abs(s.speechRate - st.rate) < 0.03f
                    RadioRow(st.title, st.subtitle, selected) {
                        scope.launch {
                            c.settings.setVoiceStyle(st.pitch, st.rate)
                            if (!systemMode) c.novaVoice.speak(sample, rateOverride = st.rate, pitchOverride = st.pitch)
                            else c.tts.preview(sample, s.voiceName, st.pitch, st.rate)
                        }
                    }
                }
            }
        }
        // Характер — не тембр, но человек ищет его там же, где голос: рядом с «как Нова говорит».
        // Пример произносится сразу при выборе: разницу между характерами слышно, а не только читается.
        item(key = "persona") {
            SectionLabel("Характер Нова")
            Group {
                ai.nova.core.assistant.Persona.entries.forEachIndexed { i, p ->
                    if (i > 0) GroupDivider(inset = 52.dp)
                    RadioRow(p.title, "${p.personality.about()}\n«${p.sample}»", s.persona == p.wire) {
                        scope.launch {
                            c.settings.setPersona(p.wire)
                            c.speech.speak(p.sample)
                        }
                    }
                }
            }
            Hint("Характер меняет и слова, и темп речи: заботливая говорит медленнее, деловая и шутливая — быстрее.")
        }
        item(key = "more") { MoreToggle(advanced, { advanced = !advanced }) }

        if (s.ttsEnabled) item(key = "rate") {
            SectionLabel("Скорость · ${"%.1f".format(s.speechRate)}×   Громкость · ${(s.speechVolume * 100).toInt()}%")
            Group {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Скорость речи", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(value = s.speechRate, onValueChange = { v -> scope.launch { c.settings.setSpeechRate(v) } }, valueRange = 0.5f..2f)
                    Text("Громкость голоса Нова", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(value = s.speechVolume, onValueChange = { v -> scope.launch { c.settings.setSpeechVolume(v) } }, valueRange = 0.1f..1f)
                    TextButton(onClick = { scope.launch { c.speech.speak(sample) } }) { Text("Проверить голос") }
                }
            }
            if (advanced) Group {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Высота голоса", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(value = s.speechPitch, onValueChange = { v -> scope.launch { c.settings.setSpeechPitch(v) } }, valueRange = 0.5f..2f)
                    Hint("Выше 1.0 голос звучит неестественно: модель обучена на обычной высоте.")
                }
            }
        }
        if (advanced && s.ttsEnabled) item(key = "system-voice") {
            SectionLabel("Синтезатор телефона")
            Hint(
                if (engineLabel.isNotBlank()) "$engineLabel · " + (if (ru == AndroidTtsProvider.RuStatus.OK) "русский есть" else "русского нет") +
                    ". Используется, если выбрано «Синтезатор телефона» или голос Нова не скачан."
                else "Используется, если выбрано «Синтезатор телефона» или голос Нова не скачан.",
            )
            if (engines.size > 1) Group {
                val current = s.ttsEngine.ifBlank { c.tts.defaultEngine() }
                engines.forEachIndexed { i, e ->
                    if (i > 0) GroupDivider(inset = 52.dp)
                    RadioRow(e.label, if (e.name == c.tts.defaultEngine()) "Системный по умолчанию" else e.name, current == e.name) {
                        scope.launch { c.settings.setTtsEngine(if (e.name == c.tts.defaultEngine()) "" else e.name) }
                    }
                }
            }
            SectionLabel("Голос синтезатора")
            Group {
                RadioRow("Как в системе", "Голос по умолчанию синтезатора речи", s.voiceName.isBlank()) {
                    scope.launch { c.settings.setVoiceName(""); c.tts.speak(sample) }
                }
                // Голоса с известным родом подбираем под имя ассистента; те, где род не указан, показываем как есть.
                val assistantGender = ai.nova.core.nlp.Gender.ofAssistant(s.assistantName)
                val list = voices?.filter { it.gender == ai.nova.core.nlp.Gender.NEUTRAL || it.gender == assistantGender }
                if (list == null) {
                    GroupDivider(inset = 52.dp)
                    Hint("Загружаю голоса…")
                } else {
                    list.forEach { v ->
                        GroupDivider(inset = 52.dp)
                        RadioRow(v.title, v.subtitle, s.voiceName == v.name) {
                            scope.launch { c.settings.setVoiceName(v.name); c.tts.preview(sample, v.name) }
                        }
                    }
                    if (list.isEmpty()) {
                        GroupDivider(inset = 52.dp)
                        Hint("У этого синтезатора нет голосов под имя «${s.assistantName}». Выберите «Как в системе» или другой синтезатор.")
                    }
                }
            }
            Row(Modifier.padding(horizontal = 8.dp)) {
                // «Скачать голоса» работает только у синтезатора Google.
                if (c.tts.activeEngine() == AndroidTtsProvider.GOOGLE_TTS) TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
                                .setPackage(AndroidTtsProvider.GOOGLE_TTS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }) { Text("Скачать голоса") }
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                }) { Text("Настройки синтезатора") }
            }
        }
        if (advanced) item(key = "stt") {
            SectionLabel("Распознавание речи")
            Group {
                SttMode.entries.forEachIndexed { i, m ->
                    if (i > 0) GroupDivider(inset = 52.dp)
                    RadioRow(m.title, m.hint, s.sttMode == m) { scope.launch { c.settings.setSttMode(m) } }
                }
            }
            Hint(
                if (services.isEmpty()) "Системных сервисов распознавания не найдено — используется офлайн-модель."
                else "Найдено на телефоне: ${services.joinToString()}. Если один не работает, ${s.assistantName} сама переключится на другой или на офлайн-модель.",
            )
            SectionLabel("Пауза до конца фразы")
            Group {
                ai.nova.app.settings.SpeechPause.entries.forEachIndexed { i, p ->
                    if (i > 0) GroupDivider(inset = 52.dp)
                    RadioRow(p.title, p.hint, s.speechPause == p) { scope.launch { c.settings.setSpeechPause(p) } }
                }
            }
            SectionLabel("Офлайн-модель русской речи")
            Group {
                when (val m = model) {
                    VoskModelManager.State.Ready -> RowItem(
                        title = "Установлена", subtitle = if (c.voskModels.isBundled) "Встроена в приложение, работает без интернета" else "Работает без интернета",
                        icon = Icons.Rounded.CheckCircle,
                        trailing = {
                            if (!c.voskModels.isBundled) {
                                TextButton(onClick = { WakeWordService.stop(context); c.voskEngine.release(); c.voskModels.delete(); scope.launch { c.settings.setWakeWord(false) } }) { Text("Удалить") }
                            }
                        },
                    )
                    is VoskModelManager.State.Installing -> ProgressRow("Устанавливаю встроенную модель", m.progress)
                    is VoskModelManager.State.Downloading -> ProgressRow("Скачиваю модель (~45 МБ)", m.progress)
                    VoskModelManager.State.Missing -> RowItem(
                        title = if (c.voskModels.isBundled) "Встроенная модель" else "Не установлена",
                        subtitle = if (c.voskModels.isBundled) "Будет установлена автоматически" else "Нужна для офлайн-распознавания и фонового «${s.assistantName}»",
                        icon = Icons.Rounded.RecordVoiceOver,
                        trailing = { TextButton(onClick = { c.appScope.launch { c.voskModels.download() } }) { Text(if (c.voskModels.isBundled) "Установить" else "Скачать") } },
                    )
                    is VoskModelManager.State.Failed -> RowItem(
                        title = "Не удалось установить", subtitle = m.message, icon = Icons.Rounded.RecordVoiceOver,
                        trailing = { TextButton(onClick = { c.appScope.launch { c.voskModels.download() } }) { Text("Повторить") } },
                    )
                }
            }
            SectionLabel("Ассистент телефона")
            Group {
                RowItem(
                    title = if (isAssistant == true) "${s.assistantName} — ассистент по умолчанию" else "Сделать ассистентом по умолчанию",
                    subtitle = if (isAssistant == true) "Долгое нажатие «Домой» или кнопки питания открывает ${s.assistantName}"
                    else "Откроются настройки: выберите «${s.assistantName}» в пункте «Цифровой ассистент»",
                    icon = Icons.Rounded.TouchApp, chevron = true,
                    onClick = { guide = true },
                )
            }
        }
    }
}

/** Ввод одного значения: имя, город. Пустое значение — сбросить. */
@Composable
internal fun TextDialog(
    title: String,
    initial: String,
    hint: String,
    presets: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaField(value, { value = it.take(40) }, title)
                if (presets.isNotEmpty()) Pills(presets, presets.indexOf(value), { value = presets[it] })
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(value.trim()); onDismiss() }) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

/** Места для напоминаний «когда буду дома»: запомнить текущее место одним нажатием или забыть. */
@Composable
internal fun PlacesDialog(c: AppContainer, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    val places = remember(tick) { c.geo.places() }
    val reminders = remember(tick) { c.geo.reminders() }
    fun save(name: String) {
        status = "Определяю, где вы…"
        scope.launch {
            status = runCatching { c.skillHost.savePlace(name) }.fold(
                onSuccess = { p -> if (p != null) "Запомнила: здесь — $name." else "Не удалось определить место. Включите геолокацию." },
                onFailure = { "Нужен доступ к геолокации." },
            )
            tick++
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        icon = { Icon(Icons.Rounded.Place, contentDescription = null) },
        title = { Text("Места") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Нужны для напоминаний «когда буду дома…» и «когда уйду с работы…». Хранятся только на телефоне.",
                    style = captionStyle(),
                )
                places.forEach { p ->
                    Row {
                        Column(Modifier.weight(1f).padding(top = 12.dp)) {
                            Text(p.name, style = MaterialTheme.typography.bodyLarge)
                            val n = reminders.count { it.place == p.name }
                            if (n > 0) Text("Напоминаний: $n", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { c.geo.removePlace(p.name); tick++ }) { Icon(Icons.Rounded.Delete, contentDescription = "Забыть") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { save("дом") }) { Text("Я сейчас дома") }
                    TextButton(onClick = { save("работа") }) { Text("Я на работе") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                Text("Можно и голосом: «запомни, здесь моя дача».", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}

/** Что именно меняется в ответах — строкой под названием характера. */
internal fun ai.nova.core.assistant.Personality.about(): String = when (id) {
    "business" -> "Коротко и по делу: одно предложение, без шуток и лишних советов"
    "playful" -> "Живо и с юмором: ласковые обращения, но факты и действия точные"
    else -> "Тепло и внимательно: замечает поводы и предлагает помощь по делу"
}
