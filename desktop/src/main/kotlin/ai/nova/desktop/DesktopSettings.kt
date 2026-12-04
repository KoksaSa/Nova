package ai.nova.desktop

import ai.nova.core.util.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Настройки клиента для Windows: обычный файл рядом с базой. API-ключи здесь не хранятся — они в [SecretStore].
 * Файл пишется в фоне и не чаще раза в полсекунды: ввод имени по буквам не дёргает диск из окна.
 */
class DesktopSettings(private val file: File) {
    data class Values(
        val assistantName: String = "Нова",
        val userName: String = "",
        val city: String = "",
        val persona: String = "caring",
        /** null — как в системе. */
        val darkTheme: Boolean? = null,
        // --- AI
        val aiEnabled: Boolean = false,
        val aiProvider: String = "openai",
        val aiModel: String = "",
        val aiEndpoint: String = "",
        /** Локальная модель на этом компьютере: id выбранной и включена ли она. */
        val localModelId: String = "",
        val localModelOn: Boolean = false,
        // --- Голос
        val voiceReplies: Boolean = true,
        /** Скорость речи Windows: −10…10. */
        val speechRate: Int = 0,
        /** Имя голоса Windows; пусто — первый русский. */
        val voiceName: String = "",
        /** После ответа-вопроса продолжать слушать без нажатия. */
        val dialogMode: Boolean = true,
        /** Ждать команду по имени («Нова», «Джарвис») — микрофон слушает в фоне. */
        val wakeWord: Boolean = false,
        /** Плавающий значок на рабочем столе: нажал — поговорил, не открывая окно. */
        val widgetOn: Boolean = false,
        /** Где стоит значок; null — правый нижний угол. */
        val widgetX: Int? = null,
        val widgetY: Int? = null,

        /** Как пользоваться интернетом: auto — сначала свои знания, research — с проверкой, off — без поиска. */
        val webMode: String = "auto",
        /** «nova» — встроенный русский голос (как на телефоне), «windows» — синтезатор Windows. */
        val voiceMode: String = "nova",
        /** Встроенный голос: denis, irina, vera… */
        val novaVoice: String = "denis",
        /** Скорость встроенного голоса в процентах: 70…150. */
        val novaSpeed: Int = 100,
        /** Микрофон для распознавания (id из [ai.nova.desktop.voice.AudioDevices]); пусто — как в системе. */
        val microphone: String = "",
        /** Колонки для ответов Нова; пусто — как в системе. */
        val speaker: String = "",
        // --- Оформление
        /** Цвет Нова: nova, indigo, green… (как на телефоне). */
        val accent: String = "teal",
        // --- Напоминания
        /** Окно напоминания поверх всех программ (не зависит от уведомлений Windows). */
        val reminderPopup: Boolean = true,
        /** Звуковой сигнал при напоминании. */
        val reminderSound: Boolean = true,
        // --- Окно (запоминается между запусками)
        val windowWidth: Int = 1280,
        val windowHeight: Int = 820,
        /** Положение окна; null — пусть решит Windows. */
        val windowX: Int? = null,
        val windowY: Int? = null,
        val windowMaximized: Boolean = false,
        /** Показывали ли подсказку «Нова свернулась в трей». */
        val trayHintShown: Boolean = false,
        /** Автозапуск с Windows уже включали при первом запуске (дальше решает пользователь). */
        val autostartOffered: Boolean = false,
        /** Для какой версии «Что нового» уже показывали; пусто — ещё ни для какой. */
        val seenVersion: String = "",
        // --- Общий профиль аккаунта (имя ассистента, основной AI): синхронизируется с телефоном.
        /** Когда профиль менялся в последний раз, epoch millis; 0 — ещё не менялся. */
        val profileUpdatedAt: Long = 0,
        /** Есть изменения, которых ещё нет в облаке. */
        val profileDirty: Boolean = false,
    )

    private val _state = MutableStateFlow(load())
    val state: StateFlow<Values> = _state
    val value: Values get() = _state.value

    private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "nova-settings").apply { isDaemon = true } }
    private val pending = AtomicBoolean(false)

    /**
     * Изменить настройки. Поля общего профиля (имя ассистента, основной AI) помечаются как изменённые:
     * их отправит синхронизация, и они приедут на телефон.
     */
    @Synchronized
    fun update(change: (Values) -> Values) = publish(markProfileChanged(_state.value, change(_state.value)))

    /** Записать значения, приехавшие с сервера: локальные изменения не помечаются. */
    @Synchronized
    fun fromServer(v: Values) = publish(v)

    private fun markProfileChanged(before: Values, after: Values): Values {
        if (after == before) return after
        val same = after.assistantName == before.assistantName && after.aiProvider == before.aiProvider &&
            after.aiModel == before.aiModel && after.aiEndpoint == before.aiEndpoint
        if (same) return after
        return after.copy(profileUpdatedAt = System.currentTimeMillis(), profileDirty = true)
    }

    private fun publish(v: Values) {
        if (v == _state.value) return
        _state.value = v
        if (pending.compareAndSet(false, true)) writer.schedule({ pending.set(false); save(_state.value) }, 500, TimeUnit.MILLISECONDS)
    }

    /** Записать немедленно (при выходе из программы). */
    fun flush() {
        pending.set(false)
        save(_state.value)
    }

    @Synchronized
    private fun save(v: Values) {
        runCatching {
            val p = Properties()
            p["assistantName"] = v.assistantName
            p["userName"] = v.userName
            p["city"] = v.city
            p["persona"] = v.persona
            v.darkTheme?.let { p["darkTheme"] = it.toString() }
            p["aiEnabled"] = v.aiEnabled.toString()
            p["aiProvider"] = v.aiProvider
            p["aiModel"] = v.aiModel
            p["aiEndpoint"] = v.aiEndpoint
            p["localModelId"] = v.localModelId
            p["localModelOn"] = v.localModelOn.toString()
            p["voiceReplies"] = v.voiceReplies.toString()
            p["speechRate"] = v.speechRate.toString()
            p["voiceName"] = v.voiceName
            p["dialogMode"] = v.dialogMode.toString()
            p["wakeWord"] = v.wakeWord.toString()
            p["widgetOn"] = v.widgetOn.toString()
            v.widgetX?.let { p["widgetX"] = it.toString() }
            v.widgetY?.let { p["widgetY"] = it.toString() }
            p["webMode"] = v.webMode
            p["voiceMode"] = v.voiceMode
            p["novaVoice"] = v.novaVoice
            p["novaSpeed"] = v.novaSpeed.toString()
            p["microphone"] = v.microphone
            p["speaker"] = v.speaker
            p["accent"] = v.accent
            p["reminderPopup"] = v.reminderPopup.toString()
            p["reminderSound"] = v.reminderSound.toString()
            p["windowWidth"] = v.windowWidth.toString()
            p["windowHeight"] = v.windowHeight.toString()
            v.windowX?.let { p["windowX"] = it.toString() }
            v.windowY?.let { p["windowY"] = it.toString() }
            p["windowMaximized"] = v.windowMaximized.toString()
            p["trayHintShown"] = v.trayHintShown.toString()
            p["autostartOffered"] = v.autostartOffered.toString()
            p["seenVersion"] = v.seenVersion
            p["profileUpdatedAt"] = v.profileUpdatedAt.toString()
            p["profileDirty"] = v.profileDirty.toString()
            file.parentFile?.mkdirs()
            // Сначала во временный файл, потом подмена: обрыв питания не оставит настройки пустыми.
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.outputStream().use { out -> out.writer(Charsets.UTF_8).also { p.store(it, "Nova for Windows") }.flush() }
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }.onFailure { Logger.w("Settings", "Настройки не сохранились", it) }
    }

    private fun load(): Values = runCatching {
        if (!file.exists()) return Values()
        val p = Properties()
        file.inputStream().use { p.load(it.reader(Charsets.UTF_8)) }
        val d = Values()
        Values(
            assistantName = p.getProperty("assistantName")?.ifBlank { null } ?: d.assistantName,
            userName = p.getProperty("userName").orEmpty(),
            city = p.getProperty("city").orEmpty(),
            persona = p.getProperty("persona") ?: d.persona,
            darkTheme = p.getProperty("darkTheme")?.toBooleanStrictOrNull(),
            aiEnabled = p.getProperty("aiEnabled")?.toBooleanStrictOrNull() ?: d.aiEnabled,
            aiProvider = p.getProperty("aiProvider") ?: d.aiProvider,
            aiModel = p.getProperty("aiModel").orEmpty(),
            aiEndpoint = p.getProperty("aiEndpoint").orEmpty(),
            localModelId = p.getProperty("localModelId").orEmpty(),
            localModelOn = p.getProperty("localModelOn")?.toBooleanStrictOrNull() ?: d.localModelOn,
            voiceReplies = p.getProperty("voiceReplies")?.toBooleanStrictOrNull() ?: d.voiceReplies,
            speechRate = p.getProperty("speechRate")?.toIntOrNull()?.coerceIn(-10, 10) ?: 0,
            voiceName = p.getProperty("voiceName").orEmpty(),
            dialogMode = p.getProperty("dialogMode")?.toBooleanStrictOrNull() ?: d.dialogMode,
            wakeWord = p.getProperty("wakeWord")?.toBooleanStrictOrNull() ?: d.wakeWord,
            widgetOn = p.getProperty("widgetOn")?.toBooleanStrictOrNull() ?: d.widgetOn,
            widgetX = p.getProperty("widgetX")?.toIntOrNull(),
            widgetY = p.getProperty("widgetY")?.toIntOrNull(),
            webMode = p.getProperty("webMode") ?: d.webMode,
            voiceMode = p.getProperty("voiceMode")?.takeIf { it == "nova" || it == "windows" } ?: d.voiceMode,
            novaVoice = p.getProperty("novaVoice")?.ifBlank { null } ?: d.novaVoice,
            novaSpeed = p.getProperty("novaSpeed")?.toIntOrNull()?.coerceIn(70, 150) ?: d.novaSpeed,
            microphone = p.getProperty("microphone").orEmpty(),
            speaker = p.getProperty("speaker").orEmpty(),
            accent = p.getProperty("accent")?.ifBlank { null } ?: d.accent,
            reminderPopup = p.getProperty("reminderPopup")?.toBooleanStrictOrNull() ?: d.reminderPopup,
            reminderSound = p.getProperty("reminderSound")?.toBooleanStrictOrNull() ?: d.reminderSound,
            windowWidth = p.getProperty("windowWidth")?.toIntOrNull()?.coerceIn(960, 8000) ?: d.windowWidth,
            windowHeight = p.getProperty("windowHeight")?.toIntOrNull()?.coerceIn(640, 8000) ?: d.windowHeight,
            windowX = p.getProperty("windowX")?.toIntOrNull(),
            windowY = p.getProperty("windowY")?.toIntOrNull(),
            windowMaximized = p.getProperty("windowMaximized")?.toBooleanStrictOrNull() ?: false,
            trayHintShown = p.getProperty("trayHintShown")?.toBooleanStrictOrNull() ?: false,
            autostartOffered = p.getProperty("autostartOffered")?.toBooleanStrictOrNull() ?: false,
            seenVersion = p.getProperty("seenVersion").orEmpty(),
            profileUpdatedAt = p.getProperty("profileUpdatedAt")?.toLongOrNull() ?: 0L,
            profileDirty = p.getProperty("profileDirty")?.toBooleanStrictOrNull() ?: false,
        )
    }.getOrDefault(Values())
}
