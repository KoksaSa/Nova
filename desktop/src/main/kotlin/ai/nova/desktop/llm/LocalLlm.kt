package ai.nova.desktop.llm

import ai.nova.core.ai.AIConfig
import ai.nova.core.ai.AIProvider
import ai.nova.core.ai.AIProviderFactory
import ai.nova.core.ai.AIProviderType
import ai.nova.core.ai.AIRequest
import ai.nova.core.ai.ChatMessage
import ai.nova.core.ai.LocalChat
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient as JdkHttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Локальная модель на компьютере — как на телефоне: llama.cpp держит GGUF-файл и отвечает
 * через тот же OpenAI-совместимый интерфейс, что облачные провайдеры. Ни ключей, ни интернета.
 *
 * Сервер запускается отдельным процессом [llama-server] на свободном порту только по запросу
 * (включили модель в настройках) и останавливается вместе с программой.
 */
class LocalLlm(private val root: File) {
    sealed interface State {
        /** Модель не выбрана или не включена. */
        data object Off : State
        /** Скачиваем, проверяем или запускаем: [title] — что именно, для строки в настройках. */
        data class Working(val title: String, val done: Long, val total: Long) : State
        data class Ready(val model: LocalModel, val port: Int) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = _state

    private val binDir = File(root, "llama-${LlamaRuntime.TAG}")
    private val modelsDir = File(root, "models")
    private val logFile = File(root, "llama-server.log")

    @Volatile private var process: Process? = null
    @Volatile private var port: Int = 0
    @Volatile private var running: LocalModel? = null
    @Volatile private var cached: Pair<String, AIProvider>? = null

    /** Отдельный клиент: загрузка модели и первый ответ идут дольше обычного таймаута API. */
    private val http = HttpClient(Java) {
        install(HttpTimeout) { requestTimeoutMillis = 300_000; connectTimeoutMillis = 10_000 }
        expectSuccess = false
    }

    val ready: Boolean get() = _state.value is State.Ready
    /** Модель скачана и может отвечать (сервер уже поднят). */
    fun isReady(): Boolean = ready

    fun modelFile(model: LocalModel) = File(modelsDir, model.fileName)

    fun modelDownloaded(model: LocalModel): Boolean =
        modelFile(model).let { it.exists() && (model.size <= 0 || it.length() == model.size) }

    /** Сборка llama.cpp уже распакована и запускается на этой машине. */
    fun binaryInstalled(): Boolean = executable() != null

    /** Почему локальная модель недоступна на этой системе (null — доступна). */
    fun unsupported(): String? {
        if (LlamaRuntime.forThisMachine() != null) return null
        return "Для этой системы готовой сборки нет — локальная модель работает в Windows и на macOS (Apple Silicon)."
    }

    private fun executable(): File? {
        val build = LlamaRuntime.forThisMachine() ?: return null
        val exe = File(binDir, build.exe)
        return exe.takeIf { it.isFile }
    }

    /** Скачать сборку llama.cpp; [onProgress] — (скачано, всего). */
    suspend fun installBinary(onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        val build = LlamaRuntime.forThisMachine() ?: error(unsupported() ?: "нет готовой сборки llama.cpp")
        if (executable() != null) return
        val asset = File(root, build.asset)
        Downloader.fetch(listOf(LlamaRuntime.url(build.asset)), asset, build.sha256, onProgress = onProgress)
        _state.value = State.Working("Распаковываю llama.cpp", 0, 0)
        withContext(Dispatchers.IO) {
            val tmp = File(root, "llama-unpack")
            tmp.deleteRecursively()
            Downloader.extract(asset, tmp, build.archive)
            // В архивах llama.cpp файлы лежат и в корне, и во вложенной папке — ищем исполняемый файл.
            val exe = tmp.walkTopDown().firstOrNull { it.isFile && it.name == build.exe }
                ?: throw IllegalStateException("В архиве нет ${build.exe}")
            binDir.deleteRecursively()
            binDir.mkdirs()
            // Рядом с сервером — его библиотеки (.dll / .dylib), поэтому копируем всю папку.
            exe.parentFile.copyRecursively(binDir, overwrite = true)
            tmp.deleteRecursively()
            asset.delete()
            executable()?.setExecutable(true)
        }
        Logger.i("LocalLlm", "llama.cpp готов: ${executable()?.absolutePath}")
    }

    /** Скачать модель (если её ещё нет). */
    suspend fun installModel(model: LocalModel, onProgress: (Long, Long) -> Unit = { _, _ -> }) {
        if (modelDownloaded(model)) return
        Downloader.fetch(model.urls, modelFile(model), model.sha256, model.size) { done, total ->
            _state.value = State.Working("Скачиваю ${model.title}", done, total)
            onProgress(done, total)
        }
    }

    /**
     * Включить модель: скачать недостающее и запустить сервер.
     * Возвращает null при успехе или текст ошибки для настроек.
     */
    suspend fun start(model: LocalModel): String? {
        unsupported()?.let { return it }
        if (running == model && ready) return null
        stopServer()
        return try {
            installBinary { done, total -> _state.value = State.Working("Скачиваю llama.cpp", done, total) }
            installModel(model)
            _state.value = State.Working("Запускаю ${model.title}", 0, 0)
            launch(model)
            _state.value = State.Ready(model, port)
            Logger.i("LocalLlm", "Локальная модель ${model.title} отвечает на 127.0.0.1:$port")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            stopServer()
            val message = e.message?.takeIf { it.isNotBlank() } ?: "не удалось запустить модель"
            Logger.w("LocalLlm", "Локальная модель не запустилась", e)
            _state.value = State.Failed(message)
            message
        }
    }

    /** Скачать всё для модели, не включая её (сервер не запускается). Возвращает текст ошибки или null. */
    suspend fun download(model: LocalModel): String? {
        unsupported()?.let { return it }
        return try {
            _state.value = State.Working("Скачиваю llama.cpp", 0, 0)
            installBinary { done, total -> _state.value = State.Working("Скачиваю llama.cpp", done, total) }
            _state.value = State.Working("Скачиваю ${model.title}", 0, 0)
            installModel(model)
            // Если другая модель уже работает, её состояние не трогаем.
            if (!ready) _state.value = State.Off
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = e.message?.takeIf { it.isNotBlank() } ?: "не удалось скачать модель"
            Logger.w("LocalLlm", "Модель не скачалась", e)
            _state.value = State.Failed(message)
            message
        }
    }

    /** Удалить файл модели с диска (освободить место). */
    fun delete(model: LocalModel) {
        if (running == model) stopServer()
        modelFile(model).delete()
        if (!ready) _state.value = State.Off
    }

    private suspend fun launch(model: LocalModel) {
        val exe = executable() ?: throw IllegalStateException("Сборка llama.cpp не найдена")
        val file = modelFile(model)
        if (!file.isFile) throw IllegalStateException("Файл модели не найден: ${file.name}")
        val free = ServerSocket(0).use { it.localPort }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        val command = listOf(
            exe.absolutePath,
            "-m", file.absolutePath,
            "-c", "4096",
            "-t", threads.toString(),
            "--host", "127.0.0.1",
            "--port", free.toString(),
        )
        Logger.i("LocalLlm", "Запускаю: ${command.joinToString(" ")}")
        root.mkdirs()
        // Журнал сервера не должен расти бесконечно: перед каждым запуском начинаем заново.
        if (logFile.length() > 1L shl 20) logFile.delete()
        val pb = ProcessBuilder(command)
            .directory(exe.parentFile)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(logFile))
        val p = pb.start()
        process = p
        port = free
        if (!awaitHealthy(p, free)) {
            val tail = logFile.takeIf { it.isFile }?.readLines()?.takeLast(6)?.joinToString("\n").orEmpty()
            p.destroyForcibly()
            process = null
            throw IllegalStateException(
                if (tail.isBlank()) "Модель не запустилась (нет ответа от сервера)" else "Модель не запустилась: $tail",
            )
        }
        running = model
    }

    private suspend fun awaitHealthy(p: Process, port: Int): Boolean {
        val client = JdkHttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
        val deadline = System.currentTimeMillis() + 180_000
        while (System.currentTimeMillis() < deadline) {
            if (!p.isAlive) return false
            val ok = runCatching {
                val r = client.send(
                    HttpRequest.newBuilder(URI("http://127.0.0.1:$port/health")).timeout(Duration.ofSeconds(3)).GET().build(),
                    HttpResponse.BodyHandlers.discarding(),
                )
                r.statusCode() == 200
            }.getOrDefault(false)
            if (ok) return true
            delay(400)
        }
        return false
    }

    /** Остановить сервер: память возвращается системе сразу, а не при выходе из программы. */
    fun stop() {
        stopServer()
        _state.value = State.Off
    }

    private fun stopServer() {
        cached = null
        running = null
        val p = process
        process = null
        if (p == null) return
        runCatching {
            // На Windows llama-server запускает дочерние потоки внутри себя — гасим всё дерево.
            p.descendants().forEach { it.destroy() }
            p.destroy()
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                p.descendants().forEach { it.destroyForcibly() }
                p.destroyForcibly()
            }
        }.onFailure { Logger.w("LocalLlm", "Не получилось остановить llama-server", it) }
    }

    /** Провайдер для готового локального сервера; null — модель не запущена. */
    fun provider(): AIProvider? {
        val st = _state.value as? State.Ready ?: return null
        val key = "${st.port}|${st.model.fileName}"
        cached?.takeIf { it.first == key }?.let { return it.second }
        val cfg = AIConfig(AIProviderType.CUSTOM, "http://127.0.0.1:${st.port}/v1", st.model.fileName, apiKey = "", embeddingsEnabled = false)
        val provider = runCatching { AIProviderFactory.create(http, cfg) }.getOrNull() ?: return null
        cached = key to provider
        return provider
    }

    /**
     * Офлайн-модель для движка Нова — тот же контракт, что [OfflineLlm] на телефоне:
     * свободные вопросы, разбор команд и навыки (сказки, пересказ) без облака.
     */
    val chat: LocalChat = object : LocalChat {
        override val available: Boolean get() = ready

        override suspend fun reply(system: String, history: List<ChatMessage>, maxTokens: Int, onChunk: ((String) -> Unit)?): String? {
            val p = provider() ?: return null
            val text = p.complete(
                AIRequest(system = system, messages = history, jsonMode = false, maxTokens = maxTokens.coerceIn(16, 900)),
            ).text.trim()
            if (text.isEmpty()) return null
            onChunk?.invoke(text)
            return text
        }
    }

    fun close() {
        stopServer()
        _state.value = State.Off
        runCatching { http.close() }
    }
}
