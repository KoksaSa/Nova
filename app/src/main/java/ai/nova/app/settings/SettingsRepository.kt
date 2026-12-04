package ai.nova.app.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import ai.nova.core.ai.AIProviderType
import ai.nova.core.sync.ProfileSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime

/** Как распознавать речь. */
enum class SttMode(val id: String, val title: String, val hint: String) {
    AUTO("auto", "Автоматически", "Google, а без него — офлайн на устройстве"),
    SYSTEM("system", "Системное (Google)", "Лучшее качество, обычно нужен интернет"),
    OFFLINE("offline", "Офлайн (Vosk)", "Звук не покидает телефон, качество ниже");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id }
    }
}

/** Вызов Нова кнопками громкости (через спецвозможности). */
enum class KeyTrigger(val id: String, val title: String, val hint: String) {
    NONE("none", "Выключено", "Кнопки громкости работают как обычно"),
    HOLD_VOLUME_UP("hold_up", "Удерживать «Громкость +»", "Полсекунды — и Нова слушает"),
    DOUBLE_VOLUME_DOWN("double_down", "Дважды «Громкость −»", "Два быстрых нажатия"),
    BOTH_VOLUME("both", "Обе кнопки громкости", "Нажать «+» и «−» одновременно");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: NONE
    }
}

/** Пауза, после которой фраза считается законченной. */
enum class SpeechPause(val id: String, val title: String, val hint: String, val millis: Long) {
    SHORT("short", "Короткая", "Быстрый ответ, для коротких команд", 1200),
    NORMAL("normal", "Обычная", "Можно чуть задуматься посреди фразы", 2000),
    LONG("long", "Длинная", "Для длинных фраз и неторопливой речи", 3500);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

/** Цвет Нова: акцент интерфейса и сферы. [glow] — второй цвет сферы (переливы, прослушивание). */
enum class AccentColor(val id: String, val title: String, val light: Long, val dark: Long, val glow: Long) {
    INDIGO("indigo", "Индиго", 0xFF6366F1, 0xFF8B8DFF, 0xFF2DD4BF),
    GREEN("green", "Зелёный", 0xFF16A34A, 0xFF4ADE80, 0xFFA3E635),
    SKY("sky", "Голубой", 0xFF0284C7, 0xFF7DD3FC, 0xFF22D3EE),
    WHITE("white", "Белый", 0xFF52525B, 0xFFF4F4F5, 0xFFBAE6FD),
    PURPLE("purple", "Фиолетовый", 0xFF9333EA, 0xFFC084FC, 0xFFF0ABFC),
    RED("red", "Красный", 0xFFDC2626, 0xFFF87171, 0xFFFB923C),
    PINK("pink", "Розовый", 0xFFDB2777, 0xFFF9A8D4, 0xFFC4B5FD),
    YELLOW("yellow", "Жёлтый", 0xFFCA8A04, 0xFFFDE047, 0xFFFB923C),
    ORANGE("orange", "Оранжевый", 0xFFEA580C, 0xFFFDBA74, 0xFFFACC15),
    TEAL("teal", "Бирюзовый", 0xFF0F766E, 0xFF5EEAD4, 0xFF2DD4BF);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: TEAL
    }
}

enum class ThemeMode(val id: String, val title: String) {
    SYSTEM("system", "Как в системе"), LIGHT("light", "Светлая"), DARK("dark", "Тёмная");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/**
 * Что делать с тратами, которые Нова видит в уведомлениях банковских приложений.
 */
enum class BankPushMode(val id: String, val title: String, val hint: String) {
    OFF("off", "Выключено", "Уведомления банков Нова не читает"),
    ASK("ask", "Спрашивать", "Показывает трату и ждёт подтверждения — по умолчанию"),
    AUTO("auto", "Записывать сразу", "Траты сами попадают в расходы, без вопросов");

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: ASK
    }
}

/** Вид виджета «Спросить Нова»: плашка, орб или карточка — выбирается в «Оформлении». */
/**
 * Вид виджета Нова. Вид не настройка, а отдельный виджет на рабочем столе: у каждого свой размер ячейки,
 * поэтому на столе он выглядит так же, как в предпросмотре в «Оформлении».
 */
enum class WidgetStyle(val id: String, val title: String, val hint: String) {
    PILL("pill", "Плашка", "Орб, имя и подсказка в одну строку — 3×1"),
    ORB("orb", "Орб", "Только фирменный круг с волной — 1×1"),
    CARD("card", "Карточка", "Крупная карточка с орбом, подсказкой и кнопкой — 2×2");
}

/** Настройки одного AI-провайдера. API-ключ хранится отдельно, в Keystore. */
data class ProviderSettings(val type: AIProviderType, val enabled: Boolean, val model: String, val endpoint: String) {
    val effectiveModel: String get() = model.ifBlank { type.defaultModel }
}

/** Несекретные настройки. Секреты (API-ключи, токены) — только в KeystoreSecretStore. */
data class AppSettings(
    val assistantName: String = "Нова",
    /** Порядок провайдеров = приоритет: при ошибке первого запрос уходит следующему. */
    val aiOrder: List<AIProviderType> = AIProviderType.entries.filter { !it.builtIn },
    val aiEnabled: Set<AIProviderType> = emptySet(),
    val aiModels: Map<AIProviderType, String> = emptyMap(),
    val aiEndpoints: Map<AIProviderType, String> = emptyMap(),
    /** Облачный AI выключен по умолчанию: команды понимаются локально, без интернета. */
    val useAI: Boolean = false,
    /** Отправлять тексты записей провайдеру AI для поиска по смыслу. По умолчанию выключено: личные записи не уходят наружу без вашего согласия. */
    val embeddingsEnabled: Boolean = false,
    /** Синхронизировать историю чата с облаком (при входе в аккаунт). По умолчанию выключено: заметки и задачи синхронизируются, переписка — нет. */
    val syncChat: Boolean = false,
    val ttsEnabled: Boolean = true,
    /** Щелчок, когда Нова начинает слушать. По умолчанию тихо: звук сбивал и разговор, и музыку. */
    val micSound: Boolean = false,
    /** Подсветка краёв экрана, пока Нова слушает и отвечает; работает на заблокированном экране. */
    val edgeGlow: Boolean = false,
    /** Уведомления Нова: траты из пушей банков, сводки, результаты. Будильники и напоминания звонят всегда. */
    val notificationsEnabled: Boolean = true,
    /** Зачитывать обычные напоминания вслух при срабатывании. */
    val speakReminders: Boolean = false,
    /** Озвучивать напоминания только в наушниках. */
    val speakRemindersHeadphonesOnly: Boolean = false,
    /** Озвучивать напоминания только когда экран заблокирован. */
    val speakRemindersWhenLocked: Boolean = false,
    val speechRate: Float = 1.0f,
    /** Высота голоса (1.0 — как задумал синтезатор). */
    val speechPitch: Float = 1.0f,
    /** Громкость встроенного голоса Нова (1.0 — полная; громкость телефона не меняется). */
    val speechVolume: Float = 1.0f,
    /** Свои ударения для голоса Нова: «Са́нька» или «С+анька», по слову на строку. */
    val speechStress: String = "",
    /** Имя голоса синтезатора; пусто — голос по умолчанию для русского. */
    val voiceName: String = "",
    /** Синтезатор речи (пакет движка); пусто — системный по умолчанию. */
    val ttsEngine: String = "",
    /** Синтезатор с русским, найденный Нова автоматически. */
    val ttsAutoEngine: String = "",
    /** Кто говорит: auto — встроенный «Голос Нова», если скачан, иначе проверенный синтезатор телефона. */
    val voiceMode: String = "auto",
    /** Встроенный голос: denis (по умолчанию, лицензия CC0), dmitri, irina, ruslan. */
    val novaVoice: String = ai.nova.app.voice.NovaVoiceModels.DEFAULT,
    /** Как зовут пользователя («называй меня …»). */
    val userName: String = "",
    /** Город для погоды, если геолокация недоступна. */
    val city: String = "",
    val wakeWordEnabled: Boolean = false,
    val dialogModeEnabled: Boolean = true,
    val sttMode: SttMode = SttMode.AUTO,
    /** Сколько ждать тишины, прежде чем считать фразу законченной. */
    val speechPause: SpeechPause = SpeechPause.NORMAL,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val accent: AccentColor = AccentColor.TEAL,
    /** Сама скачивать и ставить новые версии. */
    val autoUpdate: Boolean = true,
    /** Получать бета-версии. */
    /** «Облако Нова»: свободный разговор через сервер Нова после входа в аккаунт. */
    val novaCloud: Boolean = true,
    /** Разрешено ли вообще пользоваться Нова на заблокированном экране. */
    val lockScreenEnabled: Boolean = true,
    val lockPolicy: ai.nova.core.assistant.LockPolicy = ai.nova.core.assistant.LockPolicy(),
    /** Явные решения пользователя: пакет → можно ли Нова открывать приложение. */
    val appAccess: Map<String, Boolean> = emptyMap(),
    /** Обычные (не финансовые и не личные) приложения разрешены, пока пользователь не запретит. */
    val autoAllowApps: Boolean = true,
    val keyTrigger: KeyTrigger = KeyTrigger.NONE,
    /** Вход в приложение по отпечатку/лицу/PIN-коду телефона. */
    val appLock: Boolean = false,
    /** Скрывать содержимое в «недавних» и запрещать скриншоты и запись экрана. */
    val secureScreen: Boolean = false,
    /** Разрешено отправлять текст экрана чужих приложений облачному AI («перескажи экран», «переведи экран»). */
    val screenAiConsent: Boolean = false,
    /** Каждое утро — уведомление с планом на день. */
    val morningBrief: Boolean = true,
    /** В 21:00 — итоги дня (по умолчанию выключено). */
    val eveningBrief: Boolean = false,
    /** Какие блоки включать в сводки; выключенный блок не озвучивается. */
    val briefBlocks: Set<String> = ai.nova.core.health.BriefBlocks.ALL,
    /** Где искать видео: youtube, vk, rutube; пусто — спросим один раз при первом поиске. */
    val videoPlatform: String = "",
    /** Перебивать Нову голосом: любая речь останавливает озвучку (слово «стоп» работает всегда). */
    val bargeIn: Boolean = true,
    /** Карты для маршрутов: google, yandex, 2gis; пусто — те, что выбраны в системе для ссылок geo:. */
    val mapsApp: String = "",
    /** Где искать в интернете: yandex, google, duckduckgo; пусто — Яндекс по умолчанию. */
    val searchEngine: String = "",
    /** Где включать музыку: имя MusicApp; пусто — спросим один раз и запомним. */
    val musicApp: String = "",
    /** Маркетплейсы для покупок: "wb", "ozon" через запятую; пусто — обе площадки. */
    val shoppingMarketplaces: String = "",
    /** Новости: регион — world, country или city. */
    val newsScope: String = "world",
    /** Как пользоваться интернетом: auto — сначала свои знания, research — с проверкой, off — без поиска. */
    val webMode: String = "auto",
    /** Город для новостей (если выбран регион «Город»); пусто — город из настроек. */
    val newsCity: String = "",
    /** Рубрики новостей через запятую: main, economy, tech, science, sport, culture, health. */
    val newsTopics: String = "main",
    /** Помнить размеры и любимые бренды для покупок — долгосрочная память Нова, только на телефоне. */
    val shoppingMemory: Boolean = true,
    /** По воскресеньям в 19:00 — итоги недели (по умолчанию выключено). */
    val weeklyReview: Boolean = false,
    /** Шаги и сон брать с телефона (Health Connect или счётчик шагов) — только по согласию и только локально. */
    val healthSync: Boolean = false,
    /** Характер Нова: caring / business / playful. */
    val persona: String = "caring",
    /** Постоянное уведомление с полем быстрого ввода («кофе 250»). */
    val quickInput: Boolean = false,
    /** Траты из пушей банков: выключено, спрашивать или записывать сразу. */
    val bankPushes: BankPushMode = BankPushMode.ASK,
    val supabaseUrlOverride: String = "",
    /** Google Таблица: ID листа и адрес веб-приложения Apps Script. Код доступа хранится в Keystore. */
    val sheetsId: String = "",
    val sheetsWebAppUrl: String = "",
    /** Отправлять изменения в таблицу сама, без нажатия кнопки. */
    val sheetsAutoSync: Boolean = false,
    /** Когда последний раз синхронизировались с таблицей (миллисекунды). */
    val sheetsLastSyncAt: Long = 0,
    /** Дублировать напоминания в календарь телефона (и через него — в Google Календарь). */
    val calendarMirror: Boolean = false,
    /** Выбранный календарь; пусто — первый календарь Google. */
    val calendarId: String = "",
    val localOnly: Boolean = false,
    val onboardingDone: Boolean = false,
    val profileUpdatedAt: Long = 0,
    val profileDirty: Boolean = false,
) {
    fun provider(type: AIProviderType) = ProviderSettings(type, type in aiEnabled, aiModels[type].orEmpty(), aiEndpoints[type].orEmpty())
    val providers: List<ProviderSettings> get() = aiOrder.map { provider(it) }
    val activeProviders: List<ProviderSettings> get() = providers.filter { it.enabled }
    /** Основной провайдер — первый включённый. */
    val primaryProvider: ProviderSettings? get() = activeProviders.firstOrNull()
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "nova_settings")

class SettingsRepository(context: Context, scope: CoroutineScope) : ProfileSync {
    private val store = context.applicationContext.dataStore

    private object K {
        val name = stringPreferencesKey("assistant_name")
        // Устаревшие ключи одного провайдера — читаются для миграции.
        val legacyProvider = stringPreferencesKey("ai_provider")
        val legacyModel = stringPreferencesKey("ai_model")
        val legacyEndpoint = stringPreferencesKey("ai_endpoint")
        val aiOrder = stringPreferencesKey("ai_order")
        val aiEnabled = stringPreferencesKey("ai_enabled")
        fun model(t: AIProviderType) = stringPreferencesKey("ai_model_${t.id}")
        fun endpoint(t: AIProviderType) = stringPreferencesKey("ai_endpoint_${t.id}")
        val useAI = booleanPreferencesKey("use_ai")
        val embeddings = booleanPreferencesKey("embeddings")
        val syncChat = booleanPreferencesKey("sync_chat")
        val tts = booleanPreferencesKey("tts")
        val micSound = booleanPreferencesKey("mic_sound")
        val edgeGlow = booleanPreferencesKey("edge_glow")
        val notifications = booleanPreferencesKey("notifications")
        val speakReminders = booleanPreferencesKey("speak_reminders")
        val speakRemindersHeadphones = booleanPreferencesKey("speak_reminders_headphones_only")
        val speakRemindersLocked = booleanPreferencesKey("speak_reminders_when_locked")
        val rate = floatPreferencesKey("speech_rate")
        val wake = booleanPreferencesKey("wake_word")
        val dialog = booleanPreferencesKey("dialog_mode")
        val legacyOfflineStt = booleanPreferencesKey("offline_stt")
        val sttMode = stringPreferencesKey("stt_mode")
        val theme = stringPreferencesKey("theme")
        val dynamicColor = booleanPreferencesKey("dynamic_color")
        val accent = stringPreferencesKey("accent")
        val speechPause = stringPreferencesKey("speech_pause")
        val secureScreen = booleanPreferencesKey("secure_screen")
        val screenAiConsent = booleanPreferencesKey("screen_ai_consent")
        val morningBrief = booleanPreferencesKey("morning_brief")
        val eveningBrief = booleanPreferencesKey("evening_brief")
        val briefBlocks = stringPreferencesKey("brief_blocks")
        val videoPlatform = stringPreferencesKey("video_platform")
        val bargeIn = booleanPreferencesKey("barge_in")
        val healthSync = booleanPreferencesKey("health_sync")
        val mapsApp = stringPreferencesKey("maps_app")
        val searchEngine = stringPreferencesKey("search_engine")
        val musicApp = stringPreferencesKey("music_app")
        val shoppingMarketplaces = stringPreferencesKey("shopping_marketplaces")
        val newsScope = stringPreferencesKey("news_scope")
        val webMode = stringPreferencesKey("web_mode")
        val newsCity = stringPreferencesKey("news_city")
        val newsTopics = stringPreferencesKey("news_topics")
        val shoppingMemory = booleanPreferencesKey("shopping_memory")
        val weeklyReview = booleanPreferencesKey("weekly_review")
        val persona = stringPreferencesKey("persona")
        val quickInput = booleanPreferencesKey("quick_input")
        val bankPushes = stringPreferencesKey("bank_pushes")
        val pitch = floatPreferencesKey("speech_pitch")
        val volume = floatPreferencesKey("speech_volume")
        val speechStress = stringPreferencesKey("speech_stress")
        val voice = stringPreferencesKey("voice_name")
        val ttsEngine = stringPreferencesKey("tts_engine")
        val ttsAutoEngine = stringPreferencesKey("tts_auto_engine")
        val voiceMode = stringPreferencesKey("voice_mode")
        val novaVoice = stringPreferencesKey("nova_voice")
        val userName = stringPreferencesKey("user_name")
        val city = stringPreferencesKey("city")
        val autoUpdate = booleanPreferencesKey("auto_update")
        val novaCloud = booleanPreferencesKey("nova_cloud")
        val lockEnabled = booleanPreferencesKey("lock_enabled")
        val lockCreate = booleanPreferencesKey("lock_create")
        val lockBasic = booleanPreferencesKey("lock_basic")
        val lockCalls = booleanPreferencesKey("lock_calls")
        val lockView = booleanPreferencesKey("lock_view")
        val lockEdit = booleanPreferencesKey("lock_edit")
        val lockApps = booleanPreferencesKey("lock_apps")
        val appsAllowed = stringPreferencesKey("apps_allowed")
        val appsBlocked = stringPreferencesKey("apps_blocked")
        val autoAllowApps = booleanPreferencesKey("apps_auto_allow")
        val keyTrigger = stringPreferencesKey("key_trigger")
        val appLock = booleanPreferencesKey("app_lock")
        val supabaseUrl = stringPreferencesKey("supabase_url")
        val sheetsId = stringPreferencesKey("sheets_id")
        val sheetsWebAppUrl = stringPreferencesKey("sheets_webapp_url")
        val sheetsAutoSync = booleanPreferencesKey("sheets_auto_sync")
        val sheetsLastSyncAt = longPreferencesKey("sheets_last_sync_at")
        val calendarMirror = booleanPreferencesKey("calendar_mirror")
        val calendarId = stringPreferencesKey("calendar_id")
        val localOnly = booleanPreferencesKey("local_only")
        val onboarding = booleanPreferencesKey("onboarding_done")
        val profileUpdated = longPreferencesKey("profile_updated_at")
        val profileDirty = booleanPreferencesKey("profile_dirty")
    }

    private val _loaded = MutableStateFlow(false)
    /** Настройки прочитаны с диска (до этого [settings] содержит значения по умолчанию). */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    val settings: StateFlow<AppSettings> = store.data.map { it.toSettings() }
        .onEach { _loaded.value = true }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    /** Актуальные настройки прямо из хранилища (не ждёт первой эмиссии StateFlow). */
    suspend fun current(): AppSettings = store.data.first().toSettings()

    private fun Preferences.order(): List<AIProviderType> {
        val saved = this[K.aiOrder]?.split(',')?.mapNotNull { AIProviderType.fromIdOrNull(it) }.orEmpty()
        val legacy = AIProviderType.fromIdOrNull(this[K.legacyProvider])
        val head = saved.ifEmpty { listOfNotNull(legacy) }
        return (head + AIProviderType.entries).distinct().filter { !it.builtIn }
    }

    private fun Preferences.enabled(): Set<AIProviderType> {
        this[K.aiEnabled]?.let { csv -> return csv.split(',').mapNotNull { AIProviderType.fromIdOrNull(it) }.toSet() }
        // Миграция с версии с одним провайдером: он остаётся включённым.
        return setOfNotNull(AIProviderType.fromIdOrNull(this[K.legacyProvider]))
    }

    private fun Preferences.toSettings(): AppSettings {
        val p = this
        val legacy = AIProviderType.fromIdOrNull(p[K.legacyProvider])
        val models = AIProviderType.entries.associateWith { t ->
            p[K.model(t)] ?: (if (t == legacy) p[K.legacyModel] else null).orEmpty()
        }.filterValues { it.isNotBlank() }
        val endpoints = AIProviderType.entries.associateWith { t ->
            p[K.endpoint(t)] ?: (if (t == legacy) p[K.legacyEndpoint] else null).orEmpty()
        }.filterValues { it.isNotBlank() }
        return AppSettings(
            assistantName = p[K.name]?.takeIf { it.isNotBlank() } ?: "Нова",
            aiOrder = p.order(),
            aiEnabled = p.enabled(),
            aiModels = models,
            aiEndpoints = endpoints,
            useAI = p[K.useAI] ?: false,
            embeddingsEnabled = p[K.embeddings] ?: false,
            syncChat = p[K.syncChat] ?: false,
            ttsEnabled = p[K.tts] ?: true,
            micSound = p[K.micSound] ?: false,
            edgeGlow = p[K.edgeGlow] ?: false,
            notificationsEnabled = p[K.notifications] ?: true,
            speakReminders = p[K.speakReminders] ?: false,
            speakRemindersHeadphonesOnly = p[K.speakRemindersHeadphones] ?: false,
            speakRemindersWhenLocked = p[K.speakRemindersLocked] ?: false,
            speechRate = p[K.rate] ?: 1.0f,
            speechPitch = p[K.pitch] ?: 1.0f,
            speechVolume = p[K.volume] ?: 1.0f,
            speechStress = p[K.speechStress] ?: "",
            voiceName = p[K.voice].orEmpty(),
            ttsEngine = p[K.ttsEngine].orEmpty(),
            ttsAutoEngine = p[K.ttsAutoEngine].orEmpty(),
            voiceMode = p[K.voiceMode] ?: "auto",
            novaVoice = p[K.novaVoice] ?: ai.nova.app.voice.NovaVoiceModels.DEFAULT,
            userName = p[K.userName].orEmpty(),
            city = p[K.city].orEmpty(),
            wakeWordEnabled = p[K.wake] ?: false,
            dialogModeEnabled = p[K.dialog] ?: true,
            sttMode = SttMode.fromId(p[K.sttMode]) ?: if (p[K.legacyOfflineStt] == true) SttMode.OFFLINE else SttMode.AUTO,
            themeMode = ThemeMode.fromId(p[K.theme]),
            dynamicColor = p[K.dynamicColor] ?: false,
            accent = AccentColor.fromId(p[K.accent]),
            speechPause = SpeechPause.fromId(p[K.speechPause]),
            secureScreen = p[K.secureScreen] ?: false,
            screenAiConsent = p[K.screenAiConsent] ?: false,
            morningBrief = p[K.morningBrief] ?: true,
            eveningBrief = p[K.eveningBrief] ?: false,
            briefBlocks = ai.nova.core.health.BriefBlocks.parse(p[K.briefBlocks]),
            videoPlatform = p[K.videoPlatform].orEmpty(),
            bargeIn = p[K.bargeIn] ?: true,
            healthSync = p[K.healthSync] ?: false,
            mapsApp = p[K.mapsApp].orEmpty(),
            searchEngine = p[K.searchEngine].orEmpty(),
            musicApp = p[K.musicApp].orEmpty(),
            shoppingMarketplaces = p[K.shoppingMarketplaces].orEmpty(),
            newsScope = p[K.newsScope] ?: "world",
            webMode = p[K.webMode] ?: "auto",
            newsCity = p[K.newsCity].orEmpty(),
            newsTopics = p[K.newsTopics] ?: "main",
            shoppingMemory = p[K.shoppingMemory] ?: true,
            weeklyReview = p[K.weeklyReview] ?: false,
            persona = p[K.persona] ?: "caring",
            quickInput = p[K.quickInput] ?: false,
            bankPushes = BankPushMode.fromId(p[K.bankPushes]),
            autoUpdate = p[K.autoUpdate] ?: true,
            novaCloud = p[K.novaCloud] ?: true,
            lockScreenEnabled = p[K.lockEnabled] ?: true,
            lockPolicy = ai.nova.core.assistant.LockPolicy(
                create = p[K.lockCreate] ?: true, basicDevice = p[K.lockBasic] ?: true, calls = p[K.lockCalls] ?: true,
                view = p[K.lockView] ?: false, edit = p[K.lockEdit] ?: false, apps = p[K.lockApps] ?: false,
            ),
            appAccess = p[K.appsAllowed].orEmpty().split('|').filter { it.isNotBlank() }.associateWith { true } +
                p[K.appsBlocked].orEmpty().split('|').filter { it.isNotBlank() }.associateWith { false },
            autoAllowApps = p[K.autoAllowApps] ?: true,
            keyTrigger = KeyTrigger.fromId(p[K.keyTrigger]),
            appLock = p[K.appLock] ?: false,
            supabaseUrlOverride = p[K.supabaseUrl].orEmpty(),
            sheetsId = p[K.sheetsId].orEmpty(),
            sheetsWebAppUrl = p[K.sheetsWebAppUrl].orEmpty(),
            sheetsAutoSync = p[K.sheetsAutoSync] ?: false,
            sheetsLastSyncAt = p[K.sheetsLastSyncAt] ?: 0,
            calendarMirror = p[K.calendarMirror] ?: false,
            calendarId = p[K.calendarId].orEmpty(),
            localOnly = p[K.localOnly] ?: false,
            onboardingDone = p[K.onboarding] ?: false,
            profileUpdatedAt = p[K.profileUpdated] ?: 0,
            profileDirty = p[K.profileDirty] ?: false,
        )
    }

    private fun MutablePreferences.touchProfile() {
        this[K.profileUpdated] = System.currentTimeMillis()
        this[K.profileDirty] = true
    }

    private fun MutablePreferences.saveOrder(order: List<AIProviderType>) {
        this[K.aiOrder] = order.joinToString(",") { it.id }
    }

    private fun MutablePreferences.saveEnabled(enabled: Set<AIProviderType>) {
        this[K.aiEnabled] = enabled.joinToString(",") { it.id }
    }

    suspend fun setAssistantName(name: String) {
        store.edit { p ->
            p[K.name] = name.trim().take(40)
            p.touchProfile()
        }
    }

    suspend fun setProviderEnabled(type: AIProviderType, enabled: Boolean) {
        store.edit { p ->
            val set = p.enabled().toMutableSet()
            if (enabled) set += type else set -= type
            p.saveEnabled(set)
            p.saveOrder(p.order())
            p.touchProfile()
        }
    }

    /** Поднять/опустить провайдера в списке приоритета. */
    suspend fun moveProvider(type: AIProviderType, delta: Int) {
        store.edit { p ->
            val order = p.order().toMutableList()
            val from = order.indexOf(type)
            val to = (from + delta).coerceIn(0, order.lastIndex)
            if (from < 0 || from == to) return@edit
            order.removeAt(from)
            order.add(to, type)
            p.saveOrder(order)
            p.saveEnabled(p.enabled())
            p.touchProfile()
        }
    }

    suspend fun setProviderConfig(type: AIProviderType, model: String, endpoint: String) {
        store.edit { p ->
            p[K.model(type)] = model.trim()
            p[K.endpoint(type)] = endpoint.trim()
            p.saveEnabled(p.enabled())
            p.touchProfile()
        }
    }

    suspend fun setUseAI(v: Boolean) = store.edit { it[K.useAI] = v }
    suspend fun setEmbeddings(v: Boolean) = store.edit { it[K.embeddings] = v }
    suspend fun setSyncChat(v: Boolean) = store.edit { it[K.syncChat] = v }
    suspend fun setTts(v: Boolean) = store.edit { it[K.tts] = v }
    suspend fun setMicSound(v: Boolean) = store.edit { it[K.micSound] = v }
    suspend fun setEdgeGlow(v: Boolean) = store.edit { it[K.edgeGlow] = v }
    suspend fun setNotifications(v: Boolean) = store.edit { it[K.notifications] = v }
    suspend fun setSpeakReminders(v: Boolean) = store.edit { it[K.speakReminders] = v }
    suspend fun setSpeakRemindersHeadphonesOnly(v: Boolean) = store.edit { it[K.speakRemindersHeadphones] = v }
    suspend fun setSpeakRemindersWhenLocked(v: Boolean) = store.edit { it[K.speakRemindersLocked] = v }
    suspend fun setSpeechRate(v: Float) = store.edit { it[K.rate] = v.coerceIn(0.5f, 2f) }
    suspend fun setWakeWord(v: Boolean) = store.edit { it[K.wake] = v }
    suspend fun setDialogMode(v: Boolean) = store.edit { it[K.dialog] = v }
    suspend fun setSttMode(v: SttMode) = store.edit { it[K.sttMode] = v.id }
    suspend fun setTheme(v: ThemeMode) = store.edit { it[K.theme] = v.id }
    suspend fun setDynamicColor(v: Boolean) = store.edit { it[K.dynamicColor] = v }
    /** Свой цвет Нова выключает «цвета обоев» — иначе выбор не был бы виден. */
    suspend fun setAccent(v: AccentColor) = store.edit { it[K.accent] = v.id; it[K.dynamicColor] = false }
    suspend fun setMorningBrief(v: Boolean) = store.edit { it[K.morningBrief] = v }
    suspend fun setEveningBrief(v: Boolean) = store.edit { it[K.eveningBrief] = v }
    suspend fun setBriefBlocks(v: Set<String>) = store.edit { it[K.briefBlocks] = ai.nova.core.health.BriefBlocks.store(v) }
    suspend fun setVideoPlatform(id: String) = store.edit { it[K.videoPlatform] = id }
    suspend fun setBargeIn(v: Boolean) = store.edit { it[K.bargeIn] = v }
    suspend fun setHealthSync(v: Boolean) = store.edit { it[K.healthSync] = v }
    suspend fun setMapsApp(id: String) = store.edit { it[K.mapsApp] = id }
    suspend fun setSearchEngine(id: String) = store.edit { it[K.searchEngine] = id }
    suspend fun setMusicApp(id: String) = store.edit { it[K.musicApp] = id }
    suspend fun setShoppingMarketplaces(v: String) = store.edit { it[K.shoppingMarketplaces] = v }
    suspend fun setShoppingMemory(v: Boolean) = store.edit { it[K.shoppingMemory] = v }
    suspend fun setNewsScope(v: String) = store.edit { it[K.newsScope] = v }
    suspend fun setWebMode(v: String) = store.edit { it[K.webMode] = v }
    suspend fun setNewsCity(v: String) = store.edit { it[K.newsCity] = v }
    suspend fun setNewsTopics(v: String) = store.edit { it[K.newsTopics] = v }
    suspend fun setWeeklyReview(v: Boolean) = store.edit { it[K.weeklyReview] = v }
    suspend fun setPersona(v: String) = store.edit { it[K.persona] = v }
    suspend fun setQuickInput(v: Boolean) = store.edit { it[K.quickInput] = v }
    suspend fun setBankPushes(v: BankPushMode) = store.edit { it[K.bankPushes] = v.id }
    suspend fun setSecureScreen(v: Boolean) = store.edit { it[K.secureScreen] = v }
    suspend fun setScreenAiConsent(v: Boolean) = store.edit { it[K.screenAiConsent] = v }
    suspend fun setSpeechPause(v: SpeechPause) = store.edit { it[K.speechPause] = v.id }
    suspend fun setSpeechPitch(v: Float) = store.edit { it[K.pitch] = v.coerceIn(0.5f, 2f) }
    suspend fun setSpeechVolume(v: Float) = store.edit { it[K.volume] = v.coerceIn(0.1f, 1f) }
    suspend fun setSpeechStress(v: String) = store.edit { it[K.speechStress] = v.take(4000) }
    suspend fun setVoiceName(v: String) = store.edit { it[K.voice] = v }
    /** Смена движка сбрасывает голос: имена голосов у движков разные. */
    suspend fun setTtsEngine(v: String) = store.edit { it[K.ttsEngine] = v; it[K.voice] = "" }
    suspend fun setTtsAutoEngine(v: String) = store.edit { it[K.ttsAutoEngine] = v }
    suspend fun setVoiceMode(v: String) = store.edit { it[K.voiceMode] = v }
    suspend fun setNovaVoice(v: String) = store.edit { it[K.novaVoice] = v }
    suspend fun setUserName(v: String) = store.edit { it[K.userName] = v.trim().take(40) }
    suspend fun setCity(v: String) = store.edit { it[K.city] = v.trim().take(60) }
    suspend fun setVoiceStyle(pitch: Float, rate: Float) = store.edit { it[K.pitch] = pitch.coerceIn(0.5f, 2f); it[K.rate] = rate.coerceIn(0.5f, 2f) }
    suspend fun setAutoUpdate(v: Boolean) = store.edit { it[K.autoUpdate] = v }
    suspend fun setNovaCloud(v: Boolean) = store.edit { it[K.novaCloud] = v }
    suspend fun setLockScreenEnabled(v: Boolean) = store.edit { it[K.lockEnabled] = v }
    suspend fun setLockPolicy(v: ai.nova.core.assistant.LockPolicy) = store.edit {
        it[K.lockCreate] = v.create; it[K.lockBasic] = v.basicDevice; it[K.lockCalls] = v.calls
        it[K.lockView] = v.view; it[K.lockEdit] = v.edit; it[K.lockApps] = v.apps
    }
    suspend fun setAppAccess(pkg: String, allowed: Boolean) = store.edit { p ->
        val allowedSet = p[K.appsAllowed].orEmpty().split('|').filter { it.isNotBlank() }.toMutableSet()
        val blockedSet = p[K.appsBlocked].orEmpty().split('|').filter { it.isNotBlank() }.toMutableSet()
        if (allowed) { allowedSet += pkg; blockedSet -= pkg } else { blockedSet += pkg; allowedSet -= pkg }
        p[K.appsAllowed] = allowedSet.joinToString("|")
        p[K.appsBlocked] = blockedSet.joinToString("|")
    }
    suspend fun setAutoAllowApps(v: Boolean) = store.edit { it[K.autoAllowApps] = v }
    suspend fun setKeyTrigger(v: KeyTrigger) = store.edit { it[K.keyTrigger] = v.id }
    suspend fun setAppLock(v: Boolean) = store.edit { it[K.appLock] = v }
    suspend fun setSupabaseUrl(v: String) = store.edit { it[K.supabaseUrl] = v.trim() }
    suspend fun setSheetsId(v: String) = store.edit { it[K.sheetsId] = v.trim() }
    suspend fun setSheetsWebAppUrl(v: String) = store.edit { it[K.sheetsWebAppUrl] = v.trim() }
    suspend fun setSheetsAutoSync(v: Boolean) = store.edit { it[K.sheetsAutoSync] = v }
    suspend fun setSheetsLastSyncAt(v: Long) = store.edit { it[K.sheetsLastSyncAt] = v }
    suspend fun setCalendarMirror(v: Boolean) = store.edit { it[K.calendarMirror] = v }
    suspend fun setCalendarId(v: String) = store.edit { it[K.calendarId] = v.trim() }
    suspend fun setLocalOnly(v: Boolean) = store.edit { it[K.localOnly] = v }
    suspend fun setOnboardingDone(v: Boolean) = store.edit { it[K.onboarding] = v }

    // --- ProfileSync: общий профиль для всех устройств пользователя (без API-ключей) ---
    // В облаке хранится основной провайдер; остальные настраиваются на каждом устройстве.

    override suspend fun local(): JsonObject? {
        val s = current()
        val primary = s.primaryProvider ?: s.provider(s.aiOrder.first())
        return buildJsonObject {
            put("assistant_name", s.assistantName)
            put("ai_provider", primary.type.id)
            put("ai_model", primary.model)
            put("ai_endpoint", primary.endpoint)
            put("updated_at", Instant.ofEpochMilli(s.profileUpdatedAt.coerceAtLeast(1)).toString())
        }
    }

    override suspend fun localUpdatedAt(): Instant? = current().profileUpdatedAt.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) }
    override suspend fun isDirty(): Boolean = current().profileDirty

    override suspend fun applyRemote(profile: JsonObject) {
        fun s(k: String) = (profile[k] as? JsonPrimitive)?.contentOrNull
        val updated = s("updated_at")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: System.currentTimeMillis()
        store.edit { p ->
            s("assistant_name")?.takeIf { it.isNotBlank() }?.let { p[K.name] = it }
            AIProviderType.fromIdOrNull(s("ai_provider"))?.let { type ->
                // Основной провайдер из профиля — первым в списке; остальные включённые остаются запасными.
                p.saveOrder(listOf(type) + p.order().filter { it != type })
                val enabled = p.enabled()
                p.saveEnabled(if (enabled.isEmpty()) enabled else enabled + type)
                p[K.model(type)] = s("ai_model").orEmpty()
                p[K.endpoint(type)] = s("ai_endpoint").orEmpty()
            }
            p[K.profileUpdated] = updated
            p[K.profileDirty] = false
        }
    }

    override suspend fun markSynced(updatedAt: Instant) {
        store.edit { p ->
            if ((p[K.profileUpdated] ?: 0) <= updatedAt.toEpochMilli()) p[K.profileDirty] = false
        }
    }
}
