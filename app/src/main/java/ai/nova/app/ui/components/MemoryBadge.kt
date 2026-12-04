package ai.nova.app.ui.components

import ai.nova.app.ui.theme.NovaRadius
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ai.nova.app.ui.theme.amberColor
import kotlinx.coroutines.delay
import java.util.Locale

/** Сколько памяти занято сейчас: для значка на главной. */
private data class MemoryLoad(val usedPercent: Int, val used: Long, val total: Long)

/** Раз в две секунды читаем состояние памяти: чаще — только батарею жечь. */
private const val REFRESH_MS = 2_000L

/**
 * Нагрузка на оперативную память в реальном времени.
 *
 * Зачем на главной: по ней видно, почему офлайн-модель отказалась отвечать («мало памяти»)
 * и когда телефону тяжело. Цифра маленькая и не мешает: место — в углу шапки.
 */
@Composable
fun MemoryBadge(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var load by remember { mutableStateOf<MemoryLoad?>(null) }
    LaunchedEffect(Unit) {
        val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        while (true) {
            if (am != null) {
                val info = android.app.ActivityManager.MemoryInfo()
                runCatching { am.getMemoryInfo(info) }.onSuccess {
                    val used = (info.totalMem - info.availMem).coerceAtLeast(0)
                    val percent = if (info.totalMem > 0) (used * 100 / info.totalMem).toInt() else 0
                    load = MemoryLoad(percent, used, info.totalMem)
                }
            }
            delay(REFRESH_MS)
        }
    }
    val state = load ?: return
    // Выше 85% телефон начинает убивать приложения — тогда цифра красная.
    val color = if (state.usedPercent >= 85) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier
            .clip(RoundedCornerShape(NovaRadius.pill))
            .background(color.copy(alpha = 0.10f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .semantics { contentDescription = "Оперативная память: занято ${gb(state.used)} из ${gb(state.total)} гигабайт" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("ОЗУ", style = MaterialTheme.typography.labelSmall, color = color.copy(alpha = 0.8f))
        Text(
            "${state.usedPercent}%",
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
    }
}

/** Байты в гигабайты с одним знаком: 7,6 — так человек и думает о памяти телефона. */
private fun gb(bytes: Long): String =
    String.format(Locale.forLanguageTag("ru"), "%.1f", bytes / 1_073_741_824.0)
