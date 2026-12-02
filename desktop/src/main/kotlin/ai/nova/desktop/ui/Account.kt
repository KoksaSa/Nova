package ai.nova.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ai.nova.core.auth.AuthState
import ai.nova.core.auth.DeviceLinkCodes
import ai.nova.core.qr.QrCodes
import ai.nova.core.sync.SyncStatus
import ai.nova.desktop.DesktopContainer
import ai.nova.desktop.DevicePairingController
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Аккаунт на компьютере. Пароль здесь не вводится: телефон уже вошёл в аккаунт,
 * поэтому компьютер показывает QR, а телефон считывает его — и оба устройства работают с одними данными.
 */
@Composable
internal fun AccountSection(c: DesktopContainer) {
    val auth by c.auth.state.collectAsState()
    val sync by c.syncStatus.collectAsState()
    val pairing by c.pairing.state.collectAsState()
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf<List<ai.nova.core.sync.SyncDevice>>(emptyList()) }
    var unlinking by remember { mutableStateOf<String?>(null) }
    val me = remember { c.deviceIdentity() }
    LaunchedEffect(auth, sync) { devices = c.syncedDevices() }

    when (val state = auth) {
        is AuthState.SignedIn -> {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Panel {
                    SectionLabel("Аккаунт")
                    Text(state.email, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Записи, задачи, напоминания и траты общие с телефоном. Изменения подтягиваются при запуске и каждые 10 минут.",
                        style = MaterialTheme.typography.bodySmall.copy(color = palette.muted),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Panel {
                    SectionLabel("Шифрование")
                    if (c.dataKeys.unlocked) {
                        Text(
                            "Записи зашифрованы на устройствах: в базе лежит только шифротекст, ключ есть только у вас.",
                            style = MaterialTheme.typography.bodySmall.copy(color = palette.muted),
                        )
                    } else {
                        // Ключ не пришёл со связкой (QR без секрета) — пароль аккаунта развернёт его.
                        Text(
                            "Ключ шифрования на этом компьютере ещё не развёрнут. Введите пароль аккаунта — он нужен только для ключа и на сервер не отправляется.",
                            style = MaterialTheme.typography.bodySmall.copy(color = palette.muted),
                        )
                        var password by remember { mutableStateOf("") }
                        var keyError by remember { mutableStateOf<String?>(null) }
                        Field(password, { password = it }, "Пароль аккаунта", secret = true, modifier = Modifier.padding(top = 10.dp))
                        keyError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                        }
                        AccentButton("Развернуть ключ", {
                            scope.launch {
                                if (c.unlockEncryption(password)) {
                                    password = ""
                                    keyError = null
                                    // Данные стали читаемыми — сразу подтягиваем записи с телефона.
                                    c.syncNow()
                                } else {
                                    keyError = "Пароль не подошёл к сохранённой копии ключа."
                                }
                            }
                        }, modifier = Modifier.padding(top = 10.dp))
                    }
                }
                Panel {
                    SectionLabel("Синхронизация")
                    Text(syncText(sync), style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AccentButton(
                            if (sync is SyncStatus.Running) "Синхронизирую…" else "Синхронизировать",
                            { scope.launch { c.syncNow() } },
                            enabled = sync !is SyncStatus.Running,
                        )
                        GhostButton("Выйти из аккаунта", { scope.launch { c.signOut() } })
                    }
                    Text(
                        "После выхода данные останутся в облаке — телефон их не потеряет.",
                        style = MaterialTheme.typography.bodySmall.copy(color = palette.faint),
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                Panel {
                    SectionLabel("Устройства")
                    if (devices.isEmpty()) {
                        Text(
                            "Пока только этот компьютер. Список обновится после обмена с сервером.",
                            style = MaterialTheme.typography.bodySmall.copy(color = palette.muted),
                        )
                    } else {
                        devices.forEach { d ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${d.name.ifBlank { if (d.platform == "windows") "Компьютер" else "Устройство" }} · ${seenText(d.lastSeen)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                if (d.id == me?.id) {
                                    Text("это устройство", style = MaterialTheme.typography.bodySmall.copy(color = palette.faint))
                                } else {
                                    GhostButton(
                                        if (unlinking == d.id) "Отвязываю…" else "Отвязать",
                                        {
                                            scope.launch {
                                                unlinking = d.id
                                                c.unlinkDevice(d.id)
                                                devices = c.syncedDevices()
                                                unlinking = null
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        Text(
                            "Отвязанное устройство выйдет из аккаунта при следующем обмене и забудет ключ.",
                            style = MaterialTheme.typography.bodySmall.copy(color = palette.faint),
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
        else -> {
            // Вход по QR: код показываем, пока экран открыт.
            DisposableEffect(Unit) {
                c.pairing.start()
                onDispose { c.pairing.cancel() }
            }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Panel {
                    SectionLabel("Вход по QR")
                    Text(
                        "Откройте Нову на телефоне → Настройки → Аккаунт → «Подключить компьютер» и наведите камеру на код.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.Center) {
                        when (val p = pairing) {
                            is DevicePairingController.State.Waiting -> PairingCode(p)
                            is DevicePairingController.State.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(p.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                                AccentButton("Попробовать снова", { c.pairing.start() }, modifier = Modifier.padding(top = 12.dp))
                            }
                            DevicePairingController.State.Idle -> Text("Готовлю код…", style = MaterialTheme.typography.bodyMedium)
                            is DevicePairingController.State.Linked -> Text("Готово: ${p.email}")
                        }
                    }
                }
                Panel {
                    SectionLabel("Без аккаунта")
                    Text(
                        "Нова работает и без него: записи хранятся только на этом компьютере, ничего не отправляется в сеть.",
                        style = MaterialTheme.typography.bodySmall.copy(color = palette.muted),
                    )
                }
            }
        }
    }
}

/** Время последней связи устройства: сегодня — часы, раньше — день и часы. */
private fun seenText(at: Instant?): String {
    if (at == null) return "—"
    val zoned = at.atZone(ZoneId.systemDefault())
    val format = if (zoned.toLocalDate() == java.time.LocalDate.now()) {
        DateTimeFormatter.ofPattern("HH:mm")
    } else {
        DateTimeFormatter.ofPattern("d MMM, HH:mm", java.util.Locale("ru"))
    }
    return format.format(zoned)
}

/** QR с кодом связки, сам код крупным шрифтом и обратный отсчёт до смены кода. */
@Composable
private fun PairingCode(state: DevicePairingController.State.Waiting) {
    val p = palette
    val qr = remember(state.pairing.code) { QrCodes.encode(state.pairing.qrText) }
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(state.expiresAt) {
        while (true) {
            now = Instant.now()
            delay(1_000)
        }
    }
    val left = (state.expiresAt.epochSecond - now.epochSecond).coerceAtLeast(0)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        // Белое поле вокруг кода обязательно: на тёмной теме камера иначе не находит границы.
        Box(
            Modifier.size(248.dp).clip(RoundedCornerShape(18.dp)).background(Color.White).padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(224.dp)) {
                val module = size.minDimension / qr.size
                for (y in 0 until qr.size) for (x in 0 until qr.size) {
                    if (!qr.isDark(x, y)) continue
                    drawRect(Color.Black, topLeft = Offset(x * module, y * module), size = Size(module + 0.5f, module + 0.5f))
                }
            }
        }
        Text(
            DeviceLinkCodes.human(state.pairing.code),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(top = 14.dp),
        )
        Text(
            if (left > 0) "Код действует ещё ${left} с — затем сменится сам" else "Обновляю код…",
            style = MaterialTheme.typography.bodySmall.copy(color = p.muted),
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            "Код можно ввести на телефоне вручную, если камера не читает экран.",
            style = MaterialTheme.typography.bodySmall.copy(color = p.faint),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

private fun syncText(status: SyncStatus): String = when (status) {
    SyncStatus.Idle -> "Ещё не выполнялась."
    SyncStatus.Running -> "Идёт обмен изменениями…"
    is SyncStatus.Done -> {
        val time = status.report.finishedAt?.let {
            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(it)
        }.orEmpty()
        if (status.report.ok) {
            val parts = buildList {
                if (status.report.pulled > 0) add("получено ${status.report.pulled}")
                if (status.report.pushed > 0) add("отправлено ${status.report.pushed}")
            }
            "Последняя синхронизация: $time${if (parts.isEmpty()) "" else " · " + parts.joinToString(", ")}"
        } else {
            "Последняя попытка: $time — ${status.report.error ?: "не удалось"}"
        }
    }
}
