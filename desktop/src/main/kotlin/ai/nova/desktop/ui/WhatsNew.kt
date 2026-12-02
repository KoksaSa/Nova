package ai.nova.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import ai.nova.desktop.DesktopContainer

/**
 * «Что нового»: изменения по версиям для Windows-клиента. Открывается сам после обновления программы
 * и вручную из «О программе».
 *
 * Пункты идут обычным текстом во всю ширину карточки и переносятся на сколько нужно строк:
 * изменения нужно уметь дочитать.
 */
@Composable
fun WhatsNewDialog(releases: List<Release>, version: String, onDismiss: () -> Unit) {
    NovaDialog("Что нового", onDismiss, width = 620.dp) {
        Text(
            buildString {
                append(version)
                append(" · установлено на этом компьютере")
                if (releases.size > 1) append(" · ниже история прошлых обновлений")
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.muted,
        )
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(top = 6.dp),
        ) {
            releases.forEach { release ->
                ReleaseHeader(release.version, release.title)
                release.sections.forEach { section ->
                    SectionTitle(section.title)
                    section.items.forEach { ChangeRow(it) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalArrangement = Arrangement.End) {
            AccentButton("Понятно", onDismiss)
        }
    }
}

/** Заголовок версии: номер в плашке и название релиза. */
@Composable
private fun ReleaseHeader(version: String, title: String) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
        Box(
            Modifier.clip(RoundedCornerShape(8.dp)).background(palette.accent.copy(alpha = 0.14f))
                .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            Text(version, style = MaterialTheme.typography.labelLarge, color = palette.accent)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    }
}

/** Заголовок раздела внутри версии: «Аккаунт», «Голос и звук» — чтобы список читался по темам. */
@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = palette.accent,
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp),
    )
}

/** Один пункт изменений: маркер и текст без ограничения строк. */
@Composable
private fun ChangeRow(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.Start) {
        Box(Modifier.padding(top = 8.dp).size(5.dp).clip(CircleShape).background(palette.accent))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = palette.text, modifier = Modifier.weight(1f))
    }
}

/**
 * Показывает «Что нового» один раз после обновления программы — по сравнению с прошлым запуском.
 * Если версия не менялась, ничего не открывает.
 */
@Composable
fun WhatsNewAutoShow(c: DesktopContainer) {
    val settings by c.settings.state.collectAsState()
    val current = c.updates.current
    var releases by remember { mutableStateOf<List<Release>?>(null) }
    LaunchedEffect(settings.seenVersion, current) {
        if (releases == null && Changelog.hasUnseen(current, settings.seenVersion)) releases = Changelog.since(settings.seenVersion)
    }
    val shown = releases
    if (shown != null && shown.isNotEmpty()) {
        WhatsNewDialog(shown, current) {
            c.settings.update { it.copy(seenVersion = current) }
            releases = null
        }
    }
}
