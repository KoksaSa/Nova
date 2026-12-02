package ai.nova.app.ui.components

import android.Manifest
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.ui.screens.AssistantGuideDialog
import ai.nova.app.ui.screens.isBatteryExempt
import ai.nova.app.ui.screens.isDefaultAssistant
import ai.nova.app.ui.screens.requestBatteryExemption
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ai.nova.app.ui.components.captionStyle

private class SetupStep(
    val id: String,
    val icon: ImageVector,
    val title: String,
    /** Что нажать в системном окне — с учётом производителя телефона. */
    val hint: String,
    /** Необязательный шаг: нужен только для отдельных функций, его можно пройти позже. */
    val optional: Boolean = false,
    val action: () -> Unit,
)

/**
 * «Настройте Нова»: чего не хватает для полной работы. Кнопка «Настроить всё» проходит шаги сама:
 * открывает системный экран, а когда человек возвращается — сразу следующий. Если запущен Shizuku,
 * большую часть Нова включает сама, без экранов.
 */
@Composable
fun SetupCard(c: AppContainer, name: String, onVisible: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("nova_ui", Context.MODE_PRIVATE) }
    var dismissed by remember { mutableStateOf(prefs.getBoolean("setup_dismissed", false)) }
    val tick = rememberResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    var guide by remember { mutableStateOf(false) }
    var auto by rememberSaveable { mutableStateOf(false) }
    var attemptedCsv by rememberSaveable { mutableStateOf("") }
    val attempted = attemptedCsv.split(',').filter { it.isNotEmpty() }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
    val basePerms = remember(tick, refresh) {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.all { granted(it) }
    }
    val assistant = remember(tick, guide) { isDefaultAssistant(context) != false }
    val battery = remember(tick) { isBatteryExempt(context) }
    val exact = remember(tick) { Build.VERSION.SDK_INT !in 31..32 || c.reminderScheduler.canScheduleExact() }

    // Одним окном — только главное: микрофон и уведомления. Контакты, календарь, геолокацию Нова спросит, когда понадобятся.
    val permsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val allPerms = remember {
        buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()
    }

    val oem = remember { OemHints.current() }
    // Шаги производителя (автозапуск Xiaomi/Huawei/Oppo) нельзя проверить — отмечаем пройденными после посещения.
    var oemDone by remember { mutableStateOf(prefs.getBoolean("oem_autostart_done", false)) }
    val baseTodo = listOfNotNull(
        if (!basePerms) SetupStep("perms", Icons.Rounded.Mic, "Микрофон и уведомления",
            "В окне «Разрешить?» нажимайте «Разрешить» или «При использовании приложения».") { permsLauncher.launch(allPerms) } else null,
        if (!assistant) SetupStep("assistant", Icons.Rounded.TouchApp, "Сделать $name ассистентом",
            "Чтобы вызывать $name долгим нажатием кнопки «Домой» или жестом.", optional = true) { guide = true } else null,
        // «Поверх приложений» и спецвозможности — в «Настройки → Безопасность и разрешения»: нужны не всем.
        if (!battery) SetupStep("battery", Icons.Rounded.BatteryChargingFull, "Не усыплять ради батареи", oem.battery, optional = !oem.strict) { requestBatteryExemption(context) } else null,
        if (!exact) SetupStep("exact", Icons.Rounded.Alarm, "Точные напоминания",
            "Включите переключатель «Разрешить» напротив $name.") {
            runCatching {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:${context.packageName}")))
            }
        } else null,
        if (oem.autostart != null && !oemDone) SetupStep("autostart", Icons.Rounded.BatteryChargingFull, "Автозапуск (${oem.brand})", oem.autostart, optional = !oem.strict) {
            oemDone = true
            prefs.edit().putBoolean("oem_autostart_done", true).apply()
            OemHints.openAutostart(context)
        } else null,
    )
    // Русский голос: синтезатор телефона не всегда говорит по-русски (Vivo, Huawei, Xiaomi…) —
    // тогда предлагаем встроенный «Голос Нова». Пока он не скачан, Нова отвечает только текстом.
    val settingsNow = c.settings.settings.collectAsStateWithLifecycle().value
    val ttsOn = settingsNow.ttsEnabled
    var needsVoice by remember { mutableStateOf(false) }
    // Качаем голос под род имени: для «Новы» — женский, даже если в настройках ещё значение по умолчанию.
    val voiceToGet = c.novaVoiceModels.forDownload(settingsNow.novaVoice, ai.nova.core.nlp.Gender.ofAssistant(name))
    val voiceState by c.novaVoiceModels.state(voiceToGet).collectAsStateWithLifecycle()
    LaunchedEffect(tick, ttsOn, settingsNow.voiceMode, voiceState) {
        // Голос Нова нужен и тому, кто им уже пользовался: убранный любительский голос заменяем официальным.
        val lostVoice = c.novaVoiceModels.hasRetiredFiles() && !c.novaVoiceModels.anyReady()
        needsVoice = ttsOn && (lostVoice || runCatching { c.speech.needsNovaVoice() }.getOrDefault(false))
    }
    val voiceStep = if (needsVoice) {
        val progress = when (val st = voiceState) {
            is ai.nova.app.voice.NovaVoiceModels.State.Downloading -> " — ${(st.progress * 100).toInt()}%"
            ai.nova.app.voice.NovaVoiceModels.State.Installing -> " — устанавливаю"
            is ai.nova.app.voice.NovaVoiceModels.State.Failed -> " — не получилось (${st.message}), нажмите ещё раз"
            else -> ""
        }
        SetupStep(
            "voice", Icons.Rounded.VolumeUp, "Скачать голос $name (~67 МБ)$progress",
            "Синтезатор речи этого телефона не говорит по-русски как надо. Встроенный голос скачается один раз и будет работать без интернета.",
        ) {
            scope.launch {
                if (c.novaVoiceModels.download(voiceToGet)) {
                    if (voiceToGet != settingsNow.novaVoice) c.settings.setNovaVoice(voiceToGet)
                    if (settingsNow.voiceMode == "system") c.settings.setVoiceMode("auto")
                    c.novaVoiceModels.pruneRetired()
                    needsVoice = false
                    c.novaVoice.speak("Привет! Я $name. Теперь я говорю по-русски.")
                }
            }
        }
    } else null
    val todo = listOfNotNull(voiceStep) + baseTodo
    val required = todo.filter { !it.optional }
    val optional = todo.filter { it.optional }
    var showOptional by rememberSaveable { mutableStateOf(false) }

    // Мастер: после возврата из системного экрана сразу открывает следующий шаг.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(auto, tick, refresh, guide, busy, todo.size, attemptedCsv, showOptional) {
        if (!auto || guide || busy) return@LaunchedEffect
        delay(900) // системный экран успевает открыться — тогда Нова уже не на экране и ждёт возврата
        // Пока открыт системный экран или окно разрешения — ждём возвращения человека в Нова.
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@LaunchedEffect
        val next = (if (showOptional) todo else required).firstOrNull { it.id !in attempted }
        if (next == null) {
            auto = false
            Toast.makeText(context, if (todo.isEmpty()) "$name настроена полностью" else if (required.isEmpty()) "Главное настроено. Дополнительные шаги — по желанию" else "Готово. Оставшиеся шаги можно пройти позже", Toast.LENGTH_SHORT).show()
            return@LaunchedEffect
        }
        attemptedCsv = (attempted + next.id).joinToString(",")
        next.action()
    }

    fun startAuto() {
        attemptedCsv = ""
        // Shizuku уже запущен — ассистент, спецвозможности и «поверх приложений» включаются без экранов.
        if (c.systemAccess.shizukuRunning()) {
            busy = true
            scope.launch {
                runCatching { c.systemAccess.setupWithShizuku() }
                refresh++
                busy = false
                auto = true
            }
        } else {
            auto = true
        }
    }

    if (guide) AssistantGuideDialog(name) { guide = false }
    // Карточка видна, только пока не хватает главного; дополнительные шаги — в настройках.
    val visible = !dismissed && required.isNotEmpty()
    LaunchedEffect(visible) { onVisible(visible) }
    AnimatedVisibility(visible, exit = shrinkVertically() + fadeOut()) {
        Surface(shape = MaterialTheme.shapes.large, color = groupColor(), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Column(Modifier.padding(vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (required.size == 1) "Остался один шаг" else "Настройте $name", style = MaterialTheme.typography.titleSmall)
                        Text(
                            when {
                                auto || busy -> "Настраиваю — после каждого экрана просто вернитесь назад"
                                required.isEmpty() -> "Главное готово. Остальное — по желанию"
                                else -> "Открою системные экраны по очереди: " + required.take(3)
                                    .joinToString(", ") { it.title.lowercase() } +
                                    if (required.size > 3) " и ещё ${required.size - 3}" else ""
                            },
                            style = captionStyle(),
                        )
                    }
                    IconButton(onClick = { dismissed = true; auto = false; prefs.edit().putBoolean("setup_dismissed", true).apply() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Скрыть", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                PrimaryButton(
                    // Не «Настроить всё», а понятно: какие именно шаги и что произойдёт.
                    if (busy) "Включаю через Shizuku…" else if (auto) "Продолжить по шагам" else "Пройти по шагам",
                    { if (auto) { attemptedCsv = ""; refresh++ } else startAuto() },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    enabled = !busy,
                )
                required.forEach { step ->
                    RowItem(title = step.title, subtitle = step.hint, icon = step.icon, chevron = true, maxSubtitleLines = 3, onClick = step.action)
                }
                if (optional.isNotEmpty()) {
                    RowItem(
                        title = if (showOptional) "Скрыть дополнительные" else "Дополнительно (${optional.size})",
                        subtitle = if (showOptional) null else "Ассистент по кнопке, работа в фоне — по желанию",
                        onClick = { showOptional = !showOptional },
                    )
                    if (showOptional) optional.forEach { step ->
                        RowItem(title = step.title, subtitle = step.hint, icon = step.icon, chevron = true, maxSubtitleLines = 3, onClick = step.action)
                    }
                }
            }
        }
    }
}
