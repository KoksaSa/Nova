package ai.nova.core.assistant

import ai.nova.core.nlp.Rx
import ai.nova.core.sync.SyncReport

/**
 * «Отправь всё на компьютер», «синхронизируйся» — обмен с привязанными устройствами.
 *
 * Это не вопрос модели: фраза понимается правилами и сразу запускает синхронизацию. Раньше она
 * уходила офлайн-модели, та не могла ответить и говорила «мало памяти» — хотя памяти хватало,
 * а нужна была всего лишь отправка данных.
 */
object SyncCommands {

    /** Что человек просит отправить. Нужно для ответа: «отправила записи», а не «всё подряд». */
    enum class Scope(val label: String) {
        ALL(""),
        NOTES(" записи"),
        TASKS(" задачи"),
        EXPENSES(" расходы"),
    }

    /**
     * Куда уходят данные — от этого зависит фраза. С телефона это «на компьютер», а на самом
     * компьютере так сказать нельзя: он и есть это устройство.
     */
    enum class Target(val to: String, val from: String, val who: String) {
        COMPUTER("на компьютер", "с компьютера", "Компьютер"),
        DEVICES("на устройства", "с устройств", "Устройства"),
    }

    /** Итог обмена: его готовит приложение, а фразу для человека собирает [answer]. */
    sealed interface Result {
        data class Done(val report: SyncReport) : Result

        /** Аккаунта нет — синхронизировать не с чем. */
        data object NoAccount : Result

        /** Обмен настроен, но упал. */
        data class Failed(val reason: String) : Result
    }

    private const val KINDS =
        "(?:вс[её]|все\\s+данные|данные|записи|записей|заметки|заметок|задача|задачи|задач|дела|дел|расходы|расходов|траты|идеи|идей|историю|переписку|списки|покупки)"

    private const val WHERE =
        "(?:на\\s+(?:мой\\s+)?(?:комп|компьютер|компьютере|пк|ноутбук|телефон|планшет|устройств\\p{L}*)|между\\s+устройствами|с\\s+(?:комп\\p{L}*|телефон\\p{L}*|устройств\\p{L}*))"

    /** «Отправь все записи на компьютер», «скинь данные на комп», «передай заметки на пк». */
    private val SEND = Rx.of(
        "^(?:отправь|отправить|скинь|передай|перекинь|синхронизируй|синхронизировать|выгрузи)\\s+" +
            "(?:мне\\s+)?(?:все\\s+|всё\\s+|все\\s+мои\\s+|мои\\s+)?($KINDS)?\\s*" +
            WHERE + "\\s*$",
        ignoreCase = true,
    )

    /** «Синхронизируйся», «синхронизация», «синхронизируй всё», «обменяйся данными». */
    private val PLAIN = Rx.of(
        "^(?:синхронизируйся|синхронизируй|синхронизация|синхронизировать" +
            "|синхронизируй\\s+(?:вс[её]|данные|записи|заметки|задачи|расходы)" +
            "|сделай\\s+синхронизацию|запусти\\s+синхронизацию|обменяйся\\s+данными" +
            "|обнови\\s+данные\\s+на\\s+устройствах)\\s*$",
        ignoreCase = true,
    )

    /** Команда синхронизации и о каких записях речь. null — фраза не про синхронизацию. */
    fun parse(text: String): Scope? {
        val t = text.trim().trimEnd('.', '!', '?', ',', ' ', '»').trimStart('«').lowercase()
        if (t.isEmpty()) return null
        if (PLAIN.matches(t)) return Scope.ALL
        val m = SEND.find(t) ?: return null
        val kind = m.groupValues[1]
        return when {
            kind.startsWith("заметк") || kind.startsWith("запис") || kind.startsWith("иде") -> Scope.NOTES
            kind.startsWith("задач") || kind.startsWith("дел") -> Scope.TASKS
            kind.startsWith("расход") || kind.startsWith("трат") -> Scope.EXPENSES
            else -> Scope.ALL
        }
    }

    /**
     * Что сказать человеку. Пишем в женском роде: для мужского имени движок сам поставит
     * нужную форму («Отправила» → «Отправил»), как и во всех остальных ответах.
     */
    fun answer(
        result: Result,
        scope: Scope = Scope.ALL,
        target: Target = Target.COMPUTER,
    ): String = when (result) {
        is Result.NoAccount -> "Чтобы данные уходили ${target.to}, войдите в аккаунт: Настройки → Аккаунт. " +
            "Без него записи живут только на этом устройстве."
        is Result.Failed -> "Не получилось синхронизировать: ${result.reason}. Записи целы — попробуйте ещё раз через минуту."
        is Result.Done -> done(result.report, scope, target)
    }

    private fun done(report: SyncReport, scope: Scope, target: Target): String {
        if (report.offline) {
            return "Связи с сервером нет. Всё сохранено здесь — отправлю ${target.to}, как только интернет вернётся."
        }
        if (!report.ok) {
            return "Синхронизация не прошла: ${report.error}. Записи целы — попробуйте ещё раз через минуту."
        }
        val what = scope.label
        val sent = RuFormat.count(report.pushed, "запись", "записи", "записей")
        val got = RuFormat.count(report.pulled, "запись", "записи", "записей")
        return when {
            report.pushed == 0 && report.pulled == 0 ->
                "Всё уже синхронизировано — изменений нет. ${target.who} увидят записи при следующем обмене."
            report.pushed > 0 && report.pulled > 0 ->
                "Отправила$what ${target.to}: $sent. ${target.from.replaceFirstChar { it.uppercase() }} пришло: $got. " +
                    "Изменения появятся на обоих устройствах."
            report.pushed > 0 ->
                "Отправила$what ${target.to}: $sent. ${target.who} получит их при следующем обмене — обычно это секунды."
            else ->
                "Получила ${target.from}: $got. Всё уже на месте."
        }
    }
}
