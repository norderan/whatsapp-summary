package wasummary.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wasummary.Chat
import wasummary.JobChat
import wasummary.Range
import wasummary.Schedule
import wasummary.SummaryStyle

private val windows = listOf(6 to "6 h", 12 to "12 h", 24 to "24 h", 72 to "3 days", 168 to "7 days")

private val weekDays = listOf(
    7 to ("Sun" to "Sunday"),
    1 to ("Mon" to "Monday"),
    2 to ("Tue" to "Tuesday"),
    3 to ("Wed" to "Wednesday"),
    4 to ("Thu" to "Thursday"),
    5 to ("Fri" to "Friday"),
    6 to ("Sat" to "Saturday"),
)

private val instructionPresets = listOf(
    "Write everything in English",
    "Action items, deadlines & dates only",
    "Very brief bullets",
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EditJobScreen(nav: Nav, s: Screen.Edit) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    val job = nav.draft ?: return
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    fun update(f: (wasummary.Job) -> wasummary.Job) {
        nav.draft = f(nav.draft ?: job)
    }

    var timeDialog by remember { mutableStateOf(false) }
    var useTimeKeyboardInput by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }

    val hasChanges = job != nav.draftOriginal
    val chatsInvalid = submitted && job.chats.isEmpty()
    val daysInvalid = submitted && !s.oneOff && job.schedule?.days?.isEmpty() == true

    fun handleBack() {
        if (hasChanges) confirmDiscard = true else nav.pop()
    }

    BackHandler(enabled = hasChanges) { handleBack() }

    fun validateAndSave(): Boolean {
        submitted = true
        val current = nav.draft ?: return false
        if (current.chats.isEmpty()) {
            scope.launch { listState.animateScrollToItem(if (s.oneOff) 0 else 1) }
            return false
        }
        if (!s.oneOff && current.schedule?.days?.isEmpty() == true) {
            scope.launch { listState.animateScrollToItem(4) }
            return false
        }
        val named = if (current.name.isBlank()) {
            current.copy(
                name = current.chats.first().name +
                    if (current.chats.size > 1) " +${current.chats.size - 1}" else ""
            )
        } else {
            current.copy(name = current.name.trim())
        }
        repo.saveJob(named)
        Scheduler.schedule(ctx, named)
        nav.draft = named
        nav.draftOriginal = named
        return true
    }

    Page(
        title = when {
            s.oneOff -> "Quick summary"
            s.isNew -> "New digest"
            else -> "Edit digest"
        },
        nav = nav,
        listState = listState,
        onBack = ::handleBack,
        actions = {
            if (!s.isNew && !s.oneOff) {
                IconButton(onClick = { confirmDelete = true }) {
                    AppIcon(R.drawable.ic_delete, contentDescription = "Delete digest")
                }
            }
        },
        bottom = {
            if (s.oneOff) {
                OutlinedButton(
                    onClick = {
                        if (validateAndSave()) {
                            nav.replace(Screen.Edit(isNew = false, oneOff = false))
                            scope.launch { nav.snackbar.showSnackbar("Saved as digest") }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Save as digest") }
                Button(
                    onClick = {
                        submitted = true
                        if (job.chats.isNotEmpty()) nav.openRunSheet(job)
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Run now") }
            } else {
                OutlinedButton(
                    onClick = { if (validateAndSave()) nav.openRunSheet(nav.draft!!) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Save & run") }
                Button(
                    onClick = {
                        if (validateAndSave()) {
                            nav.pop()
                            scope.launch { nav.snackbar.showSnackbar("Digest saved") }
                        }
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                ) { Text("Save") }
            }
        },
    ) {
        if (!s.oneOff) {
            item(key = "name") {
                SectionCard(title = "Digest name") {
                    OutlinedTextField(
                        value = job.name,
                        onValueChange = { v -> update { it.copy(name = v) } },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Name (optional)") },
                        placeholder = { Text("e.g. Morning digest") },
                        supportingText = { Text("Leave blank to auto-name from your chosen chats.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    )
                }
            }
        }

        item(key = "chats") {
            SectionCard(
                title = "Chats",
                subtitle = if (job.chats.isEmpty()) "Required · choose at least one chat" else "${job.chats.size} selected",
                icon = R.drawable.ic_group,
            ) {
                if (job.chats.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        job.chats.forEach { chat ->
                            InputChip(
                                selected = true,
                                onClick = { update { it.copy(chats = it.chats.filterNot { c -> c.id == chat.id }) } },
                                label = { Text(chat.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = {
                                    AppIcon(R.drawable.ic_close, contentDescription = "Remove ${chat.name}", modifier = Modifier.size(16.dp))
                                },
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = { nav.push(Screen.PickChats) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (job.chats.isEmpty()) "Choose chats" else "Edit chats (${job.chats.size})")
                }
                if (chatsInvalid) {
                    InlineError("Choose at least one chat to summarize.")
                }
            }
        }

        item(key = "style") {
            SectionCard(title = "Summary format", icon = R.drawable.ic_digests) {
                val perChat = job.style == SummaryStyle.PER_CHAT
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .selectable(selected = perChat, role = Role.RadioButton) {
                            update { it.copy(style = SummaryStyle.PER_CHAT) }
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(selected = perChat, onClick = null)
                    Column {
                        Text("Per chat", fontWeight = FontWeight.Medium)
                        Hint("Separate summary section for each chat.")
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .selectable(selected = !perChat, role = Role.RadioButton) {
                            update { it.copy(style = SummaryStyle.GENERAL) }
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioButton(selected = !perChat, onClick = null)
                    Column {
                        Text("One general summary", fontWeight = FontWeight.Medium)
                        Hint("Combine all selected chats into a single overview.")
                    }
                }
            }
        }

        item(key = "window") {
            SectionCard(title = "Time window", icon = R.drawable.ic_history) {
                val since = job.range is Range.SinceLastRun
                if (!s.oneOff) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .selectable(selected = since, role = Role.RadioButton) {
                                update { it.copy(range = Range.SinceLastRun()) }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = since, onClick = null)
                        Column {
                            Text("Since last run", fontWeight = FontWeight.Medium)
                            Hint("Nothing missed, nothing repeated. First run covers 24 hours.")
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .selectable(selected = !since, role = Role.RadioButton) {
                                update { it.copy(range = Range.LastHours(24)) }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = !since, onClick = null)
                        Text("Fixed window", fontWeight = FontWeight.Medium)
                    }
                }
                val r = job.range
                if (r is Range.LastHours) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        windows.forEach { (h, label) ->
                            FilterChip(
                                selected = r.hours == h,
                                onClick = { update { it.copy(range = Range.LastHours(h)) } },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
        }

        if (!s.oneOff) {
            item(key = "schedule") {
                val sch = job.schedule
                SectionCard(title = "Schedule", icon = R.drawable.ic_schedule) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .toggleable(value = sch != null, role = Role.Switch) { on ->
                                update { it.copy(schedule = if (on) Schedule(7, 0) else null) }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Run automatically", fontWeight = FontWeight.Medium)
                            Hint("Runs in the background and sends a notification.")
                        }
                        Switch(checked = sch != null, onCheckedChange = null)
                    }

                    if (sch != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Time", fontWeight = FontWeight.Medium)
                            OutlinedButton(
                                onClick = { timeDialog = true },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text("%02d:%02d".format(sch.hour, sch.minute), style = MaterialTheme.typography.titleMedium)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(
                                onClick = { update { it.copy(schedule = sch.copy(days = (1..7).toSet())) } },
                                label = { Text("Every day") },
                            )
                            AssistChip(
                                onClick = { update { it.copy(schedule = sch.copy(days = (1..5).toSet())) } },
                                label = { Text("Weekdays") },
                            )
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            weekDays.forEach { (d, labels) ->
                                val (shortLabel, fullLabel) = labels
                                FilterChip(
                                    selected = d in sch.days,
                                    onClick = {
                                        update {
                                            it.copy(schedule = sch.copy(days = if (d in sch.days) sch.days - d else sch.days + d))
                                        }
                                    },
                                    label = { Text(shortLabel) },
                                    modifier = Modifier.semantics { contentDescription = fullLabel },
                                )
                            }
                        }

                        if (daysInvalid) {
                            InlineError("Choose at least one day, or turn off automatic scheduling.")
                        } else if (sch.hour in 0..2) {
                            Hint("WhatsApp creates its local backup around 2:00 AM; earlier runs read the previous night's backup.")
                        }
                    }
                }
            }
        }

        item(key = "ai-options") {
            val modelSummary = job.model ?: "Default model"
            val notifySummary = if (job.notify) "Notify on" else "Silent"
            val hasCustom = job.instructions.isNotBlank() || job.model != null || !job.notify

            ExpandableSection(
                title = "AI & notification options",
                summary = "$modelSummary · $notifySummary" + if (job.instructions.isNotBlank()) " · Custom prompt" else "",
                icon = R.drawable.ic_settings,
                initiallyExpanded = hasCustom,
            ) {
                Text("Custom instructions (optional)", fontWeight = FontWeight.Medium)
                Hint(
                    if (job.style == SummaryStyle.GENERAL) {
                        "Leave blank for the default: one combined summary across all chats, with a “For you” section for mentions and replies."
                    } else {
                        "Leave blank for the default: each chat in its own language, with a “For you” section for mentions and replies."
                    }
                )
                OutlinedTextField(
                    value = job.instructions,
                    onValueChange = { v -> update { it.copy(instructions = v) } },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp),
                    placeholder = { Text("e.g. Write in English, focus on deadlines…") },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    instructionPresets.forEach { preset ->
                        AssistChip(
                            onClick = {
                                val next = if (job.instructions.isBlank()) preset else "${job.instructions.trim()}\n$preset"
                                update { it.copy(instructions = next) }
                            },
                            label = { Text(preset) },
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable { nav.push(Screen.Models(forJob = true)) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("AI model", fontWeight = FontWeight.Medium)
                        Hint(job.model ?: "Default (${repo.defaultModel})")
                    }
                    if (job.model != null) {
                        TextButton(onClick = { update { it.copy(model = null) } }) { Text("Reset") }
                    }
                    AppIcon(R.drawable.ic_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .toggleable(value = job.notify, role = Role.Switch) { v ->
                            update { it.copy(notify = v) }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Notification", fontWeight = FontWeight.Medium)
                        Hint("Show the summary as a notification when ready.")
                    }
                    Switch(checked = job.notify, onCheckedChange = null)
                }
            }
        }
    }

    if (timeDialog) {
        val sch = job.schedule ?: Schedule(7, 0)
        val state = rememberTimePickerState(sch.hour, sch.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { timeDialog = false },
            title = {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Schedule time", Modifier.weight(1f))
                    TextButton(onClick = { useTimeKeyboardInput = !useTimeKeyboardInput }) {
                        Text(if (useTimeKeyboardInput) "Dial" else "Keyboard")
                    }
                }
            },
            text = {
                if (useTimeKeyboardInput) TimeInput(state) else TimePicker(state)
            },
            confirmButton = {
                Button(onClick = {
                    update { it.copy(schedule = sch.copy(hour = state.hour, minute = state.minute)) }
                    timeDialog = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { timeDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete “${job.name}”?") },
            text = { Text("Past results stay in History.") },
            confirmButton = {
                TextButton(onClick = {
                    Scheduler.cancel(ctx, job)
                    repo.deleteJob(job.id)
                    confirmDelete = false
                    nav.home()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard unsaved changes?") },
            text = { Text("Your edits to this digest won't be saved.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    nav.pop()
                }) { Text("Discard", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                Button(onClick = { confirmDiscard = false }) { Text("Keep editing") }
            },
        )
    }
}

@Composable
fun ChatPickerScreen(nav: Nav) {
    val ctx = LocalContext.current
    val job = nav.draft ?: return
    val focusManager = LocalFocusManager.current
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

    Page(
        title = "Choose chats",
        nav = nav,
        bottom = {
            Button(
                onClick = {
                    nav.draft = job.copy(chats = selected.values.toList())
                    nav.pop()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("Done (${selected.size} selected)")
            }
        },
    ) {
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Search chats") },
                placeholder = { Text("Group or contact name") },
                leadingIcon = { AppIcon(R.drawable.ic_search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            AppIcon(R.drawable.ic_close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
            )
        }

        item(key = "filters") {
            val allCount = chats?.size
            val groupCount = chats?.count { it.isGroup }
            val privateCount = chats?.count { !it.isGroup }
            val labels = listOf(
                if (allCount != null) "All ($allCount)" else "All",
                if (groupCount != null) "Groups ($groupCount)" else "Groups",
                if (privateCount != null) "Private ($privateCount)" else "Private",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { i, l ->
                    FilterChip(selected = filter == i, onClick = { filter = i }, label = { Text(l) })
                }
            }
        }

        if (selected.isNotEmpty()) {
            item(key = "selected-tray") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selected.size > 1) {
                        item(key = "clear-all") {
                            TextButton(onClick = { selected = emptyMap() }) { Text("Clear all") }
                        }
                    }
                    items(selected.values.toList(), key = { "sel-${it.id}" }) { chat ->
                        InputChip(
                            selected = true,
                            onClick = { selected = selected - chat.id },
                            label = { Text(chat.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                AppIcon(R.drawable.ic_close, contentDescription = "Deselect ${chat.name}", modifier = Modifier.size(16.dp))
                            },
                        )
                    }
                }
            }
        }

        when {
            error != null -> item(key = "error") {
                SectionCard(title = "Can't read local backup", icon = R.drawable.ic_error) {
                    InlineError(error!!)
                    Button(
                        onClick = { nav.switchTab(RootTab.Settings) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Open Settings") }
                }
            }
            chats == null -> item(key = "loading") {
                SectionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Reading WhatsApp backup…", fontWeight = FontWeight.Medium)
                            Hint("First decryption takes about 10 seconds.")
                        }
                    }
                }
            }
            else -> {
                val q = query.trim()
                val shown = chats!!.filter {
                    (filter == 0 || (filter == 1) == it.isGroup) &&
                        (q.isBlank() || it.name.contains(q, ignoreCase = true))
                }
                if (shown.isEmpty()) {
                    item(key = "no-matches") {
                        EmptyState(
                            icon = R.drawable.ic_search,
                            title = "No matching chats",
                            body = "Try another name or clear your filter.",
                            primaryLabel = "Clear filters",
                            onPrimary = { query = ""; filter = 0 },
                        )
                    }
                } else {
                    items(shown, key = { it.id }) { c ->
                        val on = c.id in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .toggleable(value = on, role = Role.Checkbox) { checked ->
                                    selected = if (checked) selected + (c.id to JobChat(c.id, c.name)) else selected - c.id
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(checked = on, onCheckedChange = null)
                            AppIcon(
                                id = if (c.isGroup) R.drawable.ic_group else R.drawable.ic_person,
                                contentDescription = null,
                                tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = c.name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                Hint((if (c.isGroup) "Group" else "Private") + " · " + whenText(c.lastMessageAt))
                            }
                        }
                    }
                }
            }
        }
    }
}
