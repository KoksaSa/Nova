package ai.nova.desktop

import ai.nova.core.ai.AIConfig
import ai.nova.core.ai.AIException
import ai.nova.core.ai.AIProvider
import ai.nova.core.ai.AIProviderFactory
import ai.nova.core.ai.AIProviderType
import ai.nova.core.ai.AIRequest
import ai.nova.core.ai.ChatMessage
import ai.nova.core.assistant.ActionExecutor
import ai.nova.core.assistant.AssistantEngine
import ai.nova.core.assistant.AssistantReply
import ai.nova.core.assistant.AssistantSettings
import ai.nova.core.assistant.ConversationContext
import ai.nova.core.assistant.InputSource
import ai.nova.core.assistant.Persona
import ai.nova.core.assistant.QuickAdd
import ai.nova.core.assistant.ReminderScheduler
import ai.nova.core.assistant.TargetResolver
import ai.nova.core.auth.AuthManager
import ai.nova.core.auth.AuthState
import ai.nova.core.auth.DeviceLinkClient
import ai.nova.core.auth.SupabaseAuthClient
import ai.nova.core.backup.BackupService
import ai.nova.core.data.LocalStore
import ai.nova.core.db.NovaDatabase
import ai.nova.core.health.Habits
import ai.nova.core.model.Reminder
import ai.nova.core.remote.PostgrestRemote
import ai.nova.core.remote.RemoteDataSource
import ai.nova.core.search.SearchService
import ai.nova.core.skills.SkillHost
import ai.nova.core.skills.Skills
import ai.nova.core.sync.SyncEngine
import ai.nova.core.sync.SyncStatus
import ai.nova.core.util.Logger
import ai.nova.core.util.SystemTimeSource
import ai.nova.desktop.llm.LocalLlm
import ai.nova.desktop.llm.LocalModel
import ai.nova.desktop.llm.LocalModels
import ai.nova.desktop.voice.VoiceController
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Properties

/**
 * Всё, что нужно клиенту для Windows: база на компьютере, тот же движок Нова, что и на телефоне,
 * облачный AI (ключ зашифрован DPAPI), голос, команды компьютеру и напоминания в трее.
 */
class DesktopContainer(val dataDir: File = defaultDataDir()) {
    init { dataDir.mkdirs() }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val time = SystemTimeSource()
    val settings = DesktopSettings(File(dataDir, "settings.properties"))
    val secrets = SecretStore(File(dataDir, "secrets.properties"))

    // WAL: чтение (экраны) не ждёт записи (ответ Нова); busy_timeout — вместо «database is locked» подождать до 5 с.
    private val driver = JdbcSqliteDriver(
        "jdbc:sqlite:" + File(dataDir, "nova.db").absolutePath,
        Properties().apply { put("journal_mode", "WAL"); put("synchronous", "NORMAL"); put("busy_timeout", "5000") },
        NovaDatabase.Schema,
    )
    val store = LocalStore(driver, time, Dispatchers.IO)

    val http = HttpClient(Java) {
        install(HttpTimeout) { requestTimeoutMillis = 60_000; connectTimeoutMillis = 15_000 }
        expectSuccess = false
    }

    /** Факты из открытых источников для ответов на любые вопросы: без ключей и настроек. */
    val research = ai.nova.core.skills.ResearchService(http)

    /** То же интернет-исследование, что и на телефоне: несколько источников и ссылки под ответом. */
    val webResearch = ai.nova.core.web.ResearchManager(http)

    /**
     * Локальная модель на компьютере: llama.cpp и GGUF-файл в папке данных.
     * Сервер поднимается только когда модель включена в настройках.
     */
    val llm = LocalLlm(File(dataDir, "llm"))

    val search = SearchService(store.notes, store.tasks, store.reminders, store.memories, store.embeddings) { null }
    private val resolver = TargetResolver(search, store.notes, store.tasks, store.reminders, store.memories)

    /** Будильников в Windows нет: напоминания проверяет [ReminderTicker], пока Нова запущена (в том числе в трее). */
    private val scheduler = object : ReminderScheduler {
        override fun schedule(reminder: Reminder) = Unit
        override fun cancel(reminderId: String) = Unit
    }

    val device = DesktopDevice(store, time)

    val executor = ActionExecutor(
        store.notes, store.expenses, store.tasks, store.reminders, store.memories, search, resolver, scheduler, time, device,
        shopping = store.shopping, routines = store.routines, secrets = store.secrets,
    )

    private val skillHost = object : SkillHost {
        override fun setUserName(name: String?) = settings.update { it.copy(userName = name.orEmpty()) }
        override fun setCity(city: String?) = settings.update { it.copy(city = city.orEmpty()) }
        override suspend fun saveNote(title: String, content: String): Boolean = runCatching {
            store.notes.create(ai.nova.core.model.NoteKind.NOTE, title.take(120), content, listOf("поиск"))
            true
        }.getOrDefault(false)
    }

    // --- AI -----------------------------------------------------------------------

    fun apiKey(type: AIProviderType): String = secrets.get("ai_key_${type.id}").orEmpty()
    /** true — ключ сохранён. */
    fun setApiKey(type: AIProviderType, key: String): Boolean = secrets.put("ai_key_${type.id}", AIConfig.cleanApiKey(key).ifEmpty { null })

    fun aiConfig(s: DesktopSettings.Values = settings.value): AIConfig {
        val type = AIProviderType.fromId(s.aiProvider).takeIf { !it.builtIn } ?: AIProviderType.OPENAI
        return AIConfig(type, s.aiEndpoint.ifBlank { null }, s.aiModel.ifBlank { null }, apiKey(type), embeddingsEnabled = false)
    }

    @Volatile private var cached: Pair<String, AIProvider>? = null

    /** Провайдер по текущим настройкам; null — AI выключен или не настроен. */
    private fun aiProvider(): AIProvider? {
        // Локальная модель в приоритете: она работает без интернета, ключей и ничего не отправляет наружу.
        llm.provider()?.let { return it }
        val s = settings.value
        if (!s.aiEnabled) return null
        val cfg = aiConfig(s)
        if (!cfg.isComplete) return null
        val key = "${cfg.type.id}|${cfg.endpoint}|${cfg.model}|${cfg.apiKey.hashCode()}"
        cached?.takeIf { it.first == key }?.let { return it.second }
        return AIProviderFactory.createChain(http, listOf(cfg)).also { cached = key to it }
    }

    val aiReady: Boolean get() = llm.ready || (settings.value.aiEnabled && aiConfig().isComplete)

    /** «Проверить подключение»: короткий запрос к модели. null — всё хорошо, иначе понятная причина. */
    suspend fun testAi(cfg: AIConfig): String? = try {
        val p = AIProviderFactory.create(http, cfg)
        val r = p.complete(AIRequest(system = "Ответь одним словом.", messages = listOf(ChatMessage(ChatMessage.Role.USER, "Скажи: работает")), jsonMode = false, maxTokens = 20))
        if (r.text.isBlank()) "Модель ответила пустым сообщением." else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: AIException) {
        e.message
    } catch (e: Exception) {
        "Не удалось связаться: ${e.message ?: e::class.simpleName}"
    }

    // --- Движок -------------------------------------------------------------------

    /** Ядро агента: многошаговые задачи и найденные сущности переживают перезапуск. */
    private val agentCore = ai.nova.core.agent.AgentCore(store.agent, time)

    val engine = AssistantEngine(
        notes = store.notes, tasks = store.tasks, reminders = store.reminders, memories = store.memories,
        conversations = store.conversations, search = search, executor = executor, time = time,
        settings = { assistantSettings() },
        aiProvider = { aiProvider() },
        routines = { store.routines.all() }, shoppingItems = { store.shopping.all() },
        skills = Skills(skillHost, http, time),
        habits = Habits(store.habits, time),
        onPersona = { p -> settings.update { it.copy(persona = p.wire) } },
        localChat = llm.chat,
        research = research,
        web = webResearch,
        expensesBetween = { a, b -> store.expenses.between(a, b) },
        agent = agentCore,
        cooking = store.cooking,
        daySpend = { d ->
            store.expenses.between(d, d).filter { it.category != ai.nova.core.nlp.ExpenseCategories.INCOME }.takeIf { it.isNotEmpty() }
                ?.let { l -> "Потрачено: " + l.groupBy { it.currency }.entries.joinToString(", ") { (c, x) -> ai.nova.core.nlp.Money.format(x.sumOf { it.amountMinor }, c) } + "." }
        },
        // «Отправь всё на компьютер» на самом компьютере — это отправка на телефон и планшет.
        syncDevices = {
            if (auth.userId == null) {
                ai.nova.core.assistant.SyncCommands.Result.NoAccount
            } else {
                try {
                    ai.nova.core.assistant.SyncCommands.Result.Done(deviceSync.sync())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ai.nova.core.assistant.SyncCommands.Result.Failed(e.message ?: "нет связи")
                }
            }
        },
        syncTarget = ai.nova.core.assistant.SyncCommands.Target.DEVICES,
    )


    // --- Локальная модель ---------------------------------------------------------

    /**
     * Включить локальную модель: скачать llama.cpp и файл модели (если нужно) и запустить сервер.
     * Прогресс виден в настройках — [LocalLlm.state].
     */
    fun enableLocalModel(model: LocalModel) {
        settings.update { it.copy(aiEnabled = true, localModelId = model.id, localModelOn = true) }
        scope.launch { llm.start(model) }
    }

    /** Скачать модель заранее, не включая её. */
    fun downloadLocalModel(model: LocalModel) {
        settings.update { it.copy(localModelId = model.id) }
        scope.launch { llm.download(model) }
    }

    /** Удалить файл модели с диска. */
    fun deleteLocalModel(model: LocalModel) = llm.delete(model)

    /** Выключить локальную модель и вернуть память системе. */
    fun disableLocalModel() {
        settings.update { it.copy(localModelOn = false) }
        llm.stop()
    }

    fun assistantSettings(): AssistantSettings = settings.value.let {
        AssistantSettings(
            assistantName = it.assistantName, useAI = aiReady, dialogMode = it.dialogMode,
            userName = it.userName.ifBlank { null }, city = it.city.ifBlank { null }, persona = Persona.of(it.persona),
            webMode = ai.nova.core.web.WebMode.of(it.webMode),
        )
    }

    private val _busy = MutableStateFlow(false)
    /** Нова думает над ответом — для индикатора в чате. */
    val busy: StateFlow<Boolean> = _busy

    /** Последний ответ: подпись «AI» / «на компьютере» и причина, если AI не ответил. */
    private val _lastReply = MutableStateFlow<AssistantReply?>(null)
    val lastReply: StateFlow<AssistantReply?> = _lastReply

    private val _error = MutableStateFlow<String?>(null)
    /** Ответить не получилось — показываем в чате, а не молчим. */
    val error: StateFlow<String?> = _error
    fun dismissError() { _error.value = null }

    /** Отправить фразу Нова (из поля ввода или голосом). */
    suspend fun send(text: String, source: InputSource = InputSource.TEXT): AssistantReply? {
        if (text.isBlank()) return null
        _busy.value = true
        _error.value = null
        return try {
            engine.handle(text, source).also { _lastReply.value = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e("Desktop", "Ошибка обработки", e)
            _error.value = "Не получилось ответить: ${e.message ?: e::class.simpleName}. Подробности — в журнале (Настройки → О программе)."
            null
        } finally {
            _busy.value = false
        }
    }

    /** Очистить историю чата на этом компьютере (записи, задачи и траты остаются). */
    suspend fun clearChat() {
        store.conversations.clear()
        _lastReply.value = null
    }

    /**
     * Быстрое добавление с вкладок: фраза → одно действие → запись. Чат не трогается.
     * Возвращает (успех, текст для пользователя).
     */
    suspend fun quickAdd(kind: QuickAdd.Kind, text: String): Pair<Boolean, String> = try {
        when (val plan = QuickAdd.plan(kind, text, time.now(), time.zone())) {
            is QuickAdd.Result.Hint -> false to plan.text
            is QuickAdd.Result.Ok -> {
                val result = executor.execute(listOf(plan.action), ConversationContext(time))
                val message = result.outcomes.joinToString(" ") { it.text }.ifBlank { "Готово." }
                !result.hasErrors to message
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.e("Desktop", "Быстрое добавление не удалось", e)
        false to "Не получилось сохранить: ${e.message ?: e::class.simpleName}"
    }

    val voice = VoiceController(this)

    /** Сработавшие напоминания на экране (окно поверх всех программ). */
    val alerts = ReminderAlerts(this)

    /** Резервная копия — тот же формат, что на телефоне: копию с телефона можно восстановить здесь и наоборот. */
    val backup = BackupService(store, DesktopBackupExtras(settings), AppVersion.current)

    val updates = UpdateChecker(http)

    // --- Аккаунт и синхронизация ------------------------------------------------
    // Адрес и ключ сервера вшиты в сборку: пользователю не нужно ничего вводить.
    // Аккаунт нужен только для синхронизации с телефоном — без него всё работает локально.

    private val supabase = DesktopSupabase.config()

    val auth = AuthManager(
        clientProvider = { supabase.takeIf { it.isConfigured }?.let { SupabaseAuthClient(http, it) } },
        store = DesktopSessionStore(secrets),
        time = time,
    )

    private val deviceLink: DeviceLinkClient? = supabase.takeIf { it.isConfigured }?.let { DeviceLinkClient(http, it) }

    /**
     * Ключ шифрования данных: в базе только шифротекст. На Windows ключ лежит в защищённом
     * хранилище пользователя (DPAPI), поэтому после первого входа пароль не спрашивается.
     */
    val dataKeys = ai.nova.core.crypto.DataKeyStore(
        cache = object : ai.nova.core.crypto.DataKeyStore.KeyCache {
            override fun get(accountId: String): ByteArray? = secrets.get("data_key_$accountId")
                ?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }

            override fun put(accountId: String, key: ByteArray?) {
                secrets.put("data_key_$accountId", key?.let { java.util.Base64.getEncoder().encodeToString(it) })
            }
        },
        keys = { ai.nova.core.crypto.AccountKeyStore(http, supabase) { force -> auth.accessToken(force) } },
    )

    /** Развернуть ключ паролем аккаунта (новый компьютер или после «удалить из облака»). */
    suspend fun unlockEncryption(password: String): Boolean {
        val id = auth.userId ?: return false
        // Сначала убеждаемся, что пароль верный: ключ заворачивается в него, и опечатка
        // сделала бы облачную копию нечитаемой на других устройствах.
        if (!auth.verifyPassword(password)) return false
        val created = runCatching { dataKeys.unlock(id, password) }.getOrNull() ?: return false
        // Ключ появился впервые: старые записи в базе лежат открытым текстом — отправляем их заново.
        if (created) runCatching { store.markAllDirty() }
        // Пароль введён вручную — явный вход: устройство снова в списке аккаунта.
        deviceIdentity()?.let { me -> runCatching { deviceRegistry.register(me) } }
        return true
    }

    // --- Устройства аккаунта ---

    /** Телефон и компьютеры, которые синхронизируются с аккаунтом. */
    val deviceRegistry: ai.nova.core.sync.RemoteDeviceRegistry
        get() = ai.nova.core.sync.RemoteDeviceRegistry(PostgrestRemote(http, supabase) { force -> auth.accessToken(force) })

    /** Постоянный id компьютера и понятное имя: так он виден в списке на телефоне. */
    fun deviceIdentity(): ai.nova.core.sync.DeviceIdentity? {
        if (auth.userId == null) return null
        val id = secrets.get(DEVICE_ID) ?: java.util.UUID.randomUUID().toString().also { secrets.put(DEVICE_ID, it) }
        return ai.nova.core.sync.DeviceIdentity(id, deviceName(), platform())
    }

    private fun deviceName(): String {
        val env = System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME")
        val host = env?.takeIf { it.isNotBlank() }
            ?: runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()
        return host?.takeIf { it.isNotBlank() }?.take(60) ?: "Компьютер"
    }

    private fun platform(): String = when {
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true) -> "windows"
        System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true) -> "macos"
        else -> "linux"
    }

    private val deviceSync by lazy {
        ai.nova.core.sync.DeviceSync(
            engine = syncEngine,
            devices = { deviceRegistry },
            identity = { deviceIdentity() },
            onRevoked = {
                pairing.cancel()
                Logger.w("Sync", "Устройство отвязано от аккаунта — выходим и забываем ключ")
                dataKeys.forget()
                auth.signOut()
            },
        )
    }

    /** Устройства для показа: отвязанные в списке не нужны. */
    suspend fun syncedDevices(): List<ai.nova.core.sync.SyncDevice> =
        runCatching { deviceRegistry.list().filter { !it.revoked } }.getOrDefault(emptyList())

    /** Отвязать устройство: при следующем обмене оно выйдет из аккаунта и забудет ключ. */
    suspend fun unlinkDevice(id: String): Boolean = runCatching { deviceRegistry.revoke(id) }.isSuccess

    private val profile = DesktopProfile(settings)

    val syncEngine = SyncEngine(
        local = store,
        remote = object : RemoteDataSource {
            // Сессия может обновиться между вызовами — клиент создаётся на каждый запрос.
            private fun remote() = ai.nova.core.crypto.EncryptedRemote(
                PostgrestRemote(http, supabase) { force -> auth.accessToken(force) },
            ) { dataKeys.key() }
            override suspend fun upsert(table: String, rows: List<kotlinx.serialization.json.JsonObject>) = remote().upsert(table, rows)
            override suspend fun fetchChanges(table: String, since: java.time.Instant?, afterId: String?, limit: Int) =
                remote().fetchChanges(table, since, afterId, limit)
            override suspend fun fetchSingle(table: String) = remote().fetchSingle(table)
        },
        profile = profile,
        userId = { auth.userId },
    )

    val syncStatus: StateFlow<SyncStatus> get() = syncEngine.status

    /** Связка с телефоном по QR: код на экране, подтверждение на телефоне. */
    val pairing = DevicePairingController(
        client = { deviceLink },
        auth = auth,
        scope = scope,
        onKey = { key -> auth.userId?.let { dataKeys.adopt(it, key) } },
        onLinked = {
            // Явная связка: компьютер снова в списке аккаунта, даже если его отвязывали.
            deviceIdentity()?.let { me -> runCatching { deviceRegistry.register(me) } }
            syncNow()
        },
    )

    /** Синхронизировать вручную (кнопка в «Аккаунте») или сразу после связки. */
    suspend fun syncNow() {
        if (auth.userId == null) return
        deviceSync.sync().let { report ->
            when {
                report.ok -> Logger.i("Sync", "Обмен с сервером: получено ${report.pulled}, отправлено ${report.pushed}")
                report.offline -> Logger.w("Sync", "Нет связи с сервером: ${report.error}")
                else -> Logger.w("Sync", "Синхронизация не удалась: ${report.error}")
            }
        }
    }

    suspend fun signOut() {
        pairing.cancel()
        auth.signOut()
    }

    init {
        // Модель была включена в прошлый раз — поднимаем её в фоне, не задерживая окно.
        val s = settings.value
        if (s.localModelOn) scope.launch { llm.start(LocalModels.byId(s.localModelId)) }

        // Аккаунт и обмен с телефоном: восстанавливаем сессию и сразу подтягиваем изменения.
        scope.launch {
            auth.restore()
            if (auth.state.value is AuthState.SignedIn) {
                auth.userId?.let { dataKeys.restore(it) }
                syncNow()
            }
        }
        // Пока приложение открыто, раз в десять минут забираем изменения с телефона.
        scope.launch {
            while (isActive) {
                kotlinx.coroutines.delay(SYNC_PERIOD_MS)
                if (auth.state.value is AuthState.SignedIn) syncNow()
            }
        }
    }

    /** Выход из программы: остановить голос и фоновые задачи, закрыть сеть и базу. */
    fun close() {
        runCatching { llm.close() }
        runCatching { voice.shutdown() }
        runCatching { settings.flush() }
        scope.cancel()
        runCatching { http.close() }
        runCatching { driver.close() }
    }

    companion object {
        /** Как часто подтягивать изменения с телефона, пока окно открыто. */
        private const val SYNC_PERIOD_MS = 10 * 60 * 1000L

        /** Постоянный id этого компьютера в списке устройств аккаунта. */
        private const val DEVICE_ID = "sync_device_id"

        /** %APPDATA%\Nova на Windows, ~/.nova на остальных системах. */
        fun defaultDataDir(): File {
            val appData = System.getenv("APPDATA")
            val dir = if (!appData.isNullOrBlank()) File(appData, "Nova") else File(System.getProperty("user.home"), ".nova")
            return dir.apply { mkdirs() }
        }
    }
}
