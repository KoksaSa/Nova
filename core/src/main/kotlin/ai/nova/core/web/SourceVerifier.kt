package ai.nova.core.web

/**
 * Отбор ссылок из выдачи: только настоящие независимые источники.
 *
 * Три страницы одного сайта — не три источника. Поэтому у каждого сайта берём не больше двух
 * адресов, а служебные и заведомо бесполезные страницы выбрасываем до загрузки.
 */
object SourceVerifier {
    /** Сайты, на которых нет текста для ответа: логины, каталоги картинок, трекеры. */
    private val UNUSABLE = listOf(
        "facebook.com", "instagram.com", "tiktok.com", "twitter.com", "x.com", "vk.com",
        "pinterest.", "youtube.com", "rutube.ru", "avito.ru", "wildberries.ru", "ozon.ru",
        "mail.ru", "yandex.ru/images", "google.com/search", "doubleclick.net",
        // Кино, сериалы и маркетплейсы: на запрос «зимородок» они дают страницу сериала, а не птицу.
        "kinopoisk.ru", "ivi.ru", "okko.tv", "kion.ru", "wink.ru", "megogo.net", "more.tv",
        "start.ru", "amediateka.ru", "litres.ru", "ozon.by", "market.yandex.ru",
        "dzen.ru", "zen.yandex.ru", "otvet.mail.ru", "bolshoyvopros.ru", "pikabu.ru",
    )
    /** Первоисточники и справочники: при равной релевантности они выше. */
    private val TRUSTED = listOf(
        "wikipedia.org", "britannica.com", "who.int", "un.org", "nasa.gov", "roscosmos.ru",
        ".gov", ".edu", "ria.ru", "tass.ru", "interfax.ru", "bbc.com", "reuters.com", "kommersant.ru",
    )
    private val JUNK_TITLE = Regex("""(?iu)^(?:главная|войти|подписаться|реклама|меню|ещё|еще)$""")

    /** Сколько ссылок одного сайта допускаем: два адреса — уже разные страницы, но не «несколько источников». */
    private const val PER_SITE = 2

    /** Оставить то, что можно честно открыть и прочитать. */
    fun keep(hits: List<WebHit>, max: Int = 6): List<WebHit> {
        val perSite = HashMap<String, Int>()
        return hits.asSequence()
            .filter { it.title.isNotBlank() && !JUNK_TITLE.matches(it.title.trim()) }
            .filter { UrlGuard.allowed(it.url) }
            .filter { hit -> UNUSABLE.none { hit.url.lowercase().contains(it) } }
            .filter { hit ->
                val site = UrlGuard.site(hit.url)
                val used = perSite[site] ?: 0
                if (used >= PER_SITE) false else {
                    perSite[site] = used + 1
                    true
                }
            }
            .distinctBy { it.url.substringBefore('#').trimEnd('/') }
            .sortedByDescending { weight(it) }
            .take(max)
            .toList()
    }

    /**
     * Вес источника: доверенные домены важнее, длинная выдержка полезнее пустой.
     */
    private fun weight(hit: WebHit): Int =
        (if (TRUSTED.any { hit.url.contains(it) }) 2 else 0) + (if (hit.snippet.length > 80) 1 else 0)

    /**
     * Страница не по теме. На «зимородок» первым делом приходит страница одноимённого сериала:
     * формально это ответ на запрос, а по сути — чужая тема. Смотрим на слова-маркеры другого жанра
     * и выбрасываем страницу, если героев сериала в ней больше, чем самого предмета вопроса.
     */
    fun offTopic(question: String, text: String): Boolean {
        val q = question.lowercase().replace('ё', 'е')
        if (FICTION_MARKERS.any { q.contains(it) }) return false
        val body = text.lowercase().replace('ё', 'е')
        return FICTION_MARKERS.count { body.contains(it) } >= 3
    }

    /**
     * Заголовок называет другой предмет, а не тот, о котором спросили.
     *
     * На «какая последняя версия Windows» первым делом приходит статья «Windows Server»: название
     * начинается с того же слова, поэтому фильтр по теме её пропускает, и модель пересказывает
     * определение серверной системы вместо ответа о версии. Если заголовок начинается с предмета
     * вопроса и добавляет своё слово («Windows **Server**», «Windows **Phone**») — это другой предмет.
     */
    fun differentSubject(question: String, title: String): Boolean {
        // Слова вроде «Википедия», «новости», «обзор», «последняя» стоят где угодно и о предмете не говорят.
        val asked = tokens(question).filterNot { it in GENERIC }.toSet()
        if (asked.isEmpty()) return false
        val named = tokens(title).filterNot { it in GENERIC }
        if (named.size < 2) return false
        val head = named.takeWhile { it in asked }
        if (head.isEmpty()) return false
        return named.drop(head.size).any { it.length >= 3 }
    }

    /** Слова заголовка и вопроса для сравнения: без знаков, в нижнем регистре. */
    private fun tokens(text: String): List<String> =
        Regex("""[\p{L}\p{N}]+""").findAll(text.lowercase().replace('ё', 'е'))
            .map { it.value }
            .filter { it.length >= 2 }
            .toList()

    /** Слова, которые встречаются в заголовке любой статьи. */
    private val GENERIC = setOf(
        "википедия", "wiki", "энциклопедия", "статья", "статьи", "обзор", "обзоры", "новости", "новость",
        "версия", "версии", "версий", "версиях", "история", "истории", "год", "года", "году", "годы",
        "когда", "какой", "какая", "какие", "как", "что", "почему", "сайт", "сайте", "официальный",
        "официальном", "полное", "полный", "руководство", "инструкция", "каталог", "сравнение",
        "отзывы", "купить", "цена", "цены", "скачать", "бесплатно", "все", "про", "для",
        "последняя", "последний", "последние", "последнюю", "самая", "самый", "свежая", "свежий",
        "актуальная", "актуальный", "текущая", "текущий", "новейшая", "новая", "новый",
    )

    /** Слова, которых в справочной статье о птице, веществе или стране не бывает пачками. */
    private val FICTION_MARKERS = listOf(
        "сериал", "фильм", "актер", "актрис", "режиссер", "сценарист", "эпизод",
        "трейлер", "кинокартин", "телеканал", "персонаж", "сюжет",
    )

    /** Исключение чужого жанра в поисковом запросе: «зимородок -сериал -фильм». */
    fun excludeFiction(): String = FICTION_MARKERS.take(4).joinToString(" ") { "-$it" }

    /** Первоисточник или справочник: с ним сверяем остальные страницы. */
    fun authoritative(url: String): Boolean = TRUSTED.any { url.contains(it) }

    /**
     * Страница про то же самое, что и статья-эталон.
     *
     * Энциклопедическая статья о птице и статья о сериале с тем же названием делят одно слово —
     * само название. Настоящая вторая статья делит ещё и предметные слова: «птица», «гнездо», «рыба».
     * Требуем два общих слова помимо тех, что есть в вопросе.
     */
    fun sameTopic(anchor: String, candidate: String, ignore: Set<String>, min: Int = 2): Boolean {
        val a = words(anchor)
        if (a.isEmpty()) return true
        val shared = words(candidate).count { it in a && it !in ignore }
        return shared >= min
    }

    private fun words(text: String): Set<String> =
        ai.nova.core.nlp.RuTokenizer.tokenize(text)
            .map { it.norm }
            .filter { it.length >= 5 && it !in STOP }
            .toSet()

    /**
     * Совпадает ли страница с тем аспектом, о котором спросили.
     *
     * «На что ловить щуку» — про приманки, «где ловить щуку» — про места: предмет один, а ответ
     * разный. Смотрим на вопросительный оборот в заголовке страницы.
     *
     * @return 1 — заголовок отвечает на тот же вопрос, 0 — нейтрально, -1 — заголовок про другое.
     */
    fun aspectMatch(question: String, title: String): Int {
        val asks = ASPECTS.filter { pattern -> pattern.containsMatchIn(question) }
        if (asks.isEmpty()) return 0
        val t = ai.nova.core.nlp.TextAnalysis.normalize(title)
        val own = asks.any { pattern -> pattern.containsMatchIn(t) }
        if (own) return 1
        // Заголовок отвечает на другой вопрос о том же предмете («Где ловить щуку») — он не главный.
        return if (ASPECTS.any { pattern -> pattern.containsMatchIn(t) }) -1 else 0
    }

    /** Вопросительные обороты, которые задают аспект ответа. */
    private val ASPECTS = listOf(
        Regex("""(?iu)(?:^|\s)(?:на\s+что|чем|какой\s+приманк)"""),
        Regex("""(?iu)(?:^|\s)где(?:\s|$)"""),
        Regex("""(?iu)(?:^|\s)когда(?:\s|$)"""),
        Regex("""(?iu)(?:^|\s)(?:как|каким\s+образом)(?:\s|$)"""),
        Regex("""(?iu)(?:^|\s)почему(?:\s|$)"""),
        Regex("""(?iu)(?:^|\s)сколько(?:\s|$)"""),
    )

    /** Слова, которые встречаются в любом тексте и ничего не говорят о теме. */
    private val STOP = setOf(
        "который", "которая", "которое", "которые", "также", "более", "между", "после", "перед",
        "очень", "только", "чтобы", "потому", "поэтому", "может", "можно", "нужно", "является",
        "например", "статья", "главная", "страница", "читать", "также",
    )
}
