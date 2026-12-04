package ai.nova.desktop

import ai.nova.core.backup.BackupExtras
import ai.nova.core.data.NovaJson
import ai.nova.core.util.Logger
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Проверка обновлений: последний релиз на GitHub. Новая версия — карточка «Скачать» в боковой панели;
 * установщик ставится поверх, записи и настройки сохраняются. Ничего не скачивается и не ставится само.
 */
class UpdateChecker(private val http: HttpClient) {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        /** [digest] — SHA-256 установщика из GitHub; без него обновление не начинаем. */
        data class Available(val version: String, val url: String, val notes: String, val digest: String? = null) : State
        data class Downloading(val version: String, val progress: Float) : State
        /** Установщик запущен: программа закроется, поставит обновление и откроется снова. */
        data class Installing(val version: String) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** Версия установленной программы; «dev» — запуск из исходников. */
    val current: String = AppVersion.current

    suspend fun check() {
        _state.value = State.Checking
        _state.value = try {
            val body = http.get("https://api.github.com/repos/aibro-ctrl/Nova/releases/latest") {
                header("Accept", "application/vnd.github+json")
                header("User-Agent", "NovaAssistant")
            }.bodyAsText()
            val json = NovaJson.parseToJsonElement(body).jsonObject
            val tag = json["tag_name"]?.jsonPrimitive?.contentOrNull?.removePrefix("v") ?: error("нет версии в ответе")
            val assets = json["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            fun asset(suffix: String) = assets.firstOrNull { it["name"]?.jsonPrimitive?.contentOrNull?.endsWith(suffix) == true }
            val installer = asset("-windows-x64.msi") ?: asset("-windows.msi")
            val msi = installer?.get("browser_download_url")?.jsonPrimitive?.contentOrNull
            // GitHub сам считает SHA-256 каждого ассета — он и есть «отпечаток релиза».
            val digest = installer?.get("digest")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: sumsDigest(asset("SHA256SUMS.txt")?.get("browser_download_url")?.jsonPrimitive?.contentOrNull, "-windows-x64.msi")
            val page = json["html_url"]?.jsonPrimitive?.contentOrNull ?: "https://github.com/aibro-ctrl/Nova/releases/latest"
            if (current != "dev" && newer(tag, current)) {
                State.Available(tag, msi ?: page, json["body"]?.jsonPrimitive?.contentOrNull.orEmpty().take(600), digest)
            } else {
                State.UpToDate
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("Updates", "Проверка обновлений не удалась", e)
            State.Failed("Не удалось проверить: нет связи с GitHub")
        }
    }

    /**
     * Обновление в одно нажатие: скачать установщик, сверить SHA-256, поставить поверх и вернуться.
     * [onExit] вызывается, когда установщик уже запущен и программе пора закрыться.
     */
    suspend fun install(onExit: () -> Unit) {
        val available = _state.value as? State.Available ?: return
        if (!DesktopInstaller.isWindows()) {
            _state.value = State.Failed("Обновление ставится в Windows-версии Нова. На других системах скачайте установщик из релиза.")
            return
        }
        _state.value = State.Downloading(available.version, 0f)
        try {
            val file = DesktopInstaller.download(
                available.url, available.digest.orEmpty(), available.version,
            ) { p -> _state.value = State.Downloading(available.version, p) }
            _state.value = State.Installing(available.version)
            DesktopInstaller.installAndRestart(file, AppVersion.path, onExit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("Updates", "Обновление не удалось", e)
            _state.value = State.Failed(e.message ?: "Не удалось скачать обновление")
        }
    }

    /** Контрольная сумма из SHA256SUMS.txt: файл со списком «сумма  имя» на все ассеты релиза. */
    private suspend fun sumsDigest(url: String?, suffix: String): String? {
        if (url == null) return null
        return runCatching {
            val text = http.get(url) {
                header("User-Agent", "NovaAssistant")
            }.bodyAsText()
            text.lineSequence()
                .map { it.trim().split(Regex("""\s+""")) }
                .firstOrNull { it.size >= 2 && it.last().endsWith(suffix) }
                ?.first()
                ?.lowercase()
        }.getOrNull()
    }

    companion object {
        /** «2.12.0» новее «2.11.3»: сравнение по числам, хвосты вроде «-beta.1» не учитываются. */
        fun newer(candidate: String, installed: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate); val b = parts(installed)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}

/** Что кроме базы входит в резервную копию на компьютере: имена и город. Ключи AI — никогда. */
class DesktopBackupExtras(private val settings: DesktopSettings) : BackupExtras {
    override suspend fun export(): Map<String, String> {
        val s = settings.value
        return buildMap {
            put("assistantName", s.assistantName)
            if (s.userName.isNotBlank()) put("userName", s.userName)
            if (s.city.isNotBlank()) put("city", s.city)
        }
    }

    override suspend fun restore(values: Map<String, String>) {
        // Как на телефоне: имена из копии подставляются, только если здесь они ещё не заданы.
        settings.update { s ->
            s.copy(
                userName = s.userName.ifBlank { values["userName"].orEmpty() },
                city = s.city.ifBlank { values["city"].orEmpty() },
                assistantName = if (s.assistantName == "Нова") values["assistantName"]?.ifBlank { null } ?: s.assistantName else s.assistantName,
            )
        }
    }
}
