package com.orielly.family.ui

import android.Manifest
import android.app.DatePickerDialog
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.app.TimePickerDialog
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orielly.family.data.CalEvent
import com.orielly.family.data.Repo
import com.orielly.family.service.ReminderOption
import com.orielly.family.util.Fmt
import com.orielly.family.util.Perms
import com.orielly.family.util.QuickAdd
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private data class EditorState(val event: CalEvent?, val date: LocalDate)

private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy")

@Composable
fun CalendarScreen(events: List<CalEvent>, people: People, fid: String) {
    val ctx = LocalContext.current
    val today = LocalDate.now()
    var month by remember { mutableStateOf(YearMonth.now()) }
    var selected by remember { mutableStateOf(today) }
    var quick by rememberSaveable { mutableStateOf("") }
    var editor by remember { mutableStateOf<EditorState?>(null) }
    val byDate = remember(events) { events.groupBy { it.date } }

    fun submitQuick() {
        val p = QuickAdd.parse(quick, selected)
        if (p == null) {
            Toast.makeText(ctx, "Type what it is, e.g. \"Dentist Tue 3pm\"", Toast.LENGTH_SHORT).show()
            return
        }
        Repo.addEvent(fid, p.title, p.date, p.time, "both", "", people.me)
        selected = p.date
        month = YearMonth.from(p.date)
        quick = ""
        val at = p.time?.let { " at ${Fmt.time(it)}" } ?: ""
        Toast.makeText(ctx, "Added \"${p.title}\" · ${Fmt.day(p.date)}$at", Toast.LENGTH_SHORT).show()
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = quick,
                onValueChange = { quick = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Quick add: \"Dinner Fri 7pm\"") },
                leadingIcon = { Icon(Icons.Default.Add, null) },
                trailingIcon = {
                    if (quick.isNotBlank()) IconButton(onClick = { submitQuick() }) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Add")
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitQuick() }),
            )

            // ----- month header -----
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { month = month.minusMonths(1) }) { Icon(Icons.Default.ChevronLeft, "Previous month") }
                Text(
                    monthFmt.format(month), Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold
                )
                IconButton(onClick = { month = month.plusMonths(1) }) { Icon(Icons.Default.ChevronRight, "Next month") }
            }
            if (month != YearMonth.from(today) || selected != today) {
                TextButton(
                    onClick = { month = YearMonth.from(today); selected = today },
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) { Text("Back to today") }
            }

            // ----- weekday labels -----
            Row(Modifier.fillMaxWidth()) {
                listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                    Text(
                        it, Modifier.weight(1f), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(4.dp))

            // ----- month grid -----
            val first = month.atDay(1)
            val offset = first.dayOfWeek.value % 7 // Sunday first
            val days = month.lengthOfMonth()
            val rows = (offset + days + 6) / 7
            for (r in 0 until rows) {
                Row(Modifier.fillMaxWidth()) {
                    for (c in 0..6) {
                        val n = r * 7 + c - offset + 1
                        if (n in 1..days) {
                            val date = month.atDay(n)
                            DayCell(
                                day = n,
                                isToday = date == today,
                                isSelected = date == selected,
                                dots = byDate[date.toString()].orEmpty().take(3).map { people.color(it.who) },
                                modifier = Modifier.weight(1f),
                                onClick = { selected = date },
                            )
                        } else {
                            Spacer(Modifier.weight(1f).height(50.dp))
                        }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ----- selected day -----
            Text(Fmt.longDay(selected), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            val dayEvents = byDate[selected.toString()].orEmpty()
            if (dayEvents.isEmpty()) {
                Text("Nothing planned.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { editor = EditorState(null, selected) }, contentPadding = PaddingValues(0.dp)) {
                    Text("Add something on this day")
                }
            } else {
                dayEvents.forEach { e -> EventRow(e, people, showDate = false) { editor = EditorState(e, selected) } }
            }

            // ----- coming up -----
            val upcoming = events.filter { it.date >= today.toString() && it.date != selected.toString() }.take(6)
            if (upcoming.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text("Coming up", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                upcoming.forEach { e ->
                    EventRow(e, people, showDate = true) {
                        editor = EditorState(e, LocalDate.parse(e.date))
                    }
                }
            }
            Spacer(Modifier.height(96.dp))
        }

        FloatingActionButton(
            onClick = { editor = EditorState(null, selected) },
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
        ) { Icon(Icons.Default.Add, contentDescription = "New event") }
    }

    editor?.let { st -> EventEditor(st, people, fid) { editor = null } }
}

@Composable
private fun DayCell(day: Int, isToday: Boolean, isSelected: Boolean, dots: List<Color>, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.height(50.dp).padding(2.dp).clip(RoundedCornerShape(12.dp))
            .background(if (isSelected) scheme.primary else Color.Transparent)
            .then(if (isToday && !isSelected) Modifier.border(1.5.dp, scheme.primary, RoundedCornerShape(12.dp)) else Modifier)
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            "$day",
            color = if (isSelected) scheme.onPrimary else scheme.onSurface,
            fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal
        )
        Row(Modifier.height(8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            dots.forEach { col ->
                Box(Modifier.size(5.dp).background(if (isSelected) scheme.onPrimary else col, CircleShape))
            }
        }
    }
}

@Composable
private fun EventRow(e: CalEvent, people: People, showDate: Boolean, onClick: () -> Unit) {
    val date = runCatching { LocalDate.parse(e.date) }.getOrNull()
    val whenText = buildString {
        if (showDate && date != null) append(Fmt.day(date)).append(" · ")
        append(Fmt.time(e.time) ?: "All day")
        append(" · ").append(people.name(e.who))
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.width(5.dp).height(40.dp).background(people.color(e.who), RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (e.reminders.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.Alarm, "Has reminder", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(whenText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (e.notes.isNotBlank()) {
                Text(e.notes, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventEditor(state: EditorState, people: People, fid: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val e = state.event
    var title by remember(state) { mutableStateOf(e?.title ?: "") }
    var date by remember(state) { mutableStateOf(e?.let { runCatching { LocalDate.parse(it.date) }.getOrNull() } ?: state.date) }
    var time by remember(state) { mutableStateOf(e?.time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }) }
    var who by remember(state) { mutableStateOf(e?.who ?: "both") }
    var notes by remember(state) { mutableStateOf(e?.notes ?: "") }
    var reminders by remember(state) { mutableStateOf(e?.reminders?.toSet() ?: emptySet()) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Toast.makeText(ctx, "Allow notifications so the reminder alarm can sound", Toast.LENGTH_LONG).show()
    }
    var confirmDelete by remember(state) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (e == null) "New event" else "Edit event") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    title, { title = it }, Modifier.fillMaxWidth(), label = { Text("What") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                )
                OutlinedButton(onClick = {
                    DatePickerDialog(ctx, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.CalendarMonth, null); Spacer(Modifier.width(8.dp)); Text(Fmt.day(date))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = {
                        TimePickerDialog(ctx, { _, h, m -> time = LocalTime.of(h, m) }, time?.hour ?: 18, time?.minute ?: 0, false).show()
                    }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.Schedule, null); Spacer(Modifier.width(8.dp))
                        Text(time?.let { Fmt.time(it) } ?: "All day (tap to add a time)")
                    }
                    if (time != null) IconButton(onClick = { time = null }) { Icon(Icons.Default.Close, "Remove time") }
                }
                Text("Who's it for", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (listOf("both") + people.ids).forEach { id ->
                        FilterChip(
                            selected = who == id,
                            onClick = { who = id },
                            label = { Text(people.name(id)) },
                            leadingIcon = { Box(Modifier.size(10.dp).background(people.color(id), CircleShape)) }
                        )
                    }
                }
                Text("Remind us", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReminderOption.entries.forEach { opt ->
                        val on = opt.key in reminders
                        FilterChip(
                            selected = on,
                            onClick = {
                                reminders = if (on) reminders - opt.key else reminders + opt.key
                                if (!on && !Perms.notifications(ctx) && Build.VERSION.SDK_INT >= 33) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            label = { Text(opt.label) },
                            leadingIcon = if (on) {
                                { Icon(Icons.Default.Alarm, null, Modifier.size(18.dp)) }
                            } else null
                        )
                    }
                }
                if (reminders.isNotEmpty()) {
                    Text(
                        if (time == null) "Alarm sounds at 9:00 AM on both phones." else "Alarm sounds at ${Fmt.time(time!!)} on both phones.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(notes, { notes = it }, Modifier.fillMaxWidth(), label = { Text("Notes (optional)") }, minLines = 2)
                if (e != null) {
                    TextButton(onClick = { confirmDelete = true }) {
                        Text("Delete event", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = title.isNotBlank(), onClick = {
                val keys = ReminderOption.entries.map { it.key }.filter { it in reminders }
                if (e == null) Repo.addEvent(fid, title.trim(), date, time, who, notes.trim(), people.me, keys)
                else Repo.updateEvent(fid, e.id, title.trim(), date, time, who, notes.trim(), keys)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (confirmDelete && e != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete \"${e.title}\"?") },
            text = { Text("It will be removed from both phones.") },
            confirmButton = {
                TextButton(onClick = { Repo.deleteEvent(fid, e.id); confirmDelete = false; onDismiss() }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } }
        )
    }
}
