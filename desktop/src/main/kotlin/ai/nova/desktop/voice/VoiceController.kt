package ai.nova.desktop.voice

import ai.nova.core.assistant.AssistantReply
import ai.nova.core.assistant.InputSource
import ai.nova.core.util.Logger
import ai.nova.core.voice.SpeechText
import ai.nova.desktop.DesktopContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Голос на компьютере: кнопка микрофона (или Ctrl+Пробел) → фраза → Нова → ответ вслух.
 * Если Нова задала вопрос, в диалоговом режиме сразу слушает ответ (до трёх раз подряд).
 * Повторное нажатие на любой стадии — остановить: скачивание модели, слушание или речь.
 */
class VoiceController(private val c: DesktopContainer) {
    sealed interface State {
        data object Idle : State
        /** [percent] null — модель загружается в память (без процентов). */
        data class Preparing(val percent: Int?) : State
        data class Listening(val partial: String, val level: Float) : State
        data class Thinking(val heard: String) : State
        data class Speaking(val text: String) : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var job: Job? = null
    private var errorJob: Job? = null
    /** Режим ожидания по имени: слушаем фон и ждём «Нова» / «Джарвис». */
    private var wakeJob: Job? = null
    private val _waiting = MutableStateFlow(false)
    /** Ждём имя: на виджете и в чате видно, что микрофон слушает. */
    val waitingForName: StateFlow<Boolean> = _waiting
    /** Пользователь прервал — диалог не продолжаем. */
    @Volatile private var interrupted = false

    val input = SpeechInput(c.dataDir)
    /** Синтезатор Windows — запасной голос (и для тех, кто выбрал голоса Windows). */
    val output = SpeechOutput()
    /** Встроенный русский «Голос Нова» — как на телефоне. */
    val nova = NovaVoice(c.dataDir)
    /** Проигрывание синтеза Windows на выбранных колонках. */
    private val speaker = PcmOutput { c.settings.value.speaker }

    init { syncDevices() }

    /** Микрофон и колонки из настроек: перечитываем перед каждым включением голоса. */
    private fun syncDevices() {
        val s = c.settings.value
        input.deviceId = s.microphone
        nova.outputDeviceId = s.speaker
        output.playback = if (s.speaker.isBlank()) null else speaker
    }

    /** Можно ли вообще говорить на этом компьютере. */
    val canSpeak: Boolean get() = nova.anyReady() || output.available

    /** Проговорить текст выбранным голосом и дождаться конца (блокирующий вызов, из фонового потока). */
    fun say(text: String) {
        syncDevices()
        val s = c.settings.value
        // Характер слышно и в темпе: заботливая говорит медленнее, деловая и шутливая — быстрее.
        val pace = ai.nova.core.assistant.Persona.of(s.persona).pace
        val spoken = s.voiceMode == "nova" && nova.anyReady() && nova.speak(text, s.novaVoice, (s.novaSpeed / 100f) * pace)
        if (!spoken) output.speak(text, s.voiceName, s.speechRate + Math.round((pace - 1f) * 25f))
    }

    private fun stopSpeech() { nova.stop(); output.stop() }

    /** Нажатие на микрофон: начать слушать или остановить то, что идёт сейчас. */
    fun toggle() {
        when (_state.value) {
            is State.Listening -> input.stop()
            is State.Speaking -> { interrupted = true; stopSpeech() }
            is State.Preparing -> stopAll()
            is State.Thinking -> Unit
            else -> start()
        }
    }

    fun stopAll() {
        interrupted = true
        input.stop(); stopSpeech(); job?.cancel()
        _state.value = State.Idle
        // Слушание по имени продолжается: человек остановил разговор, а не ожидание команды.
        if (c.settings.value.wakeWord) startWakeWord() else stopWakeWord()
    }

    /** Выход из программы. */
    fun shutdown() {
        interrupted = true
        input.stop(); job?.cancel(); wakeJob?.cancel()
        nova.release(); output.shutdown(); input.close()
    }

    /** Подготовить заранее то, что уже есть на диске: синтезатор и (если модель на месте) распознавание. */
    fun warmUp() {
        syncDevices()
        val s = c.settings.value
        if (!s.voiceReplies) return
        if (s.voiceMode == "nova" && nova.anyReady()) {
            Thread({ runCatching { nova.warmUp(s.novaVoice) } }, "nova-voice-warmup").apply { isDaemon = true }.start()
        } else {
            output.warmUp()
        }
    }

    private fun fail(message: String) {
        _state.value = State.Error(message)
        errorJob?.cancel()
        // Ошибка видна 8 секунд, потом строка состояния сама исчезает.
        errorJob = c.scope.launch { delay(8_000); if (_state.value is State.Error) _state.value = State.Idle }
    }

    private fun start() = begin(null)

    /**
     * Режим ожидания: микрофон слушает фон, пока не прозвучит имя ассистента
     * («Нова», «Джарвис» — любое имя из настроек). Нужен, когда нажимать неудобно:
     * руки заняты, окно свёрнуто в трей.
     */
    fun startWakeWord() {
        if (wakeJob?.isActive == true) return
        if (!c.settings.value.wakeWord) return
        // Разговор закончился — ожидание по имени снова живое, прерывание к нему не относится.
        interrupted = false
        wakeJob = c.scope.launch(Dispatchers.IO) {
            try {
                if (!input.hasMicrophone()) { Logger.w("Voice", "Ожидание по имени: микрофона нет"); return@launch }
                if (!input.loaded && !input.prepare()) { Logger.w("Voice", "Ожидание по имени: модель речи не загрузилась"); return@launch }
                _waiting.value = true
                while (c.settings.value.wakeWord && !interrupted) {
                    // Идёт разговор — ожидание молчит: микрофон нужен диалогу.
                    if (job?.isActive == true) { delay(300); continue }
                    val heard = runCatching {
                        input.listen { _, _ -> }
                    }.getOrElse { delay(1_000); "" }
                    if (heard.isBlank()) continue
                    val name = c.settings.value.assistantName
                    val matcher = ai.nova.core.nlp.WakeWordMatcher(name, aliases = ai.nova.core.nlp.WakeWordMatcher.misheardAliases(name))
                    if (!matcher.containsWakeWord(heard)) continue
                    Logger.i("Voice", "Ожидание по имени: «$heard»")
                    // «Нова, какая погода» — сразу команда. Просто «Нова» — начинаем слушать дальше.
                    val command = matcher.match(heard)?.command?.trim().orEmpty()
                    if (command.isNotBlank()) submit(heard) else start()
                    while (job?.isActive == true && c.settings.value.wakeWord && !interrupted) delay(300)
                }
            } finally {
                _waiting.value = false
            }
        }
    }

    /** Выключили ожидание по имени: отпускаем микрофон. */
    fun stopWakeWord() {
        wakeJob?.cancel()
        wakeJob = null
        _waiting.value = false
        if (!loadedByDialog()) runCatching { input.stop() }
    }

    private fun loadedByDialog(): Boolean = job?.isActive == true

    /**
     * Фраза уже распознана словом-активатором: разбираем её как голосовую команду,
     * не дожидаясь второго нажатия на микрофон.
     */
    fun submit(phrase: String) = begin(phrase.trim().takeIf { it.isNotBlank() })

    private fun begin(prefill: String?) {
        if (job?.isActive == true) return
        syncDevices()
        interrupted = false
        errorJob?.cancel()
        // Ожидание по имени могло держать микрофон. Отпускаем его, иначе захват не откроется
        // и разговор закончится ошибкой «микрофон занят».
        if (wakeJob?.isActive == true) input.stop()
        var pending = prefill
        job = c.scope.launch(Dispatchers.IO) {
            try {
                if (wakeJob?.isActive == true) delay(250)
                if (input.modelDir() == null) {
                    _state.value = State.Preparing(0)
                    if (!input.ensureModel { _state.value = State.Preparing(it) }) {
                        if (interrupted) { _state.value = State.Idle; return@launch }
                        fail("Не удалось скачать модель речи. Проверьте интернет и попробуйте ещё раз.")
                        return@launch
                    }
                }
                if (!input.hasMicrophone()) {
                    fail("Микрофон не найден. Подключите его и разрешите доступ: Параметры Windows → Конфиденциальность → Микрофон.")
                    return@launch
                }
                if (!input.loaded) {
                    _state.value = State.Preparing(null)
                    if (!input.prepare()) { fail("Модель речи повреждена. Переустановите Нова."); return@launch }
                    if (interrupted) { _state.value = State.Idle; return@launch }
                }
                // Диалог идёт, пока человек сам его не прервёт: нажал «стоп»/Esc, сказал «хватит»
                // или просто замолчал (микрофон вернул пустую фразу). Раньше после ответа Нова
                // выключалась — приходилось каждый раз жать микрофон заново.
                while (!interrupted) {
                    // Первая фраза может прийти уже распознанной — словом-активатором.
                    val ready = pending
                    pending = null
                    val heard = if (ready != null) ready else {
                        _state.value = State.Listening("", 0f)
                        try {
                            input.listen { partial, level -> if (_state.value is State.Listening) _state.value = State.Listening(partial, level) }
                        } catch (e: Exception) {
                            Logger.w("Voice", "Микрофон недоступен", e)
                            fail("Микрофон занят другой программой или недоступен.")
                            return@launch
                        }
                    }
                    if (heard.isBlank() || interrupted) break
                    _state.value = State.Thinking(heard)
                    val reply = c.send(heard, InputSource.VOICE) ?: break
                    speak(reply)
                    if (reply.endsDialog || interrupted) break
                    // Первый заход продолжается всегда: человек уже начал разговор. Дальше — только
                    // если включён диалоговый режим (иначе одноразовый вопрос после ответа-вопроса).
                    val again = c.settings.value.dialogMode || reply.awaitingAnswer || reply.awaitingConfirmation
                    if (!again) break
                    // Пауза, чтобы микрофон не поймал хвост собственной речи Нова.
                    delay(250)
                }
                if (_state.value !is State.Error) _state.value = State.Idle
                // Разговор закончился — снова ждём имя, если ожидание включено.
                if (c.settings.value.wakeWord && wakeJob?.isActive != true) startWakeWord()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e("Voice", "Голосовой режим упал", e)
                fail("Голос не сработал: ${e.message ?: e::class.simpleName}")
            }
        }
    }

    /** Ответ вслух (если включено). */
    suspend fun speak(reply: AssistantReply) {
        val s = c.settings.value
        if (!s.voiceReplies || !canSpeak || reply.text.isBlank() || interrupted) return
        _state.value = State.Speaking(reply.text)
        withContext(Dispatchers.IO) { say(SpeechText.forSpeech(reply.spokenText ?: reply.text)) }
        if (_state.value is State.Speaking) _state.value = State.Idle
    }
}
