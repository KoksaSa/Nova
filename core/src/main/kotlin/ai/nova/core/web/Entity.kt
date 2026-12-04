package ai.nova.core.web

import ai.nova.core.nlp.TextAnalysis

/**
 * Категория того, о чём спросили.
 *
 * Одно название часто значит разное: «зимородок» — и птица, и турецкий сериал. Сведения о них
 * нельзя смешивать в одном ответе, поэтому категория определяется до ответа и держится до конца.
 */
enum class EntityKind(val title: String, val markers: List<String>, val fiction: Boolean = false) {
    ANIMAL(
        "животное",
        listOf("птиц", "животн", "звер", "рыб", "насеком", "грызун", "млекопита", "пресмыка", "земноводн",
            "растени", "гриб", "оперени", "птенц", "гнезд", "самец", "самк", "обитает", "водится", "питается"),
    ),
    PERSON(
        "человек",
        listOf("актер", "актрис", "родил", "биограф", "писател", "поэт", "политик", "футболист",
            "певиц", "певец", "режиссер", "художник", "ученый", "профессор", "олимпийск"),
    ),
    SERIES(
        "сериал",
        listOf("сериал", "телесериал", "многосерийн", "эпизод", "телеканал", "телешоу"),
        fiction = true,
    ),
    FILM(
        "фильм",
        listOf("фильм", "кинокартин", "боевик", "мультфильм", "трейлер", "кинопрокат", "экранизац"),
        fiction = true,
    ),
    BOOK("книга", listOf("книга", "роман", "повест", "рукопис", "издани", "автор книги"), fiction = true),
    GAME("игра", listOf("видеоигр", "геймплей", "консол", "игров", "платформ"), fiction = true),
    PLACE("место", listOf("город", "страна", "река", "гора", "озеро", "регион", "столиц", "остров", "полуостров", "пустын")),
    EVENT("событие", listOf("война", "битва", "сражени", "революц", "восстани", "договор", "событи")),
    ORG("организация", listOf("компани", "корпорац", "организац", "парти", "министерств", "клуб", "фонд")),
    SUBJECT("понятие", listOf("вещество", "элемент", "явление", "процесс", "технолог", "теория", "метод", "наук")),
    UNKNOWN("неизвестно", emptyList()),
}

/**
 * Выбранная сущность ответа.
 *
 * @param name само название («зимородок») — по нему строятся поисковые запросы и проверка темы.
 * @param kind категория; [EntityKind.UNKNOWN], пока её не подсказал вопрос или источники.
 * @param fromContext категория взята из прошлой реплики: «а какие у него особенности».
 */
data class Entity(
    val name: String,
    val kind: EntityKind = EntityKind.UNKNOWN,
    val fromContext: Boolean = false,
) {
    /** Тот же предмет, но категория уточнена. */
    fun asKind(kind: EntityKind): Entity = copy(kind = kind)
}

/**
 * Определение предмета разговора без второй языковой модели.
 *
 * Работает на словах-маркерах категорий и на самих источниках: если поиск принёс страницы про птицу
 * и про сериал, помощник либо выбирает тему по формулировке вопроса, либо честно спрашивает.
 */
object EntityResolver {
    /**
     * Итог определения: либо знаем, о чём речь, либо название действительно неоднозначно
     * и человек должен выбрать.
     */
    sealed interface Resolution {
        data class Known(val entity: Entity) : Resolution
        data class Ambiguous(val name: String, val options: List<EntityKind>) : Resolution
    }

    /** Слова, которыми продолжают разговор о том же предмете: «а какие у него особенности». */
    private val CONTINUATION = Regex(
        """(?iu)(?:^|\s)(?:него|нём|нем|неё|нее|её|ее|его|этого|этот|эта|это|такой|такая|там|о\s+нём|о\s+ней|""" +
            """он|она|они|оно)(?:\s|$|[,.?!])""",
    )

    /** Обороты, с которых начинают разговор о другом предмете: «а теперь про сериал». */
    private val SWITCH = Regex("""(?iu)(?:а\s+теперь|теперь|а\s+вот|другое\s+дело|новый\s+вопрос)""")

    /** Категория, о которой спрашивают прямо в вопросе. */
    fun kindFromQuestion(question: String): EntityKind {
        val counts = classifyText(question)
        return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: EntityKind.UNKNOWN
    }

    /** Служебные слова вопроса: в названии предмета их быть не должно. */
    private val FILLER = setOf(
        "а", "и", "ну", "же", "это", "кто", "что", "такой", "такая", "такое", "такие", "такого",
        "расскажи", "расскажите", "поведай", "поведайте", "опиши", "опишите", "объясни", "объясните",
        "мне", "про", "об", "о", "всё", "все", "кратко", "подробно", "пожалуйста", "пожалуиста",
        "чем", "кем", "где", "когда", "почему", "зачем", "сколько", "как", "какой", "какая", "какие",
        "каких", "каков", "обитает", "живет", "живёт", "питается", "водится", "находится",
        // Просьбы, с которых начинают вопрос: в названии предмета их быть не должно.
        "посоветуй", "посоветуйте", "порекомендуй", "порекомендуйте", "подбери", "подберите",
        "почитать", "почитай", "прочитать", "прочитай", "найди", "найдите", "покажи", "покажите",
        "можно", "нибудь", "какую", "какое", "каких-нибудь", "хочу", "хотел", "хотела",
    )

    /** Название предмета: «кто такой зимородок» → «зимородок», «расскажи про сериал Зимородок» → «сериал зимородок». */
    fun nameOf(question: String): String {
        val cleaned = QueryBuilder.clean(question).replace('ё', 'е').trim()
        if (cleaned.isBlank()) return ""
        val words = cleaned.split(Regex("""\s+"""))
        val subject = words.dropWhile { it.lowercase() in FILLER }
        val name = (subject.ifEmpty { words }).joinToString(" ")
        return name.take(80)
    }

    /**
     * Как назвать предмет человеку в уточняющем вопросе.
     *
     * Из длинного вопроса оставляем только слова, которые встречаются в самих источниках:
     * «кто играет главные роли в сериале зимородок» → «зимородок».
     */
    fun displayName(name: String, sources: List<WebSource>): String {
        val words = name.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (words.isEmpty()) return sources.firstOrNull()?.title.orEmpty()
        if (words.size <= 2) return name.replaceFirstChar { it.uppercase() }
        val text = TextAnalysis.normalize(sources.joinToString(" ") { it.title + " " + it.snippet })
        val known = words.filter { text.contains(TextAnalysis.normalize(it)) }
        val short = known.ifEmpty { words.takeLast(2) }.joinToString(" ")
        return short.replaceFirstChar { it.uppercase() }
    }

    /**
     * Первый шаг: определить предмет до ответа.
     *
     * Явная категория в вопросе главнее прошлой темы, продолжение («у него») — наоборот, держится
     * за прошлую тему. Неоднозначность здесь не решается: для этого нужны источники, см. [decide].
     */
    fun resolve(question: String, previous: Entity?): Resolution {
        val name = nameOf(question)
        val explicit = kindFromQuestion(question)
        if (explicit != EntityKind.UNKNOWN) {
            // Ответ на уточняющий вопрос: названа только категория («птицу») — предмет берём из прошлой реплики.
            if (previous != null && previous.name.isNotBlank() && bareKind(name, previous.name)) {
                return Resolution.Known(previous.copy(kind = explicit, fromContext = true))
            }
            return Resolution.Known(Entity(name, explicit))
        }
        if (previous != null && continuePrevious(question, previous, name)) {
            return Resolution.Known(previous.copy(name = previous.name, fromContext = true))
        }
        return Resolution.Known(Entity(name, EntityKind.UNKNOWN))
    }

    /** В реплике только категория, без названия: «птицу», «про сериал». */
    private fun bareKind(name: String, previous: String): Boolean {
        val words = TextAnalysis.stems(name)
        if (words.size > 3) return false
        val subject = TextAnalysis.stems(previous)
        return words.none { it in subject }
    }

    /** Продолжаем прошлую тему: про неё говорят «он», «там» или называют то же название без новой категории. */
    private fun continuePrevious(question: String, previous: Entity, name: String): Boolean {
        if (SWITCH.containsMatchIn(question)) return false
        if (previous.name.isBlank()) return false
        // «а какие у него особенности» — предмет не назван вовсе.
        if (CONTINUATION.containsMatchIn(question) && !namesOtherThing(question, previous.name)) return true
        // «чем питается зимородок» — то же название, тема та же.
        return name.contains(previous.name, ignoreCase = true) || previous.name.contains(name, ignoreCase = true)
    }

    /** Вопрос называет что-то другое, а не прошлый предмет. */
    private fun namesOtherThing(question: String, previous: String): Boolean {
        val stems = TextAnalysis.stems(question)
        if (stems.isEmpty()) return false
        val subject = TextAnalysis.stems(previous)
        val overlap = stems.count { s -> subject.any { it == s } }
        // «а какие у него особенности охоты» — про того же; «а что там с погодой» — про другое.
        return overlap == 0 && stems.size > 3 && kindFromQuestion(question) != EntityKind.UNKNOWN
    }

    /**
     * Второй шаг: уточнить категорию по найденным источникам.
     *
     * Если вопрос не назвал категорию, а страницы делятся на две темы (птица и сериал) — это
     * настоящая неоднозначность, и лучше спросить, чем смешать.
     */
    fun decide(entity: Entity, sources: List<WebSource>, question: String = ""): Resolution {
        if (entity.kind != EntityKind.UNKNOWN) return Resolution.Known(entity)
        val counts = classifySources(sources)
        if (counts.isEmpty()) return Resolution.Known(entity)
        // При равном числе источников нехудожественное значение считаем основным: «зимородок» — птица.
        val ranked = counts.entries.sortedWith(
            compareByDescending<Map.Entry<EntityKind, Int>> { it.value }
                .thenBy { if (it.key.fiction) 1 else 0 },
        )
        val first = ranked.first()
        val second = ranked.getOrNull(1)
        // Подсказка в самом вопросе сильнее популярности темы в выдаче: «кто такой» — про живое,
        // «сюжет» и «актёры» — про художественное.
        val hint = hintOf(question, counts)
        if (hint != null && (counts[hint] ?: 0) >= if (hint.fiction) 1 else 2) {
            return Resolution.Known(entity.asKind(hint))
        }
        // Без подсказки страницы сериала при единичном упоминании птицы не должны уводить ответ.
        if (first.key.fiction && second != null && !second.key.fiction) {
            // Источники делятся почти пополам: угадывать нечего, пусть человек скажет, о чём речь.
            if (second.value >= 2 && first.value < second.value * 2) {
                return Resolution.Ambiguous(entity.name, listOf(second.key, first.key))
            }
            if (first.value >= second.value * 2 && first.value >= 3) return Resolution.Known(entity.asKind(first.key))
            return Resolution.Known(entity.asKind(second.key))
        }
        if (first.value < 2) return Resolution.Known(entity)
        if (second != null && second.value >= 2 && first.value < second.value * 2) {
            return Resolution.Ambiguous(entity.name, listOf(first.key, second.key))
        }
        return Resolution.Known(entity.asKind(first.key))
    }

    /** Слова вопроса, которые прямо указывают на категорию: «кто такой», «сюжет», «чем питается». */
    private val ANIMAL_HINT = Regex("""(?iu)(?:птиц|животн|обитает|водится|питается|гнезд|птенц|самк|самец)""")
    private val BOOK_HINT = Regex("""(?iu)(?:книг|почитать|прочитать|роман|повест|автор|литератур)""")
    private val WHO_HINT = Regex("""(?iu)(?:^|\s)кто\s+(?:это\s+)?так(?:ой|ая|ие)(?!\p{L})""")
    private val FICTION_HINT = Regex("""(?iu)(?:сюжет|актер|актёр|актрис|играет|играют|роль|роли|сезон|эпизод|сери[йя]|смотреть|вышел)""")
    private val PERSON_HINT = Regex("""(?iu)(?:биограф|родил|лет\s+назад|профессор|режиссер|режиссёр)""")

    /** Категория, на которую намекает сам вопрос (если источники её поддерживают). */
    private fun hintOf(question: String, counts: Map<EntityKind, Int>): EntityKind? {
        if (question.isBlank()) return null
        if (ANIMAL_HINT.containsMatchIn(question)) return EntityKind.ANIMAL
        // «Посоветуй почитать книгу про космос» — спрашивать «понятие или книга?» не нужно:
        // человек уже сказал, что ему нужна книга.
        if (BOOK_HINT.containsMatchIn(question) && (counts[EntityKind.BOOK] ?: 0) > 0) return EntityKind.BOOK
        if (FICTION_HINT.containsMatchIn(question)) {
            return if ((counts[EntityKind.SERIES] ?: 0) > 0) EntityKind.SERIES else EntityKind.FILM
        }
        if (WHO_HINT.containsMatchIn(question)) {
            return when {
                (counts[EntityKind.PERSON] ?: 0) > 0 && PERSON_HINT.containsMatchIn(question) -> EntityKind.PERSON
                (counts[EntityKind.ANIMAL] ?: 0) > 0 -> EntityKind.ANIMAL
                (counts[EntityKind.PERSON] ?: 0) > 0 -> EntityKind.PERSON
                else -> null
            }
        }
        return null
    }

    /** Сколько источников поддерживают каждую категорию: заголовок сайта весит больше текста. */
    fun classifySources(sources: List<WebSource>): Map<EntityKind, Int> {
        val counts = LinkedHashMap<EntityKind, Int>()
        for (source in sources) {
            val title = TextAnalysis.normalize(source.title)
            val body = TextAnalysis.normalize(source.snippet)
            for (kind in EntityKind.entries) {
                if (kind == EntityKind.UNKNOWN) continue
                val inTitle = kind.markers.any { title.contains(it) }
                val inBody = kind.markers.any { body.contains(it) }
                if (inTitle || inBody) counts[kind] = (counts[kind] ?: 0) + (if (inTitle) 2 else 1)
            }
        }
        return counts
    }

    /** Слова-маркеры категории в свободном тексте. */
    fun classifyText(text: String): Map<EntityKind, Int> {
        val body = TextAnalysis.normalize(text)
        val counts = LinkedHashMap<EntityKind, Int>()
        for (kind in EntityKind.entries) {
            if (kind == EntityKind.UNKNOWN) continue
            val hits = kind.markers.count { body.contains(it) }
            if (hits > 0) counts[kind] = hits
        }
        return counts
    }

    /**
     * Источник относится к выбранной сущности.
     *
     * Художественное и нехудожественное не смешиваем: страница сериала не источник про птицу,
     * и наоборот. Внутри «нехудожественного» блокируем только явно чужую тему.
     */
    fun matches(entity: Entity, source: WebSource): Boolean {
        if (entity.kind == EntityKind.UNKNOWN) return true
        val text = TextAnalysis.normalize(source.title + " " + source.snippet)
        val own = entity.kind.markers.count { text.contains(it) }
        if (entity.kind.fiction) {
            // Про сериал годится и страница про актёров: это тот же предмет.
            val fiction = EntityKind.entries.count { it.fiction && it.markers.any { marker -> text.contains(marker) } }
            return fiction > 0 || own > 0
        }
        val fiction = EntityKind.entries.filter { it.fiction }
            .flatMap { it.markers }.count { text.contains(it) }
        // Птица и сериал с тем же названием: маркеров другого мира больше, чем своих.
        return fiction <= own
    }

    /** Насколько страница «художественная» — для подсказки при уточнении. */
    fun fictionMarkers(text: String): Int =
        EntityKind.entries.filter { it.fiction }.flatMap { it.markers }.count { TextAnalysis.normalize(text).contains(it) }

    /** Понятная человеку подпись категории для уточняющего вопроса: «птица» вместо «животное». */
    fun label(kind: EntityKind, sources: List<WebSource>): String {
        val text = TextAnalysis.normalize(sources.joinToString(" ") { it.title + " " + it.snippet })
        val concrete = when (kind) {
            EntityKind.ANIMAL -> listOf("птиц", "рыб", "насеком", "грызун", "звер", "растени")
            EntityKind.SERIES -> listOf("сериал", "телесериал")
            EntityKind.FILM -> listOf("фильм", "мультфильм")
            EntityKind.BOOK -> listOf("книга", "роман")
            else -> emptyList()
        }.firstOrNull { text.contains(it) }
        if (concrete == null) return kind.title
        val noun = when (kind) {
            EntityKind.ANIMAL -> concrete + "а"
            else -> concrete
        }
        return when (kind) {
            EntityKind.ANIMAL -> when (concrete) {
                "птиц" -> "птица"
                "рыб" -> "рыба"
                "насеком" -> "насекомое"
                "грызун" -> "грызун"
                "звер" -> "зверь"
                else -> "растение"
            }
            else -> noun
        }
    }

    /**
     * Две разные темы в выдаче, когда по вопросу не понять, какая нужна.
     *
     * Раньше неоднозначность видели только в названии («зимородок» — птица или сериал). Но бывает
     * и по-другому: вопрос общий («какие легионы лояльны императору»), а страницы говорят про совсем
     * разные миры. Тогда честнее спросить, чем смешать Рим с вымышленной вселенной.
     *
     * Возвращает два понятных варианта (по заголовку источника) или null, если тема одна.
     */
    fun splitTopics(sources: List<WebSource>): List<String>? {
        if (sources.size < 4) return null
        val bags = sources.map { source -> stems(source.title + " " + source.snippet.take(400)).toSet() }
        if (bags.any { it.size < 5 }) return null
        // Похожесть страниц по общим основам слов: у страниц одной темы их заметно больше.
        fun alike(a: Set<String>, b: Set<String>): Boolean {
            val union = (a + b).size
            if (union == 0) return false
            return a.intersect(b).size.toDouble() / union >= SAME_TOPIC
        }
        val a = ArrayList<Int>().apply { add(0) }
        val b = ArrayList<Int>()
        for (i in 1 until sources.size) {
            if (alike(bags[i], bags[0])) a += i else b += i
        }
        if (a.size < 2 || b.size < 2) return null
        // Внутри каждой группы страницы должны быть про своё, а между группами — расходиться.
        val insideA = a.all { alike(bags[it], bags[a.first()]) }
        val insideB = b.all { alike(bags[it], bags[b.first()]) }
        if (!insideA || !insideB) return null
        return listOf(topicLabel(sources[a.first()]), topicLabel(sources[b.first()]))
    }

    /** Доля общих основ слов, при которой страницы считаем про одно и то же. */
    private const val SAME_TOPIC = 0.12

    private fun stems(text: String): List<String> =
        TextAnalysis.stems(TextAnalysis.normalize(text)).filter { it.length >= 5 }

    /** Короткая понятная подпись темы: название страницы без хвостов сайта. */
    private fun topicLabel(source: WebSource): String {
        val head = source.title.substringBefore('|').substringBefore(" — ").substringBefore(" – ").trim()
        // «Список римских легионов» и «Все легионы» в вопросе звучат как канцелярит: оставляем суть.
        val label = head.removePrefix("Список ").removePrefix("Все ").removePrefix("список ").trim()
        return label.take(60).ifBlank { head.take(60).ifBlank { source.site } }
    }

    /** Уточняющий вопрос по двум найденным значениям названия. */
    fun question(name: String, options: List<EntityKind>, sources: List<WebSource>): String {
        val labels = options.map { label(it, sources) }
        val title = name.replaceFirstChar { it.uppercase() }
        return if (labels.size >= 2) {
            "Уточните, о чём речь: $title — это ${labels[0]} или ${labels[1]}? Ответить смогу про одно."
        } else {
            "Уточните, что именно интересует: $title?"
        }
    }
}
