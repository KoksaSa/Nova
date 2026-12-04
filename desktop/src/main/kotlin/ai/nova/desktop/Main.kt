package ai.nova.desktop

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import ai.nova.core.util.Logger
import ai.nova.desktop.ui.Accent
import ai.nova.desktop.ui.ReminderPopups
import ai.nova.desktop.ui.NovaTheme
import ai.nova.desktop.ui.MainWindow
import ai.nova.desktop.ui.DesktopWidget
import ai.nova.desktop.ui.Section
import ai.nova.desktop.ui.WhatsNewAutoShow
import ai.nova.desktop.voice.VoiceController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import javax.swing.JOptionPane
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    // Кириллица из Vosk: JNA по умолчанию раскодирует строки из C в ANSI-кодовой странице Windows
    // (на русской системе — 1251), а модель отдаёт UTF-8. Отсюда были кракозябры в распознанной речи.
    System.setProperty("jna.encoding", "UTF-8")
    // Сертификаты системы: иначе в сети с корпоративным прокси HTTPS к серверу не проходит.
    SystemCertificates.install()
    val dataDir = DesktopContainer.defaultDataDir()
    val log = FileLogSink.install(dataDir)
    Logger.i("App", "Нова ${AppVersion.current} запускается")
    // Повторный запуск (ярлык, автозагрузка) только показывает уже открытую Нова.
    val showRequests = MutableStateFlow(0)
    val instance = SingleInstance.acquire(dataDir) { showRequests.update { it + 1 } }
    if (instance == null) {
        Logger.i("App", "Нова уже запущена — показываю её окно")
        return
    }
    val c = try {
        DesktopContainer(dataDir)
    } catch (e: Throwable) {
        Logger.e("App", "Не удалось запуститься", e)
        JOptionPane.showMessageDialog(
            null, "Нова не смогла открыть свои данные:\n${e.message ?: e::class.simpleName}\n\nПапка данных: ${dataDir.absolutePath}\nЖурнал: ${log.path.absolutePath}",
            "Нова", JOptionPane.ERROR_MESSAGE,
        )
        instance.release()
        exitProcess(1)
    }
    // Обычный выход идёт через close(); хук — страховка для kill/Ctrl-C: llama-server не должен остаться сиротой.
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { c.settings.flush(); c.llm.close() } })
    Autostart.refresh()
    // Напоминания приходят, только пока Нова запущена: при первом запуске включаем автозапуск (выключается в настройках).
    if (Autostart.supported && !c.settings.value.autostartOffered) {
        if (Autostart.set(true)) Logger.i("App", "Включён запуск вместе с Windows")
        c.settings.update { it.copy(autostartOffered = true) }
    }
    val startHidden = Autostart.TRAY_FLAG in args
    var closed = false
    fun shutdown() {
        if (closed) return
        closed = true
        Logger.i("App", "Выход")
        c.close()
        instance.release()
    }

    application {
        var visible by remember { mutableStateOf(!startHidden) }
        var section by remember { mutableStateOf(Section.HOME) }
        // Тема системы читается внутри окна; окно напоминаний берёт её отсюда.
        var systemDarkNow by remember { mutableStateOf(true) }
        val tray = rememberTrayState()
        // Значок тот же, что на телефоне: окно, панель задач, трей и установщик.
        val icon: Painter = painterResource("icons/nova.png")
        val settings by c.settings.state.collectAsState()
        val initial = remember { c.settings.value }
        val windowState = rememberWindowState(
            placement = if (initial.windowMaximized) WindowPlacement.Maximized else WindowPlacement.Floating,
            position = savedPosition(initial),
            size = DpSize(initial.windowWidth.dp, initial.windowHeight.dp),
        )

        LaunchedEffect(Unit) {
            // Напоминание: окно поверх всех программ со звуком (не зависит от уведомлений Windows) и уведомление в трее.
            ReminderTicker(c) { fired ->
                if (c.settings.value.reminderPopup) c.alerts.show(fired.title, fired.text, fired.note, fired.routine)
                else if (c.settings.value.reminderSound) ReminderAlerts.Chime.play(c.settings.value.speaker)
                runCatching { tray.sendNotification(Notification(fired.title, fired.full, Notification.Type.Info)) }
            }.start()
            delay(3_000)
            c.voice.warmUp()
            // Ждали имя в прошлый раз — продолжаем ждать и после перезапуска.
            if (c.settings.value.wakeWord) c.voice.startWakeWord()
            // Обновления: при запуске и дальше раз в 12 часов.
            while (true) {
                delay(10_000)
                c.updates.check()
                delay(12L * 3600 * 1000)
            }
        }
        LaunchedEffect(Unit) {
            showRequests.drop(1).collect { visible = true; windowState.isMinimized = false }
        }
        // Размер и положение окна запоминаются (запись настроек и так отложенная, диск не дёргается).
        LaunchedEffect(windowState) {
            snapshotFlow { Triple(windowState.size, windowState.position, windowState.placement) }.drop(1).collect { (size, pos, placement) ->
                c.settings.update { v ->
                    when (placement) {
                        WindowPlacement.Maximized -> v.copy(windowMaximized = true)
                        WindowPlacement.Floating -> v.copy(
                            windowMaximized = false,
                            windowWidth = if (size.isSpecified) size.width.value.toInt() else v.windowWidth,
                            windowHeight = if (size.isSpecified) size.height.value.toInt() else v.windowHeight,
                            windowX = (pos as? WindowPosition.Absolute)?.x?.value?.toInt() ?: v.windowX,
                            windowY = (pos as? WindowPosition.Absolute)?.y?.value?.toInt() ?: v.windowY,
                        )
                        else -> v
                    }
                }
            }
        }

        fun quit() { shutdown(); exitApplication() }

        // Закрытие окна прячет Нова в трей: напоминания продолжают приходить. Выход — из меню значка.
        Tray(
            icon = icon, state = tray, tooltip = settings.assistantName,
            onAction = { visible = true; windowState.isMinimized = false },
            menu = {
                Item("Открыть ${settings.assistantName}", onClick = { visible = true; windowState.isMinimized = false })
                CheckboxItem(
                    "Ждать имя «${settings.assistantName}»", checked = settings.wakeWord,
                    onCheckedChange = { on ->
                        c.settings.update { it.copy(wakeWord = on) }
                        if (on) c.voice.startWakeWord() else c.voice.stopWakeWord()
                    },
                )
                CheckboxItem(
                    "Значок на рабочем столе", checked = settings.widgetOn,
                    onCheckedChange = { on -> c.settings.update { it.copy(widgetOn = on) } },
                )
                Item("Новая заметка", onClick = { visible = true; windowState.isMinimized = false; section = Section.RECORDS })
                Item("Планы", onClick = { visible = true; windowState.isMinimized = false; section = Section.PLANS })
                Separator()
                Item("Выход", onClick = { quit() })
            },
        )
        Window(
            onCloseRequest = {
                visible = false
                c.voice.stopAll()
                if (!c.settings.value.trayHintShown) {
                    tray.sendNotification(Notification(settings.assistantName, "Я осталась в трее — напоминания будут приходить. Выйти можно через значок справа внизу.", Notification.Type.Info))
                    c.settings.update { it.copy(trayHintShown = true) }
                }
            },
            visible = visible,
            title = settings.assistantName,
            icon = icon,
            state = windowState,
            onPreviewKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) return@Window false
                when {
                    // Ctrl+Пробел — голос с любой вкладки; Esc — замолчать (только когда голос активен, иначе Esc нужен меню и диалогам).
                    e.isCtrlPressed && e.key == Key.Spacebar -> { c.voice.toggle(); true }
                    e.key == Key.Escape && c.voice.state.value !is VoiceController.State.Idle -> { c.voice.stopAll(); true }
                    // Ctrl+1…5 — вкладки.
                    e.isCtrlPressed && e.key in SECTION_KEYS -> { section = Section.entries[SECTION_KEYS.indexOf(e.key)]; true }
                    else -> false
                }
            },
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = java.awt.Dimension(960, 640)
                if (visible) window.toFront()
            }
            LaunchedEffect(Unit) { showRequests.drop(1).collect { window.toFront(); window.requestFocus() } }
            val systemDark = isSystemInDarkTheme()
            LaunchedEffect(systemDark) { systemDarkNow = systemDark }
            NovaTheme(settings.darkTheme ?: systemDark, Accent.of(settings.accent)) {
                MainWindow(c, systemDark, section) { section = it }
                // «Что нового» после обновления — один раз, поверх любого раздела.
                WhatsNewAutoShow(c)
            }
        }
        // Плавающий значок на рабочем столе: поговорить, не открывая программу.
        DesktopWidget(c, dark = settings.darkTheme ?: systemDarkNow, accent = Accent.of(settings.accent)) {
            visible = true; windowState.isMinimized = false; section = Section.HOME
        }
        ReminderPopups(c, dark = settings.darkTheme ?: systemDarkNow, accent = Accent.of(settings.accent)) {
            visible = true; windowState.isMinimized = false; section = Section.PLANS
        }
    }
    shutdown()
}

private val SECTION_KEYS = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five)

/** Сохранённое положение окна — только если оно попадает на подключённый сейчас монитор. */
private fun savedPosition(v: DesktopSettings.Values): WindowPosition {
    val x = v.windowX ?: return WindowPosition.PlatformDefault
    val y = v.windowY ?: return WindowPosition.PlatformDefault
    val visible = runCatching {
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { d ->
            d.defaultConfiguration.bounds.intersects(Rectangle(x, y, 200, 80))
        }
    }.getOrDefault(false)
    return if (visible) WindowPosition(x.dp, y.dp) else WindowPosition.PlatformDefault
}
