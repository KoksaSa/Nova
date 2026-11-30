package ai.nova.desktop.llm

/**
 * Модель, которую можно скачать и запустить на этом компьютере.
 *
 * Как на телефоне: файл в формате GGUF, никаких ключей и отправки данных наружу.
 * [sha256] сверяется после скачивания — битый или подменённый файл не запустится.
 */
data class LocalModel(
    val id: String,
    val title: String,
    val about: String,
    /** Имя файла на диске; оно же — имя модели в запросах к серверу. */
    val fileName: String,
    /** Зеркала по порядку: если первое недоступно, берём следующее. */
    val urls: List<String>,
    val sha256: String,
    val size: Long,
    /** Сколько памяти нужно, чтобы модель работала без свопа. */
    val ram: Int,
) {
    val sizeText: String get() = "%.0f МБ".format(java.util.Locale.US, size / 1024.0 / 1024.0)
    val ramText: String get() = "от %.1f ГБ памяти".format(java.util.Locale.US, ram / 1024.0)
}

/** Каталог моделей. Размеры и sha256 зафиксированы — их не надо перепроверять запросом к серверу. */
object LocalModels {
    val GEMMA = LocalModel(
        id = "gemma-3-1b",
        title = "Gemma 3 1B",
        about = "Быстрая и лёгкая: отвечает и на слабых ноутбуках. Короткие ответы, сказки, разбор команд.",
        fileName = "gemma-3-1b-it-Q4_K_M.gguf",
        // sha256 закреплён за конкретным файлом: зеркало с другим квантованием сюда не подойдёт.
        urls = listOf("https://huggingface.co/unsloth/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf"),
        sha256 = "8270790f3ab69fdfe860b7b64008d9a19986d8df7e407bb018184caa08798ebd",
        size = 806_058_272,
        ram = 3 * 1024,
    )

    val QWEN = LocalModel(
        id = "qwen-2.5-3b",
        title = "Qwen 2.5 3B",
        about = "Умнее и лучше пишет по-русски, но нужен компьютер посильнее. Для длинных сказок и разговоров.",
        fileName = "Qwen2.5-3B-Instruct-Q4_K_M.gguf",
        urls = listOf("https://huggingface.co/bartowski/Qwen2.5-3B-Instruct-GGUF/resolve/main/Qwen2.5-3B-Instruct-Q4_K_M.gguf"),
        sha256 = "9c9f56a391a3abbd5b89d0245bf6106081bcc3173119d4229235dd9d23253f94",
        size = 1_929_903_264,
        ram = 5 * 1024,
    )

    val ALL = listOf(GEMMA, QWEN)
    val DEFAULT: LocalModel = GEMMA

    fun byId(id: String?): LocalModel = ALL.firstOrNull { it.id == id } ?: DEFAULT
}

/** Сборка llama.cpp (сервер, который держит модель) под конкретную систему. */
enum class Archive { ZIP, TAR_GZ }

data class LlamaBuild(
    val asset: String,
    val sha256: String,
    val archive: Archive,
    /** Имя исполняемого файла внутри архива. */
    val exe: String,
)

/**
 * llama.cpp скачивается готовым архивом с GitHub: свой C++-компилятор пользователю не нужен.
 * Версия зафиксирована ([TAG]) — обновляем только вместе с проверенными sha256.
 */
object LlamaRuntime {
    const val TAG = "b12855"
    const val REPO = "ggml-org/llama.cpp"

    private val builds: Map<Pair<String, String>, LlamaBuild> = mapOf(
        // Windows x64 — самый частый случай.
        ("windows" to "x64") to LlamaBuild(
            asset = "llama-$TAG-bin-win-cpu-x64.zip",
            sha256 = "1779f4a2536035a2e0e83d8c405705dc335e656962da28ad0e2696563c4d9959",
            archive = Archive.ZIP,
            exe = "llama-server.exe",
        ),
        ("windows" to "arm64") to LlamaBuild(
            asset = "llama-$TAG-bin-win-cpu-arm64.zip",
            sha256 = "07597ba149729a83494a765c9f4b6ea786bfca18e3932b6f396a6eb5f0073d82",
            archive = Archive.ZIP,
            exe = "llama-server.exe",
        ),
        // macOS — чтобы локальную модель можно было проверить и на маке.
        ("macos" to "arm64") to LlamaBuild(
            asset = "llama-$TAG-bin-macos-arm64.tar.gz",
            sha256 = "46161f3ca4fa64a0327815380b2d49b514051352971f88befb582873118cffce",
            archive = Archive.TAR_GZ,
            exe = "llama-server",
        ),
    )

    fun osName(): String {
        val n = System.getProperty("os.name").orEmpty().lowercase()
        return when {
            n.contains("win") -> "windows"
            n.contains("mac") || n.contains("darwin") -> "macos"
            n.contains("linux") -> "linux"
            else -> n
        }
    }

    fun archName(): String {
        val a = System.getProperty("os.arch").orEmpty().lowercase()
        return when (a) {
            "amd64", "x86_64", "x64" -> "x64"
            "aarch64", "arm64" -> "arm64"
            else -> a
        }
    }

    /** Сборка для этой машины; null — готовой нет (например, Linux или 32-битная Windows). */
    fun forThisMachine(): LlamaBuild? = builds[osName() to archName()]

    fun url(asset: String) = "https://github.com/$REPO/releases/download/$TAG/$asset"
}
