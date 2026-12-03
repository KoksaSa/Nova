package ai.nova.core.web

/**
 * Разделение ответа на то, что видно на экране, и то, что слышно.
 *
 * Адреса читать вслух нельзя, а на экране без них ответ не проверить. Поэтому текст ответа
 * остаётся чистым, а список источников приклеивается только к тому, что показывается.
 */
object AnswerFormatter {
    /**
     * Что видно под ответом: сам ответ и ссылки на использованные страницы.
     *
     * [shape] — что именно спросили. Рассказ о предмете раскладываем по разделам справки, а дату,
     * число или версию — нет: на конкретный вопрос человек ждёт конкретный ответ, а не статью.
     */
    fun display(
        answer: String,
        sources: List<WebSource>,
        kind: EntityKind? = null,
        shape: ai.nova.core.nlp.AnswerShape? = null,
    ): String {
        val text = tidy(answer)
        val clean = if (shape == null || shape.wantsSections) structure(text, kind) else text
        val block = CitationManager.block(sources)
        return if (block.isEmpty()) clean else clean + "\n\n" + block
    }

    /**
     * Ответ по разделам, как в хорошей справке: определение отдельной строкой, дальше абзацы
     * по два предложения. Маленькая модель пишет одну длинную простыню — глазами её читать тяжело.
     * Разметка, которую модель расставила сама, не трогаем.
     *
     * Если категория предмета известна ([kind]), предложения раскладываются по разделам справки —
     * маленькая модель просит их в промпте, но почти никогда не ставит сама.
     */    fun structure(text: String, kind: EntityKind? = null): String {
        if (text.isBlank() || text.contains("**") || isList(text)) return text
        // Абзацы от прошлой разметки («определение» отдельной строкой) не мешают разложить ответ по разделам.
        val flat = text.replace(Regex("""\s*\n\s*"""), " ").trim()
        val sentences = SENTENCE.split(flat).map { it.trim() }.filter { it.isNotEmpty() }
        if (sentences.size < 3) return text
        val head = boldTerm(sentences.first())
        val sections = laidOut(sentences.drop(1), kind)
        if (sections != null) return "$head\n\n$sections"
        val rest = sentences.drop(1).chunked(2).joinToString("\n\n") { it.joinToString(" ") }
        return "$head\n\n$rest"
    }

    /**
     * Повтор списка: пункты названы с маркерами, а ниже те же слова идут подряд без разметки.
     * Такой повтор человек читает как сбой и второй раз список не нужен.
     */
    private fun dropRepeatedItems(text: String): String {
        val items = text.lineSequence().map { it.trim() }.filter { isBullet(it) }.map { itemText(it) }.toSet()
        if (items.isEmpty()) return text
        return text.lineSequence().filterNot { line ->
            val t = line.trim()
            t.length in 2..60 && !isBullet(t) && itemText(t) in items
        }.joinToString("\n")
    }

    private fun isBullet(line: String): Boolean =
        line.startsWith("•") || line.startsWith("- ") || line.startsWith("* ") || NUMBERED.containsMatchIn(line)

    /**
     * Один пункт — это не перечень. Так бывает, когда проверка по источникам убрала остальные пункты:
     * маркер остаётся один и выглядит как сбой разметки.
     */
    private fun unbulletSingleItem(text: String): String {
        val lines = text.lines()
        if (lines.count { isBullet(it.trim()) } != 1) return text
        return lines.joinToString("\n") { line ->
            if (isBullet(line.trim())) line.trim().replaceFirst(BULLET, "") else line
        }
    }

    private val BULLET = Regex("""^(?:[•*]|-\s|\d+[.)]\s)\s*""")

    /** Два пункта через пустую строку — это один перечень, а не два абзаца. */
    private val LOOSE_BULLETS = Regex("""(?m)^([•*]\s[^\n]*)\n\n(?=[•*]\s)""")

    /** Пункты-предложения: каждый длинный, с точкой в конце — это пересказ абзацем, а не перечень. */
    private fun unbulletProse(text: String): String {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.size < 3) return text
        val bare = lines.map { BULLET.replace(it.trim(), "").trim() }
        val prose = lines.all { isBullet(it.trim()) } && bare.all { it.length >= 50 && it.endsWith('.') }
        return if (prose) bare.joinToString(" ") else text
    }

    private fun itemText(line: String): String = line
        .removePrefix("•").removePrefix("* ").removePrefix("- ")
        .replaceFirst(NUMBERED, "")
        .trim().trimEnd('.', ',', ';').lowercase()

    /** Список, который модель расставила сама: пункты и нумерацию не переформатируем. */
    private fun isList(text: String): Boolean = text.lineSequence().any { line ->
        val t = line.trimStart()
        t.startsWith("- ") || t.startsWith("• ") || t.startsWith("* ") || NUMBERED.containsMatchIn(t)
    }

    private val NUMBERED = Regex("""^\d+[.)]\s""")

    /** Служебная просьба модели о поиске: «ПОИСК: …». Пишется программе, а не человеку. */
    private val SEARCH_LINE = Regex("""(?iu)^\s*\[?(?:поиск|search)\s*[:：]""")

    /** Разметка раздела («**Внешний вид.**») в готовом ответе. */
    private val BOLD_SECTION = Regex("""\*\*[^*\n]{1,48}\.\*\*\s*""")

    /**
     * Ответ без разметки разделов — таким его видит модель в истории разговора.
     * Маленькая модель копирует разметку прошлого ответа и присылает пустые заголовки,
     * поэтому в контекст заголовки не отдаём: только текст.
     */
    fun withoutHeadings(text: String): String = text
        .replace(BOLD_SECTION, "")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()

    /** Заголовок раздела, стоящий отдельным абзацем: «**Внешний вид.**» или «Внешний вид.». */
    private val BOLD_HEADING = Regex("""^\*{0,2}\s*([^*\n]{1,48}?)\s*\.?\s*\*{0,2}$""")

    /** Все названия разделов справки: по ним узнаём заголовок без разметки. */
    private val TITLES = setOf(
        "внешний вид", "внешность", "образ жизни", "образ жизни и питание", "питание", "размножение",
        "где встречается", "места обитания", "среда обитания", "о чём", "сюжет", "герои",
        "герои и актёры", "где смотреть или читать", "биография", "чем известен", "где находится",
        "чем известно", "что это", "значение", "подробности", "интересные факты",
    )

    /** Название раздела, если абзац — только заголовок; иначе null. */
    private fun headingOf(block: String): String? {
        // Жирным выделяют и название предмета («**Зимородок** – птица»), поэтому заголовком считаем
        // только строку, которая заканчивается точкой внутри разметки: за ней нет продолжения текста.
        val bold = block.startsWith("**") && block.trimEnd().endsWith("**") && block.contains(".**")
        if (!bold && !block.trimEnd().endsWith(".")) return null
        val title = BOLD_HEADING.find(block)?.groupValues?.get(1)?.trim()?.lowercase()?.replace('ё', 'е')
            ?.removeSuffix(".") ?: return null
        // Без разметки заголовком считаем только известные разделы: обычное слово с точкой — это текст.
        if (!bold && title !in TITLES) return null
        return title
    }

    /**
     * Убирает заголовки разделов, которые модель ставит сама: пустые, повторные и чужие теме
     * («Внешний вид», «Образ жизни» в ответе про небо). Текст под ними остаётся.
     */
    private fun dropEmptyHeadings(text: String): String {
        if (!text.contains('*') && !text.contains(".\n")) return text
        val blocks = text.split(Regex("""\n\s*\n""")).map { it.trim() }.filter { it.isNotEmpty() }
        val seen = HashSet<String>()
        val out = ArrayList<String>(blocks.size)
        for (block in blocks) {
            val lines = block.lineSequence().toList()
            val title = headingOf(lines.first())
            if (title == null) { out += block; continue }
            val body = lines.drop(1).joinToString("\n").trim()
            // Разделы справки расставит laidOut по категории предмета, а не модель по памяти.
            val keep = body.isNotBlank() && title !in TITLES && seen.add(title)
            when {
                keep -> out += block
                body.isNotBlank() -> out += body
                else -> Unit
            }
        }
        return out.joinToString("\n\n")
    }

    /** Раздел справки: заголовок и слова, по которым видно, что предложение — про него. */
    private class Section(val title: String, val cues: List<String>)

    /**
     * Предложения по разделам справки. Возвращает null, если разложить не на что: заголовок
     * над одним абзацем только мешает читать.
     */
    private fun laidOut(sentences: List<String>, kind: EntityKind?): String? {
        val plan = sections(kind)
        if (plan.isEmpty()) return null
        val buckets = LinkedHashMap<Section, MutableList<String>>()
        var last: Section? = null
        for (sentence in sentences) {
            val t = sentence.lowercase().replace('ё', 'е')
            // Раздел выбираем по самому раннему слову-подсказке: «Селится по берегам рек, где ловит рыбу» —
            // это про места обитания, хотя еда упомянута тоже.
            val section = plan
                .map { s -> s to s.cues.map { c -> t.indexOf(c) }.filter { it >= 0 }.minOrNull() }
                .filter { it.second != null }
                .minByOrNull { it.second!! }
                ?.first ?: last ?: plan.first()
            buckets.getOrPut(section) { ArrayList() } += sentence
            last = section
        }
        val filled = plan.mapNotNull { s -> buckets[s]?.let { s to it } }
        if (filled.isEmpty()) return null
        return filled.joinToString("\n\n") { (s, list) ->
            "**${s.title}.** " + list.joinToString(" ").replaceFirstChar { it.uppercase() }
        }
    }

    /** Разделы справки для категории предмета: у сериала нет «образа жизни», у птицы — «актёров». */
    private fun sections(kind: EntityKind?): List<Section> = when (kind) {
        null, EntityKind.UNKNOWN -> emptyList()
        EntityKind.ANIMAL -> listOf(
            Section("Внешний вид", APPEARANCE),
            Section("Образ жизни и питание", LIVING),
            Section("Где встречается", HABITAT),
        )
        EntityKind.SERIES, EntityKind.FILM, EntityKind.BOOK, EntityKind.GAME -> listOf(
            Section("О чём", ABOUT),
            Section("Герои и актёры", HEROES),
            Section("Где смотреть или читать", WHERE),
        )
        EntityKind.PERSON -> listOf(
            Section("Биография", BIO),
            Section("Чем известен", FAME),
        )
        EntityKind.PLACE -> listOf(
            Section("Где находится", LOCATION),
            Section("Чем известно", FAME),
        )
        EntityKind.SUBJECT -> listOf(
            Section("Что это", ABOUT),
            Section("Значение", MEANING),
        )
        else -> listOf(Section("Подробности", ABOUT))
    }

    private val APPEARANCE = listOf(
        "внешн", "размер", "длин", "вес", "грамм", "окрас", "оперен", "перь", "клюв", "хвост",
        "крыл", "голов", "лап", " сантиметр", " см", "перьями",
    )
    private val LIVING = listOf(
        "пита", "корм", "охот", "рыб", "ловит", "гнезд", "размнож", "птенц", "потомств",
        "образ жизн", "зимует", "перелет", "живет", "поведен", "самк", "самец",
    )
    private val HABITAT = listOf(
        "обита", "встреча", "распростран", "ареал", "селит", "берег", "водоем", "рек", "озер", "странах",
    )
    private val ABOUT = listOf("о чем", "сюжет", "рассказыва", "истори", "повествует", "фильм", "сериал", "книга")
    private val HEROES = listOf("геро", "актер", "актрис", "роли", "играет", "персонаж", "снимал")
    private val WHERE = listOf("смотреть", "читать", "платформ", "канал", "сезон", "вышел", "экранах")
    private val BIO = listOf("родил", "детств", "образова", "семь", "жена", "муж", "умер", "жизн")
    private val FAME = listOf("извест", "создал", "автор", "награ", "стал", "счита", "знамен", "достопримеч")
    private val LOCATION = listOf("находит", "располож", "гранич", "населен", "км", "столиц", "регион")
    private val MEANING = listOf("значен", "важн", "влия", "использу", "применя", "позволя")

    /** «Зимородок – это птица…» → «**Зимородок** – это птица…»: термин в начале ответа видно сразу. */
    private fun boldTerm(sentence: String): String {
        val dash = TERM_DASH.find(sentence) ?: return sentence
        val raw = dash.groupValues[1]
        val term = raw.trim()
        if (term.isEmpty() || term.length > 40 || term.split(' ').size > 3) return sentence
        return "**$term**" + sentence.removePrefix(raw)
    }

    /** Пустое вступление в начале ответа: «Конечно.», «Отличный вопрос!», «Давай разберёмся с этим». */
    private val FILLER_LEAD = Regex(
        "^(?iu)\\s*(?:конечно|разумеется|хорошо|отлично|замечательно|интересный вопрос|отличный вопрос|" +
            "давай(?:те)?\\s+разбер(?:е|ё)мся(?:\\s+с\\s+этим(?:\\s+вопросом)?)?|давай(?:те)?\\s+поговорим|" +
            // Приветствие перед ответом: человек задал вопрос, а не поздоровался с ассистентом.
            "привет|приветствую|здравствуй(?:те)?|добрый\\s+(?:день|вечер)|доброе\\s+утро|" +
            // «Солнышко моё, я тут, готова помогать» — приветствие вместо ответа.
            "я\\s+тут|(?:я\\s+)?(?:готова|готов)\\s+помогать|чем\\s+могу\\s+помочь|слушаю(?:\\s+(?:вас|тебя))?|" +
            "всегда\\s+(?:рада|рад)\\s+помочь)" +
            "\\s*[,.!?:—-]\\s*",
    )

    /** «Согласно материалам, зимородок…» / «По материалам …» — слово в слово из промпта, человеку не нужно. */
    private val MATERIALS_TAIL = Regex("""(?iu)(?:^|(?<=[.!?]\s))(?:согласно|по)\s+материалам\s*[,:]?\s*""")

    /** Комментарий в квадратных скобках: модель так помечает свои домыслы, человеку он не нужен. */
    private val BRACKET_NOTE = Regex("""\s*\[[^\[\]]{3,400}]""")

    /** Ласковые обращения персонажа: в ответе по источникам это шум. */
    private const val ADDRESS =
        """(?:золотце|солнышко|солнце\s+моё|мой\s+хороший|моя\s+хорошая|дорогая|дорогой|родная|родной|милая|милый)"""

    /** «Золотце, солнышко моё, тебе сегодня расскажу…» — обращение в начале ответа. */
    private val ADDRESS_LEAD = Regex(
        "(?iu)^(?:$ADDRESS(?:[\\s,]+(?:$ADDRESS|моё|мой|моя)){0,2}[\\s,]*[,!—–-]\\s*){1,2}",
    )

    /** «Золотце, тебе интересно?» в конце ответа — вопрос ради вопроса. */
    private val ADDRESS_TAIL = Regex(
        "(?iu)(?:^|(?<=[.!?…]\\s))$ADDRESS[^.!?…]{0,60}[.!?…]\\s*$",
    )

    /**
     * Первое предложение — только чувства, без единого факта: «Как же я люблю рассказывать тебе правду!»
     * Человек ждёт ответ, а не признание в любви.
     */
    private val EMOTION_LEAD = Regex(
        "(?iu)^[^.!?…]{0,110}(?:люблю|обожаю|рада|счастлив\\w*|влюблен\\w*)[^.!?…]{0,110}!\\s*",
    )

    /** «По данным Википедии, …» — модель ссылается на источник в тексте; ссылки и так под ответом. */
    private val ATTRIBUTION = Regex(
        """(?iu)(?:^|(?<=[.!?]\s))(?:по\s+(?:данным|информации|сведениям)\s+(?:[а-яё]{3,20}|[«"][^»"]{3,40}[»"])\s*[,:]?|как\s+(?:сообщает|пишет)\s+[а-яё]{3,20}\s*[,:]?)\s*""",
    )
    private val TERM_DASH = Regex("""^([^—–]{2,40}?)\s*[—–]\s""")

    /**
     * Что слышно: только ответ. Список источников вслух не читается — вместо него одна короткая фраза,
     * что источники собраны и лежат ниже. Длинная библиография вслух утомляет и мешает ответу.
     */
    fun spoken(answer: String, sources: List<WebSource>): String {
        val clean = tidy(answer).lines().filterNot { isServiceLine(it) }.joinToString("\n").trim()
        if (sources.isEmpty()) return clean
        return "$clean $SOURCES_SAID"
    }

    /**
     * Служебная строка, которую модель пишет программе, а не человеку: «ПОИСК: последняя версия Windows».
     * Вслух её читать нельзя — человек слышит «поиск, рыбалка, щука, вода».
     */
    fun isServiceLine(text: String): Boolean = SEARCH_LINE.containsMatchIn(text.trim())

    /**
     * Убрать обрыв на конце строки: короткое слово без точки — скорее кусок обрезанного предложения,
     * чем его конец. Заодно ставим точку, если предложение её потеряло.
     */
    private fun uncut(line: String): String {
        val t = line.trim()
        if (t.length < 20) return line
        if (t.last() in ".,!?…»):;*") return line
        if (!t.last().isLetter()) return line
        val words = t.split(' ')
        // Последнее слово короче шести букв без точки — верный признак обрыва.
        if (words.size > 2 && words.last().length <= 5) return words.dropLast(1).joinToString(" ") + "."
        return t + "."
    }

    /**
     * Убирает то, из-за чего ответ выглядит повтором: ссылки, которые модель придумала сама
     * (настоящие ссылки приложение покажет ниже), и повторяющиеся предложения.
     */
    fun tidy(answer: String): String {
        var text = CitationManager.strip(answer).trim()
        if (text.isEmpty()) return text
        // «Золотце, привет!», «Конечно!», «Давай разберёмся с этим вопросом» — модель тянет время,
        // а человек ждёт ответ. Обращение может стоять перед вступлением, поэтому снимаем по кругу.
        repeat(3) {
            val before = text
            text = ADDRESS_LEAD.replace(FILLER_LEAD.replace(text, ""), "")
            text = EMOTION_LEAD.replace(text, "")
            if (text == before) return@repeat
        }
        text = MD_LINK.replace(text, "$1").replace(BROKEN_LINK, "$1")
        // Строка целиком про ссылку («Вот ссылки: https://…») не нужна: список источников приложим ниже.
        text = text.lineSequence()
            .filterNot { line -> URL.containsMatchIn(line) && line.trim().length < 200 || LINK_LINE.containsMatchIn(line) }
            .joinToString("\n")
        // «Согласно материалам, …» — служебная фраза для человека звучит как робот.
        // Модель иногда ставит комментарий в скобках: «… на Netflix. [Он разворачивается в городке…]».
        text = text.replace(BRACKET_NOTE, "")
        text = text.replace(MATERIALS_TAIL, "").replace(ATTRIBUTION, "")
        // Та же фраза в начале абзаца: «…\n\nПо данным Википедии, зимородок…» — `^` без MULTILINE
        // видит только начало всего текста, поэтому строки чистим по отдельности.
        text = text.lineSequence()
            .joinToString("\n") { line -> ATTRIBUTION.replace(MATERIALS_TAIL.replace(line, ""), "") }
        // Обращения персонажа («Золотце, солнышко моё, …») в ответе по источникам лишние: это факты.
        text = text.replace(ADDRESS_TAIL, "")
        if (text.isNotEmpty()) text = text.replaceFirstChar { it.uppercase() }
            .replace(Regex("""[ \t]{2,}"""), " ")
            .replace(Regex("""\n{3,}"""), "\n\n")
        // Пробел перед знаком препинания и висящая точка после обрыва — след копирования источника.
        // Пробел перед знаком препинания — след копирования источника: «сбор , от лат.».
        text = text.replace(Regex("""\s+([,.;:!?])"""), "$1")
        // Строка, оборванная посреди слова («…императорская власть никог»), в ответ не идёт:
        // модель повторяет за источником обрыв, и ответ выглядит сломанным.
        text = text.lineSequence().joinToString("\n") { line -> uncut(line) }
        text = dropRepeatedItems(text)
        // Из перечня остался один пункт: маркер «•» перед единственной фразой читается как поломка.
        text = unbulletSingleItem(text)
        // Пункты через пустую строку читаются как отдельные абзацы: перечень должен быть плотным.
        while (true) {
            val next = LOOSE_BULLETS.replace(text, "$1\n")
            if (next == text) break
            text = next
        }
        // Просьба о перечне, а в ответе проза, размеченная пунктами: «• Ловля щуки – один из самых…» —
        // это абзац, а не список. Читать такое списком трудно, поэтому возвращаем текст в абзац.
        text = unbulletProse(text)
        // Маленькая модель копирует разметку прошлого ответа и оставляет пустые заголовки
        // («**Внешний вид.**» без единого слова) — такой раздел только сбивает с толку.
        text = dropEmptyHeadings(text)
        // «…к солнцу. Вот ссылки на информацию:» — та же фраза, но внутри абзаца.
        text = text.lineSequence().joinToString("\n") { line ->
            if (line.isBlank()) line
            else SENTENCE.split(line).filterNot { LINK_ONLY.containsMatchIn(it) }.joinToString(" ").trim()
        }
        return dedupe(singleHeadings(text)).trim()
    }

    /** Заголовок раздела: «Внешний вид.», «Где встречается.» — модель любит повторять его дважды. */
    private val LEAD_HEADING = Regex(
        """(?iu)^(внешний\s+вид|образ\s+жизни(?:\s+и\s+питание)?|где\s+встречается|о\s+чём|герои(?:\s+и\s+актёры)?|""" +
            """что\s+это|подробности|значение|питание|размножение|интересные\s+факты)\.\s*""",
    )

    /** Один заголовок на ответ: второй такой же убираем, текст под ним оставляем. */
    private fun singleHeadings(text: String): String {
        val seen = HashSet<String>()
        return text.lineSequence().joinToString("\n") { line ->
            val heading = LEAD_HEADING.find(line) ?: return@joinToString line
            val name = heading.groupValues[1].lowercase().replace(Regex("""\s+"""), " ")
            if (seen.add(name)) line else line.removeRange(heading.range).trim()
        }
    }

    /** Одинаковые предложения и строки остаются один раз: маленькая модель любит повторяться. */
    private fun dedupe(text: String): String {
        val seen = HashSet<String>()
        return text.split('\n').joinToString("\n") { line ->
            if (line.isBlank()) return@joinToString line
            val sentences = SENTENCE.split(line).filter { it.isNotBlank() }
            // Строка целиком из повторов исчезает: иначе она вернётся как «сказано дважды».
            sentences.filter { sentence -> keep(sentence, seen) }.joinToString(" ")
        }.replace(Regex("""\n{3,}"""), "\n\n")
    }

    /** Решаем, новое ли предложение: ключ — буквы и цифры без регистра и знаков. */
    private fun keep(sentence: String, seen: MutableSet<String>): Boolean {
        val key = sentence.lowercase().replace(Regex("""[^\p{L}\p{N} ]"""), "").replace(Regex("""\s+"""), " ").trim()
        if (key.length < 15) return true
        // Повторяемость сравниваем только с тем, что осталось в ответе: отброшенное не должно
        // тянуть за собой следующие предложения, иначе от ответа не остаётся ничего.
        if (key in seen) return false
        // Маленькая модель повторяет мысль другими словами: «Сериал рассказывает о жизни семьи,
        // живущей в городке» и «Сериал рассказывает о жизни семьи в городке» — это одно и то же.
        val stems = ai.nova.core.nlp.TextAnalysis.stems(key).toSet()
        if (stems.size < 3) return true
        for (other in seen) {
            val otherStems = ai.nova.core.nlp.TextAnalysis.stems(other).toSet()
            if (otherStems.size < 3) continue
            val shared = stems.count { it in otherStems }.toDouble()
            if (shared / minOf(stems.size, otherStems.size) >= 0.75) return false
        }
        seen.add(key)
        return true
    }

    /**
     * «Вот ссылки на информацию:» без самих ссылок — пустая строка, её тоже убираем.
     *
     * Вместо `\b` стоит явная проверка «дальше не буква»: в Java `\b` знает только латиницу
     * и на кириллице не срабатывает вовсе, из-за чего такие фразы оставались в ответе.
     */
    private val LINK_LINE = Regex("""(?iu)^\s*(?:вот\s+|здесь\s+)?(?:ссылки|источники|литература|подробнее)(?![\p{L}\p{N}]).*[:：]?\s*$""")
    /** Та же фраза внутри абзаца: одно предложение, и в нём нет ничего, кроме ссылок. */
    private val LINK_ONLY = Regex("""(?iu)^\s*(?:вот\s+|здесь\s+)?(?:ссылки|источники|литература|подробнее)(?![\p{L}\p{N}])[^.!?]{0,60}[:：]?[.!?]*\s*$""")
    private val MD_LINK = Regex("""\[([^\]]+)]\((?:https?://)?[^)\s]+(?:\)|$)""")
    /** Ссылка с пробелом внутри скобок — модель так тоже пишет: «[зимородок]( зимородок)». */
    private val BROKEN_LINK = Regex("""\[([^\]]+)]\(\s*[^)]*\)""")
    private val URL = Regex("""https?://\S+""")
    private val SENTENCE = Regex("""(?<=[.!?…])\s+""")

    /** Одна и та же фраза про источники: её слышно вместо списка ссылок. */
    const val SOURCES_SAID = "Собрала источники и приложила их ниже."
}
