package ai.nova.app.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ai.nova.app.AppContainer
import ai.nova.app.ui.components.ConfirmDialog
import ai.nova.app.ui.components.EditorSheet
import ai.nova.app.ui.components.EmptyState
import ai.nova.app.ui.components.Group
import ai.nova.app.ui.components.GroupDivider
import ai.nova.app.ui.components.NovaFab
import ai.nova.app.ui.components.NovaField
import ai.nova.app.ui.components.NovaScreen
import ai.nova.app.ui.components.Pills
import ai.nova.app.ui.components.PrimaryButton
import ai.nova.app.ui.components.RowItem
import ai.nova.app.ui.components.SecondaryButton
import ai.nova.app.ui.components.SectionLabel
import ai.nova.app.ui.components.Segmented
import ai.nova.app.ui.components.rememberResumeTick
import ai.nova.core.assistant.RuFormat
import ai.nova.core.model.Reminder
import ai.nova.core.model.TaskItem
import ai.nova.core.nlp.RuDateTimeParser
import kotlinx.coroutines.launch
import ai.nova.app.ui.components.bodySecondaryStyle
import ai.nova.app.ui.theme.NovaSpace
import java.time.LocalDate

/** План → календарь телефона: одно нажатие вместо ручного ввода события. */
private fun addToCalendar(c: AppContainer, context: android.content.Context, title: String, at: java.time.Instant, allDay: Boolean, scope: kotlinx.coroutines.CoroutineScope) {
    scope.launch {
        val result = c.device.perform(ai.nova.core.assistant.DeviceCommand.CalendarEvent(title, at, allDay))
        android.widget.Toast.makeText(context, result.text, android.widget.Toast.LENGTH_LONG).show()
    }
}

/** Вкладка «Планы»: задачи и напоминания. */
@Composable
fun PlansScreen(c: AppContainer, segment: Int, onSegment: (Int) -> Unit) {
    val tasks by remember { c.store.tasks.observe() }.collectAsStateWithLifecycle(emptyList())
    val reminders by remember { c.store.reminders.observe() }.collectAsStateWithLifecycle(emptyList())
    val shopping by remember { c.store.shopping.observe() }.collectAsStateWithLifecycle(emptyList())
    val name = c.settings.settings.collectAsStateWithLifecycle().value.assistantName
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var adding by remember { mutableStateOf(false) }
    var editTask by remember { mutableStateOf<TaskItem?>(null) }
    var editReminder by remember { mutableStateOf<Reminder?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val today = c.time.today()
    val now = c.time.zonedNow().toLocalTime()
    val zone = c.time.zone()
    val resumeTick = rememberResumeTick()
    val exact = remember(resumeTick) { c.reminderScheduler.canScheduleExact() }
    val batteryOk = remember(resumeTick) { isBatteryExempt(context) }

    val active = tasks.count { !it.done }
    val scheduled = reminders.count { it.active }
    NovaScreen(
        title = "Планы",
        subtitle = "${RuFormat.count(active, "задача", "задачи", "задач")} · ${RuFormat.count(scheduled, "напоминание", "напоминания", "напоминаний")}",
        fab = { NovaFab(Icons.Rounded.Add, when (segment) { 0 -> "Добавить задачу"; 1 -> "Добавить напоминание"; else -> "Добавить в список" }) { adding = true } },
    ) {
        item(key = "segments") { Segmented(listOf("Задачи", "Напоминания", "Покупки"), segment, onSegment, Modifier.padding(bottom = NovaSpace.m)) }
        if (segment == 0) {
            item(key = "filters") { Pills(listOf("Активные", "Просроченные", "Готово"), filter, { filter = it }) }
            val shown = when (filter) {
                0 -> tasks.filter { !it.done }.sortedWith(compareBy({ it.dueDate == null }, { it.dueDate }, { it.dueTime }))
                1 -> tasks.filter { it.isOverdue(today, now) }
                else -> tasks.filter { it.done }
            }
            if (shown.isEmpty()) {
                item(key = "empty") { EmptyState(Icons.Rounded.TaskAlt, if (filter == 1) "Просроченных нет" else "Здесь пусто", "Скажите: «$name, добавь задачу купить продукты завтра»") }
            } else item(key = "tasks") {
                Group(Modifier.padding(top = NovaSpace.m)) {
                    shown.forEachIndexed { i, t ->
                        if (i > 0) GroupDivider(inset = 60.dp)
                        val overdue = t.isOverdue(today, now)
                        val due = t.dueDate?.let { d -> RuFormat.date(d, today) + (t.dueTime?.let { " ${RuFormat.time(it)}" } ?: "") }
                        RowItem(
                            title = t.title,
                            subtitle = listOfNotNull(due, t.details.takeIf { it.isNotBlank() }).joinToString(" · "),
                            titleColor = if (t.done) MaterialTheme.colorScheme.onSurfaceVariant else if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            onClick = { editTask = t },
                            leading = {
                                IconButton(onClick = {
                                    scope.launch {
                                        val upd = c.store.tasks.setDone(t.id, !t.done) ?: return@launch
                                        if (upd.done) ai.nova.core.assistant.TaskReminders.cancel(upd.title, c.store.reminders, c.reminderScheduler)
                                        else ai.nova.core.assistant.TaskReminders.schedule(upd, c.store.reminders, c.reminderScheduler, c.time.zone(), c.time.now())
                                    }
                                }, modifier = Modifier.size(32.dp)) {
                                    Icon(
                                        if (t.done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = if (t.done) "Вернуть в работу" else "Выполнено",
                                        tint = if (t.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        } else if (segment == 2) {
            listsPane(c, shopping, name, scope)
        } else {
            if (!exact && Build.VERSION.SDK_INT >= 31) item(key = "exact") {
                Surface(
                    onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) } },
                    shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
                ) {
                    Row(Modifier.padding(NovaSpace.l), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Text("Точные напоминания выключены — Android может задержать их. Нажмите, чтобы разрешить.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(start = NovaSpace.m))
                    }
                }
            }
            if (!batteryOk) item(key = "battery") {
                Surface(
                    onClick = { requestBatteryExemption(context) },
                    shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = NovaSpace.screen, vertical = NovaSpace.xs),
                ) {
                    Row(Modifier.padding(NovaSpace.l), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                        Text("Телефон может усыплять $name ради батареи — напоминания будут опаздывать. Нажмите, чтобы разрешить работу в фоне.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(start = NovaSpace.m))
                    }
                }
            }
            val upcoming = reminders.filter { it.active }.sortedBy { it.triggerAt }
            val past = reminders.filter { !it.active }.sortedByDescending { it.lastFiredAt ?: it.triggerAt }
            if (reminders.isEmpty()) item(key = "empty") { EmptyState(Icons.Rounded.Alarm, "Напоминаний нет", "Скажите: «$name, напомни завтра в 10 утра позвонить маме»") }
            if (upcoming.isNotEmpty()) {
                item(key = "up-label") { SectionLabel("Запланированные") }
                item(key = "up") {
                    Group {
                        upcoming.forEachIndexed { i, r ->
                            if (i > 0) GroupDivider(inset = 66.dp)
                            RowItem(
                                title = r.text, icon = Icons.Rounded.Alarm,
                                subtitle = RuFormat.dateTime(r.triggerAt, zone, c.time.now()) + (r.recurrence?.let { " · ${it.describeRu()}" } ?: ""),
                                onClick = { editReminder = r },
                            )
                        }
                    }
                }
            }
            if (past.isNotEmpty()) {
                item(key = "past-label") { SectionLabel("Прошедшие и отключённые") }
                item(key = "past") {
                    Group {
                        past.forEachIndexed { i, r ->
                            if (i > 0) GroupDivider()
                            RowItem(
                                title = r.text, titleColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                subtitle = RuFormat.dateTime(r.lastFiredAt ?: r.triggerAt, zone, c.time.now()),
                                onClick = { editReminder = r },
                            )
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        when (segment) {
            0 -> TaskEditor(c, null, onDismiss = { adding = false })
            1 -> ReminderCreator(c, onDismiss = { adding = false })
            else -> ShoppingAdder(c, onDismiss = { adding = false })
        }
    }
    editTask?.let { t -> TaskEditor(c, t, onDismiss = { editTask = null }) }
    editReminder?.let { r ->
        var askDelete by remember { mutableStateOf(false) }
        var pickError by remember(r.id) { mutableStateOf<String?>(null) }
        var text by rememberSaveable(r.id) { mutableStateOf(r.text) }

        fun cleanText(): String = text.trim().ifBlank { r.text }

        fun saveText() {
            val next = cleanText()
            if (next == r.text) return
            scope.launch {
                c.store.reminders.update(r.copy(text = next))
                editReminder = null
            }
        }

        /** День и время выбираются вручную: так можно вернуть прошедшее или отключённое напоминание. */
        fun chooseWhen() {
            val now = c.time.now()
            val base = r.triggerAt.atZone(zone)
            val suggested = if (base.toInstant().isAfter(now)) base else now.atZone(zone).plusHours(1)
            val date = DatePickerDialog(
                context,
                { _, year, month, day ->
                    TimePickerDialog(
                        context,
                        { _, hour, minute ->
                            val at = LocalDate.of(year, month + 1, day).atTime(hour, minute).atZone(zone).toInstant()
                            if (!at.isAfter(c.time.now())) {
                                pickError = "Это время уже прошло — выберите позже."
                            } else {
                                scope.launch {
                                    var updated = c.store.reminders.reactivate(r.id, at) ?: return@launch
                                    // Если текст поправили, но не нажали «Сохранить», перенос всё равно его сохранит.
                                    if (cleanText() != updated.text) {
                                        updated = c.store.reminders.update(updated.copy(text = cleanText()))
                                    }
                                    c.reminderScheduler.schedule(updated)
                                    android.widget.Toast.makeText(
                                        context,
                                        "Напомню " + RuFormat.dateTime(at, zone, c.time.now()),
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                    editReminder = null
                                }
                            }
                        },
                        suggested.hour, suggested.minute, true,
                    ).show()
                },
                suggested.year, suggested.monthValue - 1, suggested.dayOfMonth,
            )
            // Прошлый день выбрать нельзя: вернуть напоминание можно только вперёд.
            date.datePicker.minDate = c.time.today().atStartOfDay(zone).toInstant().toEpochMilli()
            date.show()
        }

        EditorSheet("Напоминание", onDismiss = { editReminder = null }) {
            NovaField(text, { text = it }, "О чём напомнить", singleLine = false)
            if (text.trim().isNotEmpty() && text.trim() != r.text) {
                PrimaryButton("Сохранить текст", ::saveText, modifier = Modifier.fillMaxWidth())
            }
            Text(
                (if (r.active) "Сработает " else "Было ") + RuFormat.dateTime(if (r.active) r.triggerAt else (r.lastFiredAt ?: r.triggerAt), zone, c.time.now()) +
                    (r.recurrence?.let { ", ${it.describeRu()}" } ?: ""),
                style = bodySecondaryStyle(),
            )
            if (!r.active) {
                Text(
                    "Напоминание можно вернуть: выберите новый день и время.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            pickError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                SecondaryButton("Удалить", { askDelete = true }, danger = true)
                if (r.active && r.recurrence == null) SecondaryButton("В календарь", {
                    addToCalendar(c, context, cleanText(), r.triggerAt, allDay = false, scope = scope)
                })
                Spacer(Modifier.weight(1f))
                if (r.active) PrimaryButton("Отключить", {
                    scope.launch { c.reminderScheduler.cancel(r.id); c.store.reminders.cancel(r.id) }
                    editReminder = null
                })
            }
            if (r.active) {
                SecondaryButton("Перенести на другой день", ::chooseWhen, modifier = Modifier.fillMaxWidth())
            } else {
                PrimaryButton("Включить и выбрать день", ::chooseWhen, modifier = Modifier.fillMaxWidth())
            }
        }
        if (askDelete) ConfirmDialog("Удалить напоминание?", "«${r.text}» будет удалено.", "Удалить", onConfirm = {
            scope.launch { c.reminderScheduler.cancel(r.id); c.store.reminders.delete(r.id) }
            editReminder = null
        }, onDismiss = { askDelete = false })
    }
}

@Composable
private fun TaskEditor(c: AppContainer, task: TaskItem?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val today = c.time.today()
    var title by rememberSaveable { mutableStateOf(task?.title.orEmpty()) }
    var details by rememberSaveable { mutableStateOf(task?.details.orEmpty()) }
    var askDelete by remember { mutableStateOf(false) }
    val parser = remember { RuDateTimeParser() }
    val parsed = remember(title) { parser.parse(title, today) }
    val dueDate = parsed.spec.date ?: parsed.spec.time?.let { today }
    EditorSheet(if (task == null) "Новая задача" else "Задача", onDismiss) {
        NovaField(title, { title = it }, "Что сделать", singleLine = false,
            supporting = when {
                task != null -> null
                dueDate != null -> "Срок: " + RuFormat.date(dueDate, today) + (parsed.spec.time?.let { " ${RuFormat.time(it)}" } ?: "")
                else -> "Срок можно написать словами: «завтра в 15:00 отправить отчёт»"
            })
        NovaField(details, { details = it }, "Подробности", singleLine = false, minLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            if (task != null) SecondaryButton("Удалить", { askDelete = true }, danger = true)
            val date = task?.dueDate ?: dueDate
            if (date != null) SecondaryButton("В календарь", {
                val zone = c.time.zone()
                val at = if (task != null && task.dueTime != null) date.atTime(task.dueTime).atZone(zone).toInstant()
                else if (task == null && parsed.spec.time != null) date.atTime(parsed.spec.time).atZone(zone).toInstant()
                else date.atStartOfDay(zone).toInstant()
                addToCalendar(c, context, (task?.title ?: title).ifBlank { "План" }, at, task?.dueTime == null && parsed.spec.time == null, scope)
            })
            Spacer(Modifier.weight(1f))
            PrimaryButton(if (task == null) "Добавить" else "Сохранить", {
                scope.launch {
                    if (task == null) {
                        val clean = parsed.remainder.ifBlank { title }.trim().replaceFirstChar { it.uppercase() }
                        val created = c.store.tasks.create(clean, details.trim(), dueDate, parsed.spec.time)
                        // Задача со временем — напоминание к сроку.
                        ai.nova.core.assistant.TaskReminders.schedule(created, c.store.reminders, c.reminderScheduler, c.time.zone(), c.time.now())
                    } else {
                        c.store.tasks.update(task.copy(title = title.trim(), details = details.trim()))
                    }
                }
                onDismiss()
            }, enabled = title.isNotBlank())
        }
    }
    if (askDelete && task != null) ConfirmDialog("Удалить задачу?", "«${task.title}» будет удалена.", "Удалить",
        onConfirm = {
            scope.launch {
                c.store.tasks.delete(task.id)
                ai.nova.core.assistant.TaskReminders.cancel(task.title, c.store.reminders, c.reminderScheduler)
            }
            onDismiss()
        }, onDismiss = { askDelete = false })
}

@Composable
private fun ReminderCreator(c: AppContainer, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val zone = c.time.zone()
    var text by rememberSaveable { mutableStateOf("") }
    var whenText by rememberSaveable { mutableStateOf("") }
    val parser = remember { RuDateTimeParser() }
    val spec = parser.parse(whenText, c.time.today()).spec
    val trigger = parser.resolveTrigger(spec, c.time.now(), zone)
    // «сегодня» без часа — спрашиваем время, а не берём прошедшие 9 утра.
    val todayNoTime = spec.date == c.time.today() && spec.time == null && spec.offset == null && spec.recurrence == null
    val valid = trigger != null && trigger.isAfter(c.time.now()) && !todayNoTime
    EditorSheet("Новое напоминание", onDismiss) {
        NovaField(text, { text = it }, "О чём напомнить", singleLine = false)
        NovaField(whenText, { whenText = it }, "Когда", placeholder = "в 18:00, через час, завтра в 10, каждый понедельник в 9")
        Column(Modifier.padding(start = 4.dp)) {
            Text(
                when {
                    whenText.isBlank() -> "Укажите время словами"
                    todayNoTime -> "Во сколько сегодня? Например: «сегодня в 18:00» или «через час»"
                    trigger == null -> "Время не распознано"
                    !valid -> "Это время уже прошло"
                    else -> "Сработает " + RuFormat.dateTime(trigger, zone, c.time.now()) + (parser.effectiveRecurrence(spec)?.let { ", ${it.describeRu()}" } ?: "")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (whenText.isNotBlank() && !valid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PrimaryButton("Создать", {
            val at = trigger ?: return@PrimaryButton
            scope.launch {
                val r = c.store.reminders.create(text.trim(), at, parser.effectiveRecurrence(spec), zone.id)
                c.reminderScheduler.schedule(r)
            }
            onDismiss()
        }, enabled = text.isNotBlank() && valid, modifier = Modifier.fillMaxWidth())
    }
}
