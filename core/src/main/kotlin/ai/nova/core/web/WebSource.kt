package ai.nova.core.web

/**
 * Источник, который реально использовался при подготовке ответа.
 *
 * Хранится целиком (название, сайт, адрес, даты и фрагмент), чтобы ссылку можно было показать
 * под ответом и открыть, а не выдумывать её заново.
 */
data class WebSource(
    val title: String,
    val site: String,
    val url: String,
    /** Дата публикации, если сайт её сообщает (ISO-дата или её начало). */
    val published: String? = null,
    /** Дата обращения по ISO — когда Нова прочитала страницу. */
    val accessed: String,
    /** Фрагмент текста, на который опирался ответ. */
    val snippet: String,
) {
    /** Строка для модели: без разметки, кратко. */
    fun forModel(index: Int): String = buildString {
        append("[$index] ").append(title).append(" — ").append(site)
        published?.let { append(", ").append(it) }
        append('\n').append(snippet)
    }
}
