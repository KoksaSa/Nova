package ai.nova.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.Hint
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.voice.AppRestart
import ai.nova.app.voice.NovaVoice
import ai.nova.app.voice.NovaVoiceModels
import ai.nova.app.voice.VoiceFamily
import ai.nova.core.nlp.Gender
import ai.nova.core.voice.Stress
import kotlinx.coroutines.launch
import ai.nova.app.ui.components.captionStyle

/**
 * «Кто говорит»: встроенный «Голос Нова» (одинаково по-русски на любом телефоне)
 * или синтезатор телефона. Встроенные голоса скачиваются один раз (~65 МБ каждый).
 */
@Composable
fun NovaVoiceSection(c: AppContainer) {
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sample = "Привет! Я ${s.assistantName}. Так звучит мой голос."
    var restartFor by remember { mutableStateOf<NovaVoiceModels.Voice?>(null) }

    SectionLabel("Кто говорит")
    Group {
        val modes = listOf(
            Triple("auto", "Автоматически", "Голос Нова, если скачан; иначе — синтезатор телефона, если он точно говорит по-русски"),
            Triple("nova", "Голос Нова", "Встроенный: одинаково по-русски на любом телефоне, без интернета"),
            Triple("system", "Синтезатор телефона", "Google, Samsung и др. На некоторых телефонах читает русский неправильно"),
        )
        modes.forEachIndexed { i, (id, title, sub) ->
            if (i > 0) GroupDivider(inset = 52.dp)
            RadioRow(title, sub, s.voiceMode == id) { scope.launch { c.settings.setVoiceMode(id) } }
        }
    }

    // Род имени ассистента решает, какие голоса предлагать: мужское имя — мужские голоса, женское — женские.
    val gender = Gender.ofAssistant(s.assistantName)
    val voices = c.novaVoiceModels.forGender(gender)

    /** Выбор голоса: скачать, озвучить образец, а если его словарь не загрузить в этот процесс — предложить перезапуск. */
    fun choose(v: NovaVoiceModels.Voice) {
        scope.launch {
            c.settings.setNovaVoice(v.id)
            if (s.voiceMode == "system") c.settings.setVoiceMode("auto")
            if (!c.novaVoiceModels.download(v.id)) return@launch
            if (c.novaVoice.needsRestart(v.id)) restartFor = v else c.novaVoice.speak(sample, voice = v.id)
        }
    }

    @Composable
    fun VoiceRows(list: List<NovaVoiceModels.Voice>) {
        list.forEachIndexed { i, v ->
            if (i > 0) GroupDivider(inset = 16.dp)
            val state by c.novaVoiceModels.state(v.id).collectAsStateWithLifecycle()
            val selected = c.novaVoiceModels.effectiveFor(s.novaVoice, gender) == v.id
            val waitingRestart = selected && c.novaVoiceModels.isReady(v.id) && c.novaVoice.needsRestart(v.id)
            val status = when (val st = state) {
                NovaVoiceModels.State.Ready -> when {
                    waitingRestart -> "Выбран · заговорит после перезапуска"
                    selected -> "Выбран · работает без интернета"
                    else -> "Скачан"
                }
                NovaVoiceModels.State.Missing -> "скачать ${v.bytes / 1_000_000} МБ"
                is NovaVoiceModels.State.Downloading -> "Скачиваю… ${(st.progress * 100).toInt()}% · можно закрыть, продолжится с этого места"
                NovaVoiceModels.State.Installing -> "Устанавливаю…"
                is NovaVoiceModels.State.Failed -> "Не скачался: ${st.message}. Нажмите, чтобы повторить"
            }
            RowItem(
                title = v.title + if (selected) " ✓" else "",
                subtitle = "${v.subtitle} · $status",
                onClick = { choose(v) },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when (state) {
                            is NovaVoiceModels.State.Downloading, NovaVoiceModels.State.Installing ->
                                CircularProgressIndicator(Modifier.padding(end = 12.dp).size(22.dp), strokeWidth = 2.dp)
                            NovaVoiceModels.State.Ready -> Row {
                                if (waitingRestart) TextButton(onClick = { restartFor = v }) { Text("Перезапустить") }
                                else TextButton(onClick = { scope.launch { if (c.novaVoice.needsRestart(v.id)) restartFor = v else c.novaVoice.speak(sample, voice = v.id) } }) { Text("Слушать") }
                                if (!selected) TextButton(onClick = {
                                    scope.launch {
                                        c.novaVoiceModels.delete(v.id)
                                        c.settings.setNovaVoice(c.novaVoiceModels.effective(s.novaVoice))
                                    }
                                }) { Text("Удалить") }
                            }
                            else -> TextButton(onClick = { choose(v) }) { Text("Скачать") }
                        }
                    }
                },
            )
        }
    }

    SectionLabel("Голоса")
    Group { VoiceRows(voices) }
    Hint(
        "Голоса подбираются под имя ассистента: имя «Нова» или любое женское — женские голоса, мужское имя — мужские. " +
            "Чтобы список изменился, поменяйте имя выше.",
    )
    Hint("Модели любительские, тембры разные — послушайте несколько.")
    // Голос другого рода может звучать, пока подходящий не скачан — об этом честно говорим.
    val actual = c.novaVoiceModels.voice(c.novaVoiceModels.effectiveFor(s.novaVoice, gender))
    if (c.novaVoiceModels.isReady(actual.id) && !c.novaVoiceModels.matches(actual.id, gender)) {
        Hint(
            "Сейчас звучит «${actual.title}» — ${actual.gender.label} голос при имени «${s.assistantName}». " +
                "Скачайте голос нужного рода выше, и он заменит его сам.",
        )
    }
    Hint(
        "Голоса скачиваются один раз и проверяются по контрольной сумме, после чего работают без интернета: " +
            "текст ответов никуда не отправляется. Лицензии: Apache-2.0, Денис и Дмитрий — CC0, Ирина — датасет RHVoice, " +
            "Руслан — только некоммерческое использование.",
    )

    // Свои ударения видны, когда говорит голос, который их понимает: остальным знак ударения мешает.
    if (NovaVoice.processFamily == VoiceFamily.NOVA || (NovaVoice.processFamily == null && actual.family == VoiceFamily.NOVA)) {
        SectionLabel("Свои ударения")
        var stress by remember(s.speechStress) { mutableStateOf(s.speechStress) }
        Group {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NovaField(stress, { stress = it.take(4000) }, "Са́нька, Ната́лья, С+ургут…", singleLine = false, minLines = 2)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { scope.launch { c.settings.setSpeechStress(stress) } }, enabled = stress != s.speechStress) { Text("Сохранить") }
                    TextButton(onClick = { scope.launch { c.novaVoice.speak(Stress.strip(stress).split(Regex("""[\n,;]""")).map { it.substringAfter('=').trim() }.filter { it.isNotEmpty() }.take(6).joinToString(". ")) } }, enabled = stress.isNotBlank()) { Text("Слушать") }
                }
                val parsed = Stress.parseCustom(stress)
                Text(
                    if (stress.isBlank()) "Имена и слова, которые голос ставит не туда: по одному на строку, ударную гласную отметьте знаком «́» или плюсом перед ней — «С+анька»."
                    else "Понято слов: ${parsed.size}. Главнее встроенного словаря.",
                    style = captionStyle(),
                )
            }
        }
    }
    Text(
        "Стили звучания и скорость ниже работают и для голоса Нова.",
        style = captionStyle(),
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
    )

    restartFor?.let { v -> VoiceRestartDialog(v) { restartFor = null } }
}

/**
 * Голос со своим словарём произношения заговорит только после перезапуска: espeak-ng читает словарь
 * один раз на процесс. Спрашиваем явно, чтобы человек понимал, почему голос ещё звучит по-старому.
 */
@Composable
internal fun VoiceRestartDialog(v: NovaVoiceModels.Voice, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Перезапустить Нову?") },
        text = {
            Text(
                "«${v.title}» читает текст другим словарём произношения, а словарь загружается один раз при запуске. " +
                    "Нова закроется и откроется снова — это пара секунд, " +
                    "записи и настройки сохранятся. До перезапуска отвечает прежний голос.",
            )
        },
        confirmButton = { TextButton(onClick = { AppRestart.restart(context) }) { Text("Перезапустить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Позже") } },
    )
}
