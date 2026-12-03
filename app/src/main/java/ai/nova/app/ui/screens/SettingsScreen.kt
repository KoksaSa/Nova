package ai.nova.app.ui.screens

import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.luminance
import ai.nova.app.settings.AccentColor
import androidx.compose.material3.Surface
import androidx.compose.foundation.verticalScroll
import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.LocationCity
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.BuildConfig
import ai.nova.app.device.BackgroundLauncher
import ai.nova.app.security.KeystoreSecretStore
import ai.nova.app.settings.SttMode
import ai.nova.app.settings.ThemeMode
import ai.nova.app.ui.components.ConfirmDialog
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.MoreToggle
import ai.nova.app.ui.components.Pill
import ai.nova.app.ui.components.Pills
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.PromptDialog
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.SwitchItem
import ai.nova.app.ui.components.ValueItem
import ai.nova.app.ui.components.UpdateCard
import ai.nova.app.update.UpdateState
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.app.voice.VoskModelManager
import ai.nova.app.voice.WakeWordService
import ai.nova.core.ai.AIProviderType
import ai.nova.core.auth.AuthState
import ai.nova.core.sync.SyncStatus
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import ai.nova.app.ui.components.captionStyle
import ai.nova.app.ui.components.bodySecondaryStyle
import androidx.compose.material.icons.rounded.OpenInNew

enum class SettingsPage(val route: String, val title: String, val subtitle: String, val icon: ImageVector, val main: Boolean = true) {
    VOICE("settings/voice", "Голос и речь", "Кто говорит, характер голоса и громкость", Icons.Rounded.RecordVoiceOver),
    AI("settings/ai", "AI", "Необязательно: ответы на любые вопросы, пересказ, сказки", Icons.Rounded.AutoAwesome),
    // Сценарии и Действия — сразу после AI: это тоже «как Нова понимает и что делает», а не безопасность.
    ROUTINES("settings/routines", "Сценарии", "Свои фразы-команды, разговор и сводки", Icons.Rounded.Bolt),
    ACTIONS("settings/actions", "Действия", "Куда открывать ссылки, музыка и видео, траты из уведомлений", Icons.Rounded.OpenInNew),
    ACCESS("settings/access", "Безопасность и разрешения", "Экран блокировки, вход по отпечатку, доступы", Icons.Rounded.Shield),
    ACCOUNT("settings/account", "Аккаунт", "Синхронизация между устройствами", Icons.Rounded.Cloud),
    SHEETS("settings/sheets", "Google Таблицы", "Напоминания и заметки в вашей таблице", Icons.Rounded.TableChart),
    CALENDAR("settings/calendar", "Google Календарь", "Напоминания в календаре телефона", Icons.Rounded.Event),
    BACKUP("settings/backup", "Резервная копия", "Сохранить записи в файл и перенести на другой телефон", Icons.Rounded.Backup),
    CAPABILITIES("settings/capabilities", "Что умеет Нова", "Команды и примеры", Icons.Rounded.Lightbulb, main = false),
    CLOCK("settings/clock", "Будильники и таймеры", "Свои или телефона", Icons.Rounded.Alarm, main = false),
    APPEARANCE("settings/appearance", "Оформление", "Тема и цвет", Icons.Rounded.Palette, main = false),
    ABOUT("settings/about", "О приложении", "Версия и обновления", Icons.Rounded.Info, main = false),
}

@Composable
fun SettingsScreen(
    c: AppContainer,
    page: SettingsPage?,
    open: (SettingsPage) -> Unit,
    openRoute: (String) -> Unit,
    onBack: () -> Unit,
    onOpenAuth: () -> Unit,
) {
    when (page) {
        null -> SettingsRoot(c, open)
        SettingsPage.VOICE -> VoiceSpeechPage(c, onBack)
        SettingsPage.AI -> AiPage(c, onBack, openProvider = { type -> openRoute("settings/ai/${type.id}") })
        SettingsPage.APPEARANCE -> AppearancePage(c, onBack)
        SettingsPage.ACCESS -> AccessPage(c, onBack)
        SettingsPage.ACCOUNT -> AccountPage(c, onBack, onOpenAuth)
        SettingsPage.SHEETS -> SheetsPage(c, onBack)
        SettingsPage.CALENDAR -> CalendarPage(c, onBack)
        SettingsPage.BACKUP -> BackupPage(c, onBack)
        SettingsPage.ABOUT -> AboutPage(c, onBack)
        SettingsPage.CAPABILITIES -> CapabilitiesPage(c, onBack, openAi = { open(SettingsPage.AI) })
        SettingsPage.ROUTINES -> RoutinesPage(c, onBack)
        SettingsPage.ACTIONS -> ActionsPage(c, onBack)
        SettingsPage.CLOCK -> ClockPage(onBack)
    }
}

// ------------------------------------------------------------------ Корень

/** Главный экран настроек: всё основное — прямо здесь, без переходов; остальное — в четырёх разделах. */
@Composable
private fun SettingsRoot(c: AppContainer, open: (SettingsPage) -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resumeTick = rememberResumeTick()
    val isAssistant = remember(resumeTick) { isDefaultAssistant(context) }
    var guide by remember { mutableStateOf(false) }
    // После смены имени сменился и голос — а голос с другим словарём заговорит только после перезапуска.
    var restartVoice by remember { mutableStateOf<ai.nova.app.voice.NovaVoiceModels.Voice?>(null) }
    var edit by remember { mutableStateOf<String?>(null) }
    var placesTick by remember { mutableIntStateOf(0) }
    // Финансовый помощник: раздел виден, только если он стоит на телефоне (и подписан своим ключом).
    var finance by remember { mutableStateOf<ai.nova.app.device.FinanceBridge.Status?>(null) }
    var financeOn by remember { mutableStateOf(c.finance.enabled()) }
    LaunchedEffect(resumeTick) { finance = c.finance.status() }
    if (guide) AssistantGuideDialog(s.assistantName) { guide = false }
    restartVoice?.let { v -> ai.nova.app.ui.screens.VoiceRestartDialog(v) { restartVoice = null } }
    when (edit) {
        "name" -> TextDialog(
            "Имя ассистента", s.assistantName,
            hint = "Это и слово для вызова: «${s.assistantName}, какая погода?». По имени выбирается род: «Нова» — женский, «Джарвис» — мужской",
            presets = listOf("Нова", "Джарвис", "Кира", "Алиса", "Ника"), onDismiss = { edit = null },
        ) { v ->
            scope.launch {
                c.settings.setAssistantName(v)
                // Сменился род имени — голос тоже: иначе мужское имя говорит женским голосом.
                val gender = ai.nova.core.nlp.Gender.ofAssistant(v)
                val voice = c.novaVoiceModels.defaultFor(gender).id
                if (voice != c.settings.settings.value.novaVoice) c.settings.setNovaVoice(voice)
                if (c.novaVoiceModels.isReady(voice) && c.novaVoice.needsRestart(voice)) restartVoice = c.novaVoiceModels.voice(voice)
                if (WakeWordService.running) { WakeWordService.stop(context); WakeWordService.start(context) }
            }
        }
        "user" -> TextDialog(
            "Как вас зовут", s.userName,
            hint = "${s.assistantName} будет обращаться к вам по имени и в вашем роде. Можно и голосом: «называй меня …»",
            onDismiss = { edit = null },
        ) { v ->
            scope.launch { c.settings.setUserName(v) }
        }
        "city" -> TextDialog("Ваш город", s.city, hint = "Для погоды, когда геолокация выключена. Можно и голосом: «я живу в …»", onDismiss = { edit = null }) { v ->
            scope.launch { c.settings.setCity(v) }
        }
        "places" -> PlacesDialog(c, onDismiss = { edit = null; placesTick++ })
    }
    val askCalls = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scope.launch { c.settings.setWakeWord(true) }
            WakeWordService.start(context)
        }
    }
    NovaScreen(title = "Настройки") {
        if (isAssistant == false) {
            item(key = "assist") {
                Group(Modifier.padding(bottom = 8.dp)) {
                    RowItem(
                        title = "Сделать ${s.assistantName} ассистентом по умолчанию",
                        subtitle = "Долгое нажатие «Домой» или кнопки питания откроет ${s.assistantName} поверх любого приложения",
                        icon = Icons.Rounded.TouchApp, chevron = true, onClick = { guide = true },
                    )
                }
            }
        }
        item(key = "nova") {
            SectionLabel(s.assistantName)
            Group {
                ValueItem("Имя", s.assistantName, Icons.Rounded.Face) { edit = "name" }
                GroupDivider(inset = 66.dp)
                // Показываем выбранный голос и его состояние; какой звучит на самом деле — написано в «Голосе и речи».
                val voiceId = s.novaVoice
                val nova = ai.nova.app.voice.NovaVoiceModels.VOICES.firstOrNull { it.id == voiceId }
                val voiceTitle = when {
                    !s.ttsEnabled -> "выключен"
                    s.voiceMode == "system" -> "телефона"
                    c.novaVoiceModels.isReady(voiceId) -> nova?.title ?: "Нова"
                    else -> "не скачан"
                }
                ValueItem("Голос", voiceTitle, Icons.Rounded.RecordVoiceOver) { open(SettingsPage.VOICE) }
                GroupDivider(inset = 66.dp)
                // Будильники и таймеры живут рядом с голосовыми настройками: это часть разговора с Новой.
                ValueItem(
                    "Будильники и таймеры",
                    if (ai.nova.app.reminders.Clocks.mode(context) == ai.nova.app.reminders.Clocks.SYSTEM) "телефона" else "свои",
                    Icons.Rounded.Alarm,
                ) { open(SettingsPage.CLOCK) }
                GroupDivider(inset = 66.dp)
                SwitchItem("Отвечать голосом", null, s.ttsEnabled, icon = Icons.Rounded.VolumeUp) { v -> scope.launch { c.settings.setTts(v) } }
                GroupDivider(inset = 66.dp)
                SwitchItem(
                    "Уведомления от ${s.assistantName}",
                    if (s.notificationsEnabled) "Траты из пушей банков, сводки и результаты. Напоминания, будильники и таймеры звонят всегда"
                    else "Тихо: только напоминания, будильники и таймеры",
                    s.notificationsEnabled, icon = Icons.Rounded.Notifications,
                ) { v -> scope.launch { c.settings.setNotifications(v) } }
                GroupDivider(inset = 66.dp)
                var autoDial by remember { mutableStateOf(ai.nova.app.device.Dialer.autoDial(context)) }
                SwitchItem(
                    "Звонить сразу",
                    if (autoDial) "Набираю номер и нажимаю вызов сама — руки остаются свободными"
                    else "Только набираю номер: вызов нажимаете вы",
                    autoDial, icon = Icons.Rounded.Call,
                ) { v ->
                    autoDial = v
                    ai.nova.app.device.Dialer.setAutoDial(context, v)
                    if (v && ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                        askCalls.launch(Manifest.permission.CALL_PHONE)
                    }
                }
                GroupDivider(inset = 66.dp)
                SwitchItem(
                    "Слышать «${s.assistantName}» без нажатия",
                    "Скажите «${s.assistantName}, …» — даже когда приложение закрыто. Без интернета, звук не покидает телефон",
                    s.wakeWordEnabled, enabled = c.voskModels.isObtainable(), icon = Icons.Rounded.Mic,
                ) { v ->
                    val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (v && !mic) { micLauncher.launch(Manifest.permission.RECORD_AUDIO); return@SwitchItem }
                    scope.launch { c.settings.setWakeWord(v) }
                    if (v) WakeWordService.start(context) else WakeWordService.stop(context)
                }
            }
        }
        item(key = "me") {
            SectionLabel("Обо мне")
            Group {
                ValueItem("Как вас зовут", s.userName.ifBlank { "не указано" }, Icons.Rounded.Badge) { edit = "user" }
                GroupDivider(inset = 66.dp)
                ValueItem("Мой город", s.city.ifBlank { "по геолокации" }, Icons.Rounded.LocationCity) { edit = "city" }
                GroupDivider(inset = 66.dp)
                val places = remember(resumeTick, placesTick) { c.geo.places() }
                ValueItem("Места", places.joinToString { it.name }.ifBlank { "не заданы" }, Icons.Rounded.Place) { edit = "places" }
            }
        }
        finance?.takeIf { it.available }?.let { st ->
            item(key = "finance") {
                SectionLabel("Финансовый помощник")
                Group {
                    SwitchItem(
                        "Передавать траты",
                        when {
                            !financeOn -> "Траты остаются только у ${s.assistantName}"
                            !st.enabled -> "Связь выключена в самом помощнике: включите её там — «Настройки» → «Нова — голосовой помощник»"
                            st.auto -> "Траты сразу записываются в учёт помощника. Поправили или отменили здесь — меняется и там"
                            else -> "Траты попадают в «Подсказки» помощника — там их подтверждают одним нажатием"
                        },
                        financeOn, icon = Icons.Rounded.Payments,
                    ) { v -> financeOn = v; c.finance.setEnabled(v) }
                }
                Hint(
                    if (financeOn && st.enabled && st.share) "Спросите: «сколько можно тратить сегодня?», «хватит ли до зарплаты?», «сколько осталось на продукты?», «сколько у меня денег?»"
                    else "Отвечать о деньгах по цифрам помощника ${s.assistantName} сможет, когда в нём разрешат отдавать сводку.",
                )
            }
        }
        item(key = "pages") {
            SectionLabel("Ещё")
            Group {
                SettingsPage.entries.filter { it.main }.forEachIndexed { i, p ->
                    if (i > 0) GroupDivider(inset = 66.dp)
                    RowItem(title = p.title, subtitle = p.subtitle, icon = p.icon, chevron = true, onClick = { open(p) })
                }
            }
            Group(Modifier.padding(top = 16.dp)) {
                // CLOCK уже в карточке Нова — второй раз не показываем.
                SettingsPage.entries.filter { !it.main && it != SettingsPage.CLOCK }.forEachIndexed { i, p ->
                    if (i > 0) GroupDivider(inset = 66.dp)
                    RowItem(title = p.title, icon = p.icon, chevron = true, onClick = { open(p) })
                }
            }
        }
        item(key = "version") { Hint("${s.assistantName} ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 8.dp)) }
    }
}

// ------------------------------------------------------------------ Часы

/** Чьи будильники и таймеры: свои (уведомление внутри Нова) или телефона (видны в «Часах»). */
@Composable
private fun ClockPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(ai.nova.app.reminders.Clocks.mode(context)) }
    NovaScreen(title = "Будильники и таймеры", onBack = onBack) {
        item(key = "clocks") {
            SectionLabel("Кто считает время")
            Group {
                RadioRow(
                    "Телефона",
                    "Будильники и таймеры появляются в «Часах» вместе с остальными — их видно и можно менять там же",
                    mode == ai.nova.app.reminders.Clocks.SYSTEM,
                ) { mode = ai.nova.app.reminders.Clocks.SYSTEM; ai.nova.app.reminders.Clocks.setMode(context, mode) }
                GroupDivider(inset = 52.dp)
                RadioRow(
                    "Свои",
                    "Нова хранит их сама: скажет, какие будильники включены, выключит нужный и отложит на «ещё 5 минут». Таймер — с обратным отсчётом в уведомлении",
                    mode == ai.nova.app.reminders.Clocks.APP,
                ) { mode = ai.nova.app.reminders.Clocks.APP; ai.nova.app.reminders.Clocks.setMode(context, mode) }
            }
            Hint(
                if (mode == ai.nova.app.reminders.Clocks.SYSTEM) "Скажите: «таймер на 10 минут», «будильник на 7 утра» — откроются «Часы» с уже заполненным временем. Список будильников «Часов» системе не виден, поэтому на вопрос «какие у меня будильники» Нова откроет «Часы»."
                else "Скажите: «будильник на 7 по будням», «какие у меня будильники», «выключи будильник», а после звонка — «ещё 5 минут».",
            )
        }
    }
}

// ------------------------------------------------------------------ Оформление

@Composable
private fun AppearancePage(c: AppContainer, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    NovaScreen(title = "Оформление", onBack = onBack) {
        item(key = "theme") {
            SectionLabel("Тема")
            Group {
                ThemeMode.entries.forEachIndexed { i, m ->
                    if (i > 0) GroupDivider(inset = 52.dp)
                    RadioRow(m.title, null, s.themeMode == m) { scope.launch { c.settings.setTheme(m) } }
                }
            }
        }
        item(key = "accent") {
            SectionLabel("Цвет ${s.assistantName}")
            Group {
                Column(Modifier.padding(16.dp)) {
                    // 10 цветов: 2 ряда по 5, выбранный — с кольцом и галочкой.
                    AccentColor.entries.chunked(5).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            row.forEach { a -> AccentSwatch(a, selected = !s.dynamicColor && s.accent == a) { scope.launch { c.settings.setAccent(a) } } }
                        }
                    }
                    Text(
                        if (s.dynamicColor) "Сейчас цвет берётся из обоев" else s.accent.title,
                        style = bodySecondaryStyle(),
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    GroupDivider()
                    SwitchItem("Цвета обоев", "Вместо своего цвета — под обои (Android 12+)", s.dynamicColor) { v -> scope.launch { c.settings.setDynamicColor(v) } }
                }
                Hint("Цвета фоновых волн тоже берутся из него. Иконка приложения одна и не меняется.")
            }
        }
        item(key = "widget") {
            SectionLabel("Виджеты на рабочем столе")
            WidgetPreviews()
            Hint("Три отдельных виджета в списке рабочего стола: «Нова», «Нова · Орб» и «Нова · Карточка». " +
                "У каждого свой размер — поэтому на столе они выглядят ровно так, как здесь.")
        }
    }
}

/**
 * Все три виджета в том размере, в котором они попадут на рабочий стол: настоящие макеты, а не картинки.
 * Размеры взяты из widget_info / widget_orb_info / widget_card_info — предпросмотр не может разойтись с делом.
 */
@Composable
private fun WidgetPreviews() {
    SectionLabel("Как это выглядит")
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        WidgetPreview(ai.nova.app.settings.WidgetStyle.PILL, label = "Плашка · 3×1", height = 74.dp, square = false)
        WidgetPreview(ai.nova.app.settings.WidgetStyle.ORB, label = "Орб · 1×1", height = 78.dp, square = true)
        WidgetPreview(ai.nova.app.settings.WidgetStyle.CARD, label = "Карточка · 2×2", height = 172.dp, square = true)
    }
}

@Composable
private fun WidgetPreview(style: ai.nova.app.settings.WidgetStyle, label: String, height: androidx.compose.ui.unit.Dp, square: Boolean) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(height), contentAlignment = androidx.compose.ui.Alignment.Center) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.view.LayoutInflater.from(ctx)
                        .inflate(ai.nova.app.widget.WidgetRender.layoutOf(style), null as android.view.ViewGroup?)
                },
                modifier = if (square) Modifier.fillMaxHeight().aspectRatio(1f) else Modifier.fillMaxWidth(),
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun AccentSwatch(a: AccentColor, selected: Boolean, onClick: () -> Unit) {
    val color = androidx.compose.ui.graphics.Color(a.dark)
    val glow = androidx.compose.ui.graphics.Color(a.glow)
    val circle = androidx.compose.foundation.shape.CircleShape
    Box(
        Modifier.size(48.dp).clip(circle)
            .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, circle) else Modifier)
            .padding(if (selected) 6.dp else 3.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(color, glow)))
            .border(1.dp, MaterialTheme.colorScheme.outline, androidx.compose.foundation.shape.CircleShape)
            .clickable(onClickLabel = a.title, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(Icons.Rounded.Check, contentDescription = a.title, tint = if (color.luminance() > 0.5f) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White)
    }
}

// ------------------------------------------------------------------ Аккаунт

/** Время последней связи устройства: сегодня — часы, раньше — день и часы. */
private fun syncTime(at: Instant?): String {
    if (at == null) return "—"
    val zoned = at.atZone(ZoneId.systemDefault())
    val format = if (zoned.toLocalDate() == LocalDate.now()) {
        DateTimeFormatter.ofPattern("HH:mm")
    } else {
        DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale("ru"))
    }
    return format.format(zoned)
}

@Composable
private fun AccountPage(c: AppContainer, onBack: () -> Unit, onOpenAuth: () -> Unit) {
    val auth by c.auth.state.collectAsStateWithLifecycle()
    val sync by c.syncEngine.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var pending by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    var devices by remember { mutableStateOf<List<ai.nova.core.sync.SyncDevice>?>(null) }
    var unlinking by remember { mutableStateOf<String?>(null) }
    val me = remember { c.deviceIdentity() }
    LaunchedEffect(sync, refresh) {
        pending = c.store.pendingChanges()
        devices = c.syncedDevices()
    }
    var confirmOut by remember { mutableStateOf(false) }
    var outError by remember { mutableStateOf<String?>(null) }
    var advancedServer by rememberSaveable { mutableStateOf(false) }
    var scanner by remember { mutableStateOf(false) }
    var keyTick by remember { mutableIntStateOf(0) }
    var keyPrompt by remember { mutableStateOf(false) }
    var keyPassword by remember { mutableStateOf("") }
    var keyError by remember { mutableStateOf<String?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var wipeBusy by remember { mutableStateOf(false) }
    var wipeMessage by remember { mutableStateOf<String?>(null) }
    if (scanner) {
        QrLinkScreen(c, onClose = { scanner = false }, onDone = { refresh++ })
        return
    }
    NovaScreen(title = "Аккаунт", subtitle = "Синхронизация между устройствами", onBack = onBack) {
        item(key = "account") {
            when (val a = auth) {
                is AuthState.SignedIn -> {
                    // Состояние ключа читается в композиции: после ввода пароля экран должен обновиться.
                    val unlocked = remember(keyTick) { c.dataKeys.unlocked }
                    Group(Modifier.padding(top = 4.dp)) {
                        ValueItem("Аккаунт", a.email)
                        GroupDivider()
                        ValueItem("Ключ шифрования", if (unlocked) "на этом устройстве ✓" else "нужен пароль", onClick = {
                            if (!unlocked) { keyPrompt = true; keyError = null }
                        })
                        GroupDivider()
                        ValueItem("Не отправлено", "$pending")
                        GroupDivider()
                        val status = when (val st = sync) {
                            SyncStatus.Idle -> "ещё не выполнялась"
                            SyncStatus.Running -> "идёт…"
                            is SyncStatus.Done -> st.report.finishedAt?.let {
                                DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(it)
                            }.orEmpty() + if (st.report.ok) " ✓" else " — ${st.report.error}"
                        }
                        ValueItem("Последний обмен", status)
                    }
                    if (!unlocked) {
                        Hint("Записи в базе зашифрованы ключом, которого нет на сервере. Введите пароль аккаунта, чтобы развернуть ключ на этом устройстве.")
                        PrimaryButton("Ввести пароль", { keyPrompt = true; keyError = null }, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth())
                    }
                    SectionLabel("Устройства")
                    Group(Modifier.padding(top = 2.dp)) {
                        val list = devices
                        when {
                            list == null -> RowItem(title = "Загружаю список…")
                            list.isEmpty() -> RowItem(
                                title = c.deviceIdentity()?.name ?: "Это устройство",
                                subtitle = "Пока только оно: список пополнится после обмена с сервером",
                                trailing = { Text("это устройство", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            )
                            else -> list.forEachIndexed { index, d ->
                                if (index > 0) GroupDivider()
                                RowItem(
                                    title = "${d.name.ifBlank { if (d.platform == "windows") "Компьютер" else "Устройство" }} · ${syncTime(d.lastSeen)}",
                                    trailing = if (d.id == me?.id) {
                                        { Text("это устройство", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    } else {
                                        {
                                            Pill(
                                                text = if (unlinking == d.id) "Отвязываю…" else "Отвязать",
                                                color = MaterialTheme.colorScheme.error,
                                                onClick = if (unlinking == null) ({
                                                    scope.launch {
                                                        unlinking = d.id
                                                        c.unlinkDevice(d.id)
                                                        devices = c.syncedDevices()
                                                        unlinking = null
                                                    }
                                                }) else null,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                    Hint("Отвязанное устройство выйдет из аккаунта при следующем обмене и забудет ключ. Записи на телефоне остаются.")
                    Group(Modifier.padding(top = 12.dp)) {
                        RowItem(
                            title = "Подключить компьютер",
                            subtitle = "Вход на Windows по QR-коду — без пароля и без ключа",
                            icon = Icons.Rounded.QrCode2,
                            onClick = { scanner = true },
                        )
                    }
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton("Синхронизировать", { scope.launch { c.syncNow(); c.rescheduleReminders(); refresh++ } }, enabled = sync !is SyncStatus.Running)
                        SecondaryButton("Выйти", { confirmOut = true })
                    }
                    SectionLabel("Управление синхронизацией")
                    Group {
                        RowItem(
                            title = "Отключить синхронизацию",
                            subtitle = "Записи останутся на телефоне, обмен с облаком прекратится",
                            icon = Icons.Rounded.CloudOff,
                            onClick = { confirmDisconnect = true },
                        )
                        GroupDivider(inset = 66.dp)
                        RowItem(
                            title = "Удалить данные из облака",
                            subtitle = "Записи этого аккаунта исчезнут с сервера, на телефоне останутся",
                            icon = Icons.Rounded.DeleteOutline,
                            onClick = { confirmDelete = true },
                        )
                    }
                    Hint("Нова не может прочитать ваши записи: ключ хранится только на ваших устройствах. Если пароль утерян и ключа нет ни на одном устройстве, расшифровать облачную копию невозможно — локальные записи на телефоне при этом целы.")
                }
                else -> {
                    Hint("Сейчас данные хранятся только на этом устройстве. Войдите, чтобы они синхронизировались между телефонами и сохранялись в облаке.")
                    PrimaryButton("Войти или зарегистрироваться", { scope.launch { c.settings.setLocalOnly(false) }; onOpenAuth() },
                        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth())
                }
            }
        }
        item(key = "more") { MoreToggle(advancedServer, { advancedServer = !advancedServer }, "Для разработчиков") }
        if (advancedServer) item(key = "server") {
            SectionLabel("Сервер")
            ServerConfig(c)
        }
    }
    if (keyPrompt) {
        PromptDialog(
            title = "Пароль аккаунта",
            text = "Пароль нужен только чтобы развернуть ключ шифрования. На сервер он не отправляется.",
            value = keyPassword,
            onChange = { keyPassword = it },
            error = keyError,
            keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation(),
            onConfirm = {
                scope.launch {
                    val ok = c.unlockEncryption(keyPassword)
                    if (ok) { keyPassword = ""; keyPrompt = false; keyError = null; keyTick++ }
                    else keyError = "Пароль не подошёл к сохранённой копии"
                }
            },
            onDismiss = { keyPrompt = false; keyPassword = ""; keyError = null },
        )
    }
    if (confirmDisconnect) {
        ConfirmDialog(
            title = "Отключить синхронизацию?",
            text = "Нова выйдет из аккаунта на этом телефоне. Все записи останутся и продолжат работать без облака. Подключить аккаунт снова можно в любой момент.",
            confirm = "Отключить",
            onConfirm = {
                confirmDisconnect = false
                scope.launch {
                    c.disconnectSync()
                    onBack()
                }
            },
            onDismiss = { confirmDisconnect = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = "Удалить данные из облака?",
            text = wipeMessage ?: "Записи этого аккаунта будут удалены с сервера, а также ключ шифрования. На этом телефоне всё останется. Действие необратимо.",
            confirm = if (wipeBusy) "Удаляю…" else "Удалить",
            onConfirm = {
                if (wipeBusy) return@ConfirmDialog
                wipeBusy = true
                scope.launch {
                    val result = c.deleteCloudData()
                    wipeBusy = false
                    if (result.isSuccess) {
                        confirmDelete = false
                        wipeMessage = null
                        onBack()
                    } else {
                        wipeMessage = "Не удалось удалить: ${result.exceptionOrNull()?.message ?: "нет связи"}. Проверьте интернет и попробуйте ещё раз."
                        confirmDelete = true
                    }
                }
            },
            onDismiss = { if (!wipeBusy) { confirmDelete = false; wipeMessage = null } },
        )
    }
    if (confirmOut) {
        ConfirmDialog(
            title = "Выйти из аккаунта?",
            text = outError ?: "Данные останутся в облаке, а с этого устройства будут удалены.",
            confirm = if (outError != null) "Выйти и удалить" else "Выйти",
            onConfirm = {
                scope.launch {
                    if (outError != null) { c.forceSignOutDiscardingLocal(); outError = null }
                    else if (!c.signOut()) {
                        outError = "Не удалось отправить $pending несинхронизированных изменений (нет сети). Выйти всё равно и потерять их?"
                        confirmOut = true
                    }
                }
            },
            onDismiss = { confirmOut = false },
        )
    }
}

@Composable
fun ServerConfig(c: AppContainer) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    val cfg = c.supabaseConfig()
    Group {
        ValueItem("Supabase", if (cfg.isConfigured) cfg.url.removePrefix("https://").take(32) else "не настроен", onClick = { expanded = !expanded })
        AnimatedVisibility(expanded) {
            var url by remember { mutableStateOf(s.supabaseUrlOverride) }
            var key by remember { mutableStateOf("") }
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NovaField(url, { url = it.trim() }, "Адрес проекта", placeholder = "https://….supabase.co", keyboardType = KeyboardType.Uri,
                    supporting = "Оставьте пустым, чтобы использовать сервер из сборки")
                NovaField(key, { key = it.trim() }, "anon / publishable key", keyboardType = KeyboardType.Password, visualTransformation = PasswordVisualTransformation())
                PrimaryButton("Применить", {
                    scope.launch {
                        c.settings.setSupabaseUrl(url)
                        if (key.isNotBlank()) c.secrets.put(KeystoreSecretStore.SUPABASE_ANON_OVERRIDE, key)
                        if (url.isBlank()) c.secrets.put(KeystoreSecretStore.SUPABASE_ANON_OVERRIDE, null)
                        c.auth.restore()
                    }
                    expanded = false
                }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
    Hint(
        "Своя база — если не хотите пользоваться общим сервером.\n" +
            "1. Создайте проект на supabase.com (бесплатного тарифа достаточно).\n" +
            "2. В разделе SQL Editor по очереди выполните файлы из папки supabase/migrations — они создают таблицы и правила доступа.\n" +
            "3. Скопируйте Project URL и publishable (anon) key из Settings → API.\n" +
            "4. Вставьте их выше и нажмите «Применить».\n" +
            "5. Войдите в аккаунт заново — ключ шифрования создастся уже для новой базы, старые записи останутся на телефоне.",
    )
}

// ------------------------------------------------------------------ Разрешения

/**
 * Разрешения одним блоком: сначала то, чего не хватает (с кнопкой «Разрешить»), выданное — одной строкой.
 * Большинство разрешений Нова и так спрашивает сама в момент, когда функция понадобилась.
 */
@Composable
fun PermissionsGroup(c: AppContainer) {
    val context = LocalContext.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val name = settings.assistantName
    val resumeTick = rememberResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val tick = resumeTick + refresh
    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    val mic = remember(tick) { has(Manifest.permission.RECORD_AUDIO) }
    val notif = remember(tick) { Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS) }
    val exact = remember(tick) { c.reminderScheduler.canScheduleExact() }
    val overlay = remember(tick) { c.launcher.canLaunchFromBackground() }
    val battery = remember(tick) { isBatteryExempt(context) }
    val contacts = remember(tick) { has(Manifest.permission.READ_CONTACTS) }
    val messages = remember(tick) { ai.nova.app.notify.NovaNotificationListener.enabled(context) }
    val location = remember(tick) { has(Manifest.permission.ACCESS_COARSE_LOCATION) }
    val calls = remember(tick) { has(Manifest.permission.CALL_PHONE) }
    val a11y = remember(tick) { ai.nova.app.device.NovaAccessibilityService.isEnabled }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askCalls = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    val calendar = remember(tick) {
        has(Manifest.permission.READ_CALENDAR) && has(Manifest.permission.WRITE_CALENDAR)
    }

    data class P(val ok: Boolean, val important: Boolean, val title: String, val why: String, val icon: ImageVector, val fix: () -> Unit)
    val all = listOf(
        P(mic, true, "Микрофон", "Голосовые команды", Icons.Rounded.Mic) { askMic.launch(Manifest.permission.RECORD_AUDIO) },
        P(notif, true, "Уведомления", "Напоминания и таймеры", Icons.Rounded.Notifications) { if (Build.VERSION.SDK_INT >= 33) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS) },
        P(exact, true, "Точные напоминания", "Иначе Android может задержать напоминание", Icons.Rounded.Alarm) {
            if (Build.VERSION.SDK_INT >= 31) runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) }
        },
        P(battery, true, "Работа в фоне", "Чтобы напоминания и «Нова» в фоне не засыпали", Icons.Rounded.BatteryChargingFull) { requestBatteryExemption(context) },
        P(overlay, false, "Поверх других приложений", "Открывать приложения и звонки, когда Нова свёрнута", Icons.Rounded.Layers) {
            runCatching { context.startActivity(BackgroundLauncher.overlaySettings(context)) }
        },
        P(messages, false, "Сообщения", "«Прочитай сообщения», «ответь Маше…»", Icons.Rounded.Notifications) {
            runCatching { context.startActivity(ai.nova.app.notify.NovaNotificationListener.settingsIntent(context)) }
        },
        P(contacts, false, "Контакты", "«Позвони маме», «какой номер у папы»", Icons.Rounded.Contacts) { askContacts.launch(Manifest.permission.READ_CONTACTS) },
        P(calendar, false, "Календарь", "Дублировать напоминания в Google Календарь", Icons.Rounded.Event) {
            askCalendar.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        },
        P(calls, false, "Звонки", "«Позвони маме» — Нова нажимает вызов сама", Icons.Rounded.Call) { askCalls.launch(Manifest.permission.CALL_PHONE) },
        P(location, false, "Геолокация", "Погода «здесь» и напоминания «когда буду дома»", Icons.Rounded.Place) { askLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION) },
        P(a11y, false, "Спецвозможности", "Кнопки громкости, «назад», «что на экране»", Icons.Rounded.TouchApp) { openAccessibility(context) },
    )
    val missingImportant = all.filter { !it.ok && it.important }
    val optional = all.filter { !it.ok && !it.important }
    var showOptional by remember { mutableStateOf(false) }
    SectionLabel("Разрешения")
    Group {
        RowItem(
            title = if (missingImportant.isEmpty()) "Всё нужное разрешено" else "Не хватает: ${missingImportant.size}",
            subtitle = if (missingImportant.isEmpty()) "Остальное $name спросит сама, когда понадобится" else "Нажмите «Разрешить» у каждого пункта",
            icon = if (missingImportant.isEmpty()) Icons.Rounded.CheckCircle else Icons.Rounded.Lock,
        )
        missingImportant.forEach { p ->
            GroupDivider(inset = 66.dp)
            RowItem(title = p.title, subtitle = p.why, icon = p.icon, trailing = { TextButton(onClick = p.fix) { Text("Разрешить") } })
        }
        if (optional.isNotEmpty()) {
            GroupDivider(inset = 66.dp)
            RowItem(
                title = "Для отдельных функций: ${optional.size}",
                subtitle = if (showOptional) "Скрыть" else optional.joinToString { it.title.lowercase() },
                icon = Icons.Rounded.Info,
                onClick = { showOptional = !showOptional },
            )
            if (showOptional) optional.forEach { p ->
                GroupDivider(inset = 66.dp)
                RowItem(title = p.title, subtitle = p.why, icon = p.icon, trailing = { TextButton(onClick = p.fix) { Text("Разрешить") } })
            }
        }
    }
}

// ------------------------------------------------------------------ О приложении

/** Итог сверки установленной сборки с опубликованной в релизе. */
private sealed interface CheckState {
    data object Idle : CheckState
    data object Running : CheckState
    data object Same : CheckState
    data object Different : CheckState
    data object NoRelease : CheckState
    data class Failed(val message: String) : CheckState
}

@Composable
private fun AboutPage(c: AppContainer, onBack: () -> Unit) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val update by c.updates.state.collectAsStateWithLifecycle()
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    NovaScreen(title = "О приложении", onBack = onBack) {
        item(key = "update") {
            SectionLabel("Обновления")
            UpdateCard(c)
            var whatsNew by remember { mutableStateOf(false) }
            val notes = remember { ai.nova.app.ui.WhatsNew(appContext) }
            Group {
                RowItem(
                    title = "Что нового",
                    subtitle = "История последних ${ai.nova.app.ui.Changelog.releases.size} версий · ${ai.nova.app.ui.Changelog.latest.version}: ${ai.nova.app.ui.Changelog.latest.title}",
                    icon = Icons.Rounded.AutoAwesome,
                    onClick = { whatsNew = true },
                )
                GroupDivider()
                ValueItem("Версия", c.updates.currentVersion)
                GroupDivider()
                // Исходники открыты: сборка с изменённым кодом может выглядеть как Нова. Настоящая — только с этим отпечатком.
                val fingerprint = remember { ai.nova.app.security.AppSignature.fingerprint(appContext) }
                RowItem(
                    title = "Подпись приложения",
                    subtitle = fingerprint?.let { "SHA-256 ключа: $it. Сверьте с docs/SIGNING.md в репозитории — у сборки из другого источника отпечаток другой" }
                        ?: "Не удалось прочитать подпись",
                    icon = Icons.Rounded.Shield,
                    maxSubtitleLines = 4,
                    trailing = {
                        if (fingerprint != null) TextButton(onClick = {
                            val cm = appContext.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("signature", fingerprint))
                        }) { Text("Копировать") }
                    },
                )
                GroupDivider()
                // Отпечаток ключа один и тот же во всех релизах — так и должно быть, иначе Android не поставит
                // обновление. Поэтому рядом показываем сумму самой сборки: она новая в каждом релизе.
                var checksum by remember { mutableStateOf<String?>(null) }
                var check by remember { mutableStateOf<CheckState>(CheckState.Idle) }
                LaunchedEffect(Unit) { checksum = ai.nova.app.security.AppSignature.checksum(appContext) }
                RowItem(
                    title = "Контрольная сумма сборки",
                    subtitle = when {
                        checksum == null -> "Считаю SHA-256 установленного приложения…"
                        else -> "SHA-256: $checksum. Меняется в каждом релизе — сверьте с SHA256SUMS.txt в релизе на GitHub"
                    },
                    icon = Icons.Rounded.Fingerprint,
                    maxSubtitleLines = 5,
                    trailing = {
                        if (checksum != null) TextButton(onClick = {
                            val cm = appContext.getSystemService(android.content.ClipboardManager::class.java)
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("checksum", checksum))
                        }) { Text("Копировать") }
                    },
                )
                GroupDivider()
                RowItem(
                    title = "Сверить с GitHub",
                    subtitle = when (val c = check) {
                        CheckState.Idle -> "Проверить, что установленное приложение совпадает с опубликованным в релизе"
                        CheckState.Running -> "Сверяю…"
                        CheckState.Same -> "Совпадает: установлена сборка из официального релиза"
                        CheckState.Different -> "Не совпадает: это не официальная сборка. Не вводите в неё коды и пароли"
                        CheckState.NoRelease -> "Этой версии нет среди релизов (превью-сборка) — сверять не с чем"
                        is CheckState.Failed -> c.message
                    },
                    icon = Icons.Rounded.VerifiedUser,
                    maxSubtitleLines = 4,
                    onClick = {
                        if (check == CheckState.Running) return@RowItem
                        check = CheckState.Running
                        scope.launch {
                            val mine = checksum ?: ai.nova.app.security.AppSignature.checksum(appContext)
                            check = c.updates.publishedChecksum().fold(
                                onSuccess = { published ->
                                    when {
                                        published == null -> CheckState.NoRelease
                                        mine != null && published.equals(mine, ignoreCase = true) -> CheckState.Same
                                        else -> CheckState.Different
                                    }
                                },
                                onFailure = { CheckState.Failed(it.message ?: "Не удалось проверить") },
                            )
                        }
                    },
                )
                GroupDivider()
                SwitchItem("Обновлять автоматически", "Проверять раз в 12 часов, скачивать и устанавливать новые версии", s.autoUpdate) { v ->
                    scope.launch { c.settings.setAutoUpdate(v) }
                }
                GroupDivider()
                var mirror by remember { mutableStateOf(c.updates.mirror) }
                var editMirror by remember { mutableStateOf(false) }
                RowItem(
                    title = "Зеркало",
                    subtitle = mirror.ifBlank { "не задано — GitHub напрямую" },
                    icon = Icons.Rounded.Language,
                    trailing = { TextButton(onClick = { editMirror = true }) { Text("Изменить") } },
                )
                if (editMirror) {
                    // В некоторых сетях api.github.com подменяется — тогда помогает зеркало.
                    TextDialog(
                        "Зеркало GitHub", mirror,
                        hint = "Если обновления не проверяются из-за блокировки, укажите адрес зеркала: он подставляется перед адресом GitHub.",
                        onDismiss = { editMirror = false },
                    ) { v -> mirror = v; c.updates.mirror = v; editMirror = false }
                }
                GroupDivider()
                RowItem(
                    title = "Проверить обновления",
                    subtitle = when (val u = update) {
                        UpdateState.Checking -> "Проверяю…"
                        UpdateState.UpToDate -> "Установлена последняя версия"
                        is UpdateState.Error -> u.message
                        else -> c.updates.lastCheckedAt.takeIf { it > 0 }?.let {
                            "Проверено " + DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale("ru")).withZone(ZoneId.systemDefault()).format(java.time.Instant.ofEpochMilli(it))
                        }
                    },
                    icon = Icons.Rounded.SystemUpdate,
                    onClick = { scope.launch { c.updates.check() } },
                )
            }
            if (whatsNew) {
                ai.nova.app.ui.components.WhatsNewSheet(ai.nova.app.ui.Changelog.releases) {
                    notes.markSeen()
                    whatsNew = false
                }
            }
        }
        item(key = "feedback") {
            val context = LocalContext.current
            // Счётчик перечитываем при каждом возвращении на экран: новые фразы появляются после разговора с Новой.
            var phrases by remember(rememberResumeTick()) { mutableStateOf(ai.nova.app.diagnostics.Diagnostics.unknownPhrases(context)) }
            var showPhrases by remember { mutableStateOf(false) }
            var journal by remember(rememberResumeTick()) { mutableStateOf(c.journal.entries()) }
            SectionLabel("Помочь улучшить ${s.assistantName}")
            Group {
                RowItem(
                    title = "Непонятые фразы: ${phrases.size}",
                    subtitle = if (phrases.isEmpty()) "Здесь появятся фразы, которые ${s.assistantName} не поняла. Хранятся только на телефоне"
                    else "Список — источник новых правил: посмотрите, что именно не понято. Последняя: «${phrases.last().take(60)}»",
                    icon = Icons.Rounded.Lightbulb,
                    onClick = { if (phrases.isNotEmpty()) showPhrases = true },
                    trailing = {
                        if (phrases.isNotEmpty()) TextButton(onClick = {
                            val body = phrases.joinToString("\n") { "- $it" }
                            runCatching { context.startActivity(ai.nova.app.diagnostics.Diagnostics.issueIntent("Непонятые фразы (${phrases.size})", body)) }
                                .onFailure { runCatching { context.startActivity(ai.nova.app.diagnostics.Diagnostics.shareIntent("Непонятые фразы", body)) } }
                        }) { Text("Отправить") }
                    },
                )
                if (phrases.isNotEmpty()) {
                    GroupDivider()
                    RowItem(title = "Очистить список", onClick = { ai.nova.app.diagnostics.Diagnostics.clearUnknown(context); phrases = emptyList() })
                }
                GroupDivider()
                RowItem(
                    title = "Журнал действий: ${journal.size}",
                    subtitle = if (journal.isEmpty()) "Здесь будет видно, что и когда ${s.assistantName} выполнила. Только на телефоне"
                    else journal.first().label(),
                    icon = Icons.Rounded.Check,
                    onClick = { if (journal.isNotEmpty()) showPhrases = false },
                    trailing = {
                        if (journal.isNotEmpty()) TextButton(onClick = { c.journal.clear(); journal = emptyList() }) { Text("Очистить") }
                    },
                )
                if (journal.isNotEmpty()) {
                    GroupDivider()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        journal.take(6).forEach { e ->
                            Text(e.label(), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
                        }
                    }
                }
            }
            if (showPhrases && phrases.isNotEmpty()) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showPhrases = false },
                    confirmButton = { TextButton(onClick = { showPhrases = false }) { Text("Закрыть") } },
                    title = { Text("Непонятые фразы") },
                    text = {
                        Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                            phrases.takeLast(40).reversed().forEach { p ->
                                Text("«$p»", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 3.dp))
                            }
                        }
                    },
                )
            }
        }
        item(key = "security") {
            SectionLabel("Безопасность")
            Group {
                listOf(
                    "Локальная база зашифрована (SQLCipher, AES-256), ключ защищён Android Keystore.",
                    "API-ключи и токены хранятся только в зашифрованном виде и не синхронизируются.",
                    "Облачные данные защищены Row Level Security: доступны только вашему аккаунту.",
                    "Голос в фоне и офлайн-распознавание работают на устройстве; в AI отправляется только текст команды.",
                    "Секреты и тексты команд не пишутся в журналы.",
                ).forEachIndexed { i, t ->
                    if (i > 0) GroupDivider()
                    RowItem(title = t)
                }
            }
        }

    }
}

// ------------------------------------------------------------------ Общие

@Composable
fun RadioRow(title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
    RowItem(
        title = title, subtitle = subtitle, onClick = onClick,
        leading = {
            Icon(
                if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
    )
}

@Composable
internal fun ProgressRow(title: String, progress: Float) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text("$title · ${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodyLarge)
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
    }
}

/** true/false — известно, null — не удалось определить (старые версии Android). */
fun isDefaultAssistant(context: Context): Boolean? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT)
    } else {
        Settings.Secure.getString(context.contentResolver, "assistant")?.startsWith(context.packageName + "/")
    }
}.getOrNull()

/**
 * Открывает системный выбор цифрового ассистента. У производителей разные экраны, поэтому пробуем по порядку:
 * прямой экран роли «Ассистент» → «Приложения по умолчанию» → «Помощник и голосовой ввод» → настройки.
 * (Экран «Голосовой ввод» на многих телефонах ведёт в настройки Google — поэтому он не первый.)
 */
fun openAssistantSettings(context: Context) {
    val intents = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            add(Intent("android.intent.action.MANAGE_DEFAULT_APP").putExtra("android.intent.extra.ROLE_NAME", "android.app.role.ASSISTANT"))
        }
        add(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        add(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        add(Intent(Settings.ACTION_SETTINGS))
    }
    for (intent in intents) {
        if (runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
}

/** Путь к выбору ассистента в настройках конкретного производителя. */
fun assistantSteps(name: String): List<String> {
    val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
    return when {
        "samsung" in brand -> listOf(
            "Настройки → Приложения → Выбор приложений по умолчанию",
            "«Цифровой помощник» (или «Приложение цифрового помощника»)",
            "Выберите «$name» вместо Google/Gemini",
            "Дополнительно: Настройки → Дополнительные функции → Боковая клавиша → Двойное нажатие → Открыть приложение → $name",
        )
        "xiaomi" in brand || "redmi" in brand || "poco" in brand -> listOf(
            "Настройки → Приложения → Приложения по умолчанию (или «Все приложения» → ⋮ → «Приложения по умолчанию»)",
            "«Помощник и голосовой ввод» → «Помощник»",
            "Выберите «$name»",
        )
        "huawei" in brand || "honor" in brand -> listOf(
            "Настройки → Приложения → Приложения по умолчанию",
            "«Помощник» (или «Голосовой помощник»)",
            "Выберите «$name»",
        )
        "oppo" in brand || "realme" in brand || "oneplus" in brand || "vivo" in brand -> listOf(
            "Настройки → Приложения → Приложения по умолчанию",
            "«Цифровой помощник» / «Помощник и голосовой ввод»",
            "Выберите «$name»",
        )
        else -> listOf(
            "Настройки → Приложения → Приложения по умолчанию",
            "«Цифровой ассистент» (или «Помощник и голосовой ввод»)",
            "Выберите «$name» вместо Google/Gemini",
        )
    }
}

/**
 * Пошаговая инструкция «Сделать ассистентом по умолчанию».
 * Если прошивка не показывает Нова в списке (realme, OPPO, OnePlus, Xiaomi…), Нова назначает себя сама —
 * через Shizuku прямо на телефоне или одной командой с компьютера.
 */
@Composable
fun AssistantGuideDialog(name: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val access = remember { ai.nova.app.device.SystemAccess(context) }
    val scope = rememberCoroutineScope()
    val tick = ai.nova.app.ui.components.rememberResumeTick()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var poll by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var isAssistant by remember { androidx.compose.runtime.mutableStateOf(false) }
    var installed by remember { androidx.compose.runtime.mutableStateOf(false) }
    var running by remember { androidx.compose.runtime.mutableStateOf(false) }
    // Shizuku могут запустить, пока открыт диалог: тихо перепроверяем состояние.
    // Три этих вызова — обращение к другому процессу; в композиции они подвешивали кадр, поэтому в фоне.
    LaunchedEffect(tick, poll, result) {
        val state = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            Triple(access.isAssistant(), access.shizukuInstalled(), access.shizukuRunning())
        }
        isAssistant = state.first
        installed = state.second
        running = state.third
    }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); poll++ } }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        title = { Text("$name — ассистент по умолчанию") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    color = if (isAssistant) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        if (isAssistant) "✓ Сейчас ассистент — $name" else "Сейчас ассистент — другое приложение",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                Text(
                    "Сервисы Google продолжат работать — меняется только то, что открывается долгим нажатием «Домой» или кнопки питания.",
                    style = bodySecondaryStyle(),
                )
                Text("Способ 1 — в настройках телефона", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                assistantSteps(name).forEachIndexed { i, step ->
                    Text("${i + 1}. $step", style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(onClick = { openAssistantSettings(context) }) { Text("Открыть настройки телефона") }

                Text("Способ 2 — если «$name» нет в списке", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                Text(
                    "Некоторые прошивки (realme, OPPO, OnePlus, Xiaomi и др.) показывают в этом списке только Google. " +
                        "$name может назначить себя сама через бесплатное приложение Shizuku — компьютер не нужен:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                val steps = listOf(
                    "Установите Shizuku" to installed,
                    "Запустите его: в Shizuku «Запуск через беспроводную отладку» → «Сопряжение», код появится в уведомлении" to running,
                    "Нажмите «Настроить автоматически» и разрешите доступ" to isAssistant,
                )
                steps.forEachIndexed { i, (text, done) ->
                    Text((if (done) "✓ " else "${i + 1}. ") + text, style = MaterialTheme.typography.bodyMedium,
                        color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }
                when {
                    !installed -> PrimaryButton("Установить Shizuku", { runCatching { context.startActivity(access.shizukuDownload().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
                    !running -> PrimaryButton("Открыть Shizuku", { access.openShizuku()?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } })
                    else -> PrimaryButton(if (busy) "Настраиваю…" else "Настроить автоматически", {
                        if (!busy) scope.launch {
                            busy = true
                            result = access.setupWithShizuku().message
                            busy = false
                        }
                    }, enabled = !busy)
                }
                result?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
                Text(
                    "Заодно $name включит свои кнопки громкости и работу поверх приложений. Shizuku после этого можно закрыть; " +
                        "после перезагрузки телефона настройки сохраняются.",
                    style = captionStyle(),
                )

                Text("Способ 3 — с компьютера", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                Text(
                    "Включите «Отладку по USB» (Настройки → О телефоне → 7 раз нажать «Номер сборки» → Для разработчиков), подключите телефон и выполните:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Text(
                        access.adbCommands, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
                TextButton(onClick = {
                    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("adb", access.adbCommands))
                    android.widget.Toast.makeText(context, "Команды скопированы", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Скопировать команды") }
                Text(
                    "Пока ассистент не выбран, $name всё равно вызывается: слово «$name», кнопки громкости, плитка в шторке, виджет.",
                    style = captionStyle(),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}

/** Нова не усыпляется экономией батареи: одно системное окно «Разрешить», без поиска в списке приложений. */
fun isBatteryExempt(context: Context): Boolean =
    context.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

@android.annotation.SuppressLint("BatteryLife")
fun requestBatteryExemption(context: Context) {
    val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(direct) }.isSuccess) return
    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

internal class VoiceStyle(val title: String, val subtitle: String, val pitch: Float, val rate: Float)

internal val VOICE_STYLES = listOf(
    VoiceStyle("Обычный", "Как задумано синтезатором", 1.0f, 1.0f),
    VoiceStyle("Мягкий", "Чуть выше и спокойнее", 1.15f, 0.92f),
    VoiceStyle("Бодрый", "Выше и быстрее", 1.2f, 1.15f),
    VoiceStyle("Низкий", "Ниже и размереннее", 0.8f, 0.95f),
    VoiceStyle("Деловой", "Ровно и быстро", 0.95f, 1.2f),
)

