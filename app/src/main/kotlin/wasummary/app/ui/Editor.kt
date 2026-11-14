package wasummary.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import wasummary.Chat
import wasummary.JobChat
import wasummary.Range
import wasummary.Schedule

private val windows = listOf(6 to "6 h", 12 to "12 h", 24 to "24 h", 72 to "3 days", 168 to "7 days")

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EditJobScreen(nav: Nav, s: Screen.Edit) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    val job = nav.draft ?: return
    fun update(f: (wasummary.Job) -> wasummary.Job) { nav.draft = f(job) }
    var timeDialog by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun save(): Boolean {
        val j = nav.draft!!
        if (j.chats.isEmpty()) { error = "Choose at least one chat."; return false }
        val named = if (j.name.isBlank()) j.copy(name = j.chats.first().name + if (j.chats.size > 1) " +${j.chats.size - 1}" else "") else j
        // Changing the range type resets "since last run" bookkeeping.
        repo.saveJob(named)
        Scheduler.schedule(ctx, named)
        nav.draft = named
        return true
    }

    Page(
        when { s.oneOff -> "Run once"; s.isNew -> "New job"; else -> "Edit job" }, nav,
        actions = { if (!s.isNew && !s.oneOff) TextButton(onClick = { confirmDelete = true }) { Text("Delete") } },
        bottom = {
            if (s.oneOff) {
                OutlinedButton(onClick = { if (save()) nav.replace(Screen.Edit(isNew = false, oneOff = false)) }, Modifier.weight(1f)) { Text("Save as job") }
                Button(onClick = { if (job.chats.isEmpty()) error = "Choose at least one chat." else nav.push(Screen.Run(job)) }, Modifier.weight(1f)) { Text("Run now") }
            } else {
                OutlinedButton(onClick = { if (save()) nav.push(Screen.Run(nav.draft!!)) }, Modifier.weight(1f)) { Text("Save & run") }
                Button(onClick = { if (save()) nav.pop() }, Modifier.weight(1f)) { Text("Save") }
            }
        },
    ) {
        if (!s.oneOff) item {
            OutlinedTextField(job.name, { v -> update { it.copy(name = v) } }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, placeholder = { Text("e.g. Morning digest") })
        }
        item {
            Section("Chats") {
                if (job.chats.isEmpty()) Hint("No chats chosen yet.")
                else Text(job.chats.joinToString(" · ") { it.name }, maxLines = 4, overflow = TextOverflow.Ellipsis)
                OutlinedButton(onClick = { error = null; nav.push(Screen.PickChats) }) { Text(if (job.chats.isEmpty()) "Choose chats" else "Change (${job.chats.size})") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        }
        item {
            Section("How far back") {
                val since = job.range is Range.SinceLastRun
                if (!s.oneOff) Row(Modifier.fillMaxWidth().clickable { update { it.copy(range = Range.SinceLastRun()) } }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(since, { update { it.copy(range = Range.SinceLastRun()) } })
                    Column { Text("Since this job last ran"); Hint("Nothing missed, nothing repeated. The first run covers the last 24 hours.") }
                }
                if (!s.oneOff) Row(Modifier.fillMaxWidth().clickable { update { it.copy(range = Range.LastHours(24)) } }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(!since, { update { it.copy(range = Range.LastHours(24)) } })
                    Text("A fixed window")
                }
                val r = job.range
                if (r is Range.LastHours) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    windows.forEach { (h, label) -> FilterChip(r.hours == h, { update { it.copy(range = Range.LastHours(h)) } }, { Text(label) }) }
                }
            }
        }
        if (!s.oneOff) item {
            Section("Schedule") {
                val sch = job.schedule
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Run automatically", Modifier.weight(1f))
                    Switch(sch != null, { on -> update { it.copy(schedule = if (on) Schedule(5, 0) else null) } })
                }
                if (sch != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("At", Modifier.padding(end = 8.dp))
                        OutlinedButton(onClick = { timeDialog = true }) { Text("%02d:%02d".format(sch.hour, sch.minute), style = MaterialTheme.typography.titleMedium) }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(7 to "S", 1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S").forEach { (d, l) ->
                            FilterChip(d in sch.days, {
                                update { it.copy(schedule = sch.copy(days = if (d in sch.days) sch.days - d else sch.days + d)) }
                            }, { Text(l) })
                        }
                    }
                    if (sch.hour in 0..2) Hint("WhatsApp backs up around 2 AM; a job before that sees the previous night's backup.")
                }
            }
        }
        item {
            Section("Instructions for the AI") {
                OutlinedTextField(
                    job.instructions, { v -> update { it.copy(instructions = v) } }, Modifier.fillMaxWidth().heightIn(min = 100.dp),
                    placeholder = { Text("Optional. e.g. “Write everything in English”, “Only exam dates and homework”, “Very short”.") },
                )
                Hint("Leave empty for the default: each chat summarized in its own language, with a “For you” section for mentions and replies to you.")
            }
        }
        item {
            Section("Model") {
                Text(job.model ?: "Default (${repo.defaultModel})")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { nav.push(Screen.Models(forJob = true)) }) { Text("Change") }
                    if (job.model != null) TextButton(onClick = { update { it.copy(model = null) } }) { Text("Use default") }
                }
            }
        }
        item {
            Section {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Notification"); Hint("Show the summary as a notification when it's ready.") }
                    Switch(job.notify, { v -> update { it.copy(notify = v) } })
                }
            }
        }
    }

    if (timeDialog) {
        val sch = job.schedule ?: Schedule(5, 0)
        val state = rememberTimePickerState(sch.hour, sch.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { timeDialog = false },
            confirmButton = { TextButton(onClick = { update { it.copy(schedule = sch.copy(hour = state.hour, minute = state.minute)) }; timeDialog = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { timeDialog = false }) { Text("Cancel") } },
            text = { TimeInput(state) },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete “${job.name}”?") },
            text = { Text("Its past results stay in History.") },
            confirmButton = { TextButton(onClick = { Scheduler.cancel(ctx, job); repo.deleteJob(job.id); confirmDelete = false; nav.home() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatPickerScreen(nav: Nav) {
    val ctx = LocalContext.current
    val job = nav.draft ?: return
    var chats by remember { mutableStateOf<List<Chat>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(0) } // 0 all, 1 groups, 2 private
    var selected by remember { mutableStateOf(job.chats.associateBy { it.id }) }

    LaunchedEffect(Unit) {
        try {
            chats = withContext(Dispatchers.IO) { ctx.app.backup.open().first.chats() }
        } catch (e: Exception) {
            error = e.message ?: e.toString()
        }
    }

    Page("Choose chats", nav, actions = {
        TextButton(onClick = { nav.draft = job.copy(chats = selected.values.toList()); nav.pop() }) { Text("Done (${selected.size})") }
    }) {
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search") }, singleLine = true)
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All", "Groups", "Private").forEachIndexed { i, l -> FilterChip(filter == i, { filter = i }, { Text(l) }) }
            }
        }
        when {
            error != null -> item { Section("Can't read the backup") { Text(error!!); TextButton(onClick = { nav.push(Screen.Settings) }) { Text("Open Settings") } } }
            chats == null -> item {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(); Text("Decrypting backup… (first time takes ~10 seconds)")
                }
            }
            else -> {
                val shown = chats!!.filter {
                    (filter == 0 || (filter == 1) == it.isGroup) && (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true))
                }
                items(shown, key = { it.id }) { c ->
                    val on = c.id in selected
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selected = if (on) selected - c.id else selected + (c.id to JobChat(c.id, c.name))
                        }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, null)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (on) FontWeight.SemiBold else null)
                            Hint((if (c.isGroup) "Group" else "Private") + " · last message " + whenText(c.lastMessageAt))
                        }
                    }
                }
            }
        }
    }
}
