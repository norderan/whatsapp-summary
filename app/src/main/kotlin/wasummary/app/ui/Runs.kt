package wasummary.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import wasummary.Job
import wasummary.Range
import wasummary.SummaryStyle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private sealed interface RunSheetState {
    data object Preparing : RunSheetState
    data class Ready(val p: Runner.Prepared) : RunSheetState
    data class Failed(val message: String) : RunSheetState
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RunPreviewSheet(nav: Nav, job: Job) {
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeJob by remember(job) { mutableStateOf(job) }
    var state by remember { mutableStateOf<RunSheetState>(RunSheetState.Preparing) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(activeJob, attempt) {
        state = RunSheetState.Preparing
        state = try {
            RunSheetState.Ready(ctx.app.runner.prepare(activeJob))
        } catch (e: Exception) {
            RunSheetState.Failed(e.message ?: e.toString())
        }
    }

    // Automatically re-read the backup when returning from WhatsApp.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(activeJob) {
        var first = true
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (first) {
                first = false
            } else if (state is RunSheetState.Ready || state is RunSheetState.Failed) {
                attempt++
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { nav.closeRunSheet() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = activeJob.name.ifBlank { "Quick summary" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    tone = StatusTone.Neutral,
                    label = if (activeJob.style == SummaryStyle.GENERAL) "General" else "Per chat",
                )
                IconButton(onClick = { nav.closeRunSheet() }) {
                    AppIcon(R.drawable.ic_close, contentDescription = "Close")
                }
            }

            when (val s = state) {
                RunSheetState.Preparing -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Reading WhatsApp backup…", fontWeight = FontWeight.Medium)
                            Hint("Checking new messages and estimating cost.")
                        }
                    }
                }
                is RunSheetState.Failed -> {
                    InlineError(s.message)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                nav.closeRunSheet()
                                nav.switchTab(RootTab.Settings)
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) { Text("Settings") }
                        Button(
                            onClick = { attempt++ },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) { Text("Try again") }
                    }
                }
                is RunSheetState.Ready -> {
                    val plan = s.p.plan
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (plan.messageCount == 0) "No new messages" else "${plan.messageCount} new messages",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Hint("From ${whenText(plan.sinceMs)} to backup ${whenText(s.p.backup.modified)}")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (plan.toMeCount > 0) {
                                StatusPill(
                                    tone = StatusTone.Info,
                                    label = "${plan.toMeCount} for you",
                                    icon = R.drawable.ic_notifications,
                                )
                            }
                            StatusPill(tone = StatusTone.Neutral, label = "Est. ${money(s.p.estCost)}")
                            StatusPill(tone = StatusTone.Neutral, label = s.p.model.substringAfter('/'))
                        }
                    }

                    if (plan.messageCount == 0) {
                        Hint("No messages matched this window in the selected chats. Check an older window or back up WhatsApp first.")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { activeJob = activeJob.copy(range = Range.LastHours(24)) },
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) { Text("Last 24 h") }
                            OutlinedButton(
                                onClick = { activeJob = activeJob.copy(range = Range.LastHours(72)) },
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) { Text("Last 3 days") }
                            OutlinedButton(
                                onClick = { openWhatsAppBackup(ctx) },
                                modifier = Modifier.heightIn(min = 44.dp),
                            ) { Text("Back up WhatsApp") }
                        }
                    } else {
                        if (System.currentTimeMillis() - s.p.backup.modified > 3 * 3_600_000L) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Backup from ${whenText(s.p.backup.modified)}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { openWhatsAppBackup(ctx) }) { Text("Back up") }
                                TextButton(onClick = { attempt++ }) { Text("Refresh") }
                            }
                        }

                        val activeBatches = plan.batches.filter { it.messages.isNotEmpty() }
                        if (activeBatches.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 160.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                activeBatches.forEach { b ->
                                    val me = b.messages.count { it.toMe }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            text = b.chat.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (me > 0) {
                                            StatusPill(tone = StatusTone.Info, label = "$me for you")
                                        }
                                        Hint("${b.messages.size} msgs")
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = {
                                ctx.app.runner.startRun(s.p)
                                nav.closeRunSheet()
                                if (nav.top is Screen.Edit) nav.home()
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            AppIcon(R.drawable.ic_play, null, Modifier.size(18.dp))
                            Text("Summarize · ~${money(s.p.estCost)}", Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ActiveRunsBar(nav: Nav, addNavBarPadding: Boolean) {
    val ctx = LocalContext.current
    val runner = ctx.app.runner
    val runs by runner.activeRuns.collectAsState()

    AnimatedVisibility(visible = runs.isNotEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (addNavBarPadding) Modifier.navigationBarsPadding() else Modifier)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            runs.forEach { run ->
                val (containerColor, contentColor) = when (run.phase) {
                    Runner.ActiveRun.Phase.Running ->
                        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                    is Runner.ActiveRun.Phase.Done ->
                        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
                    is Runner.ActiveRun.Phase.Failed ->
                        MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                }

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (run.phase is Runner.ActiveRun.Phase.Done) {
                                Modifier.clickable {
                                    runner.dismissActiveRun(run.id)
                                    nav.push(Screen.Result(run.phase.ranAt))
                                }
                            } else {
                                Modifier
                            }
                        ),
                    shape = RoundedCornerShape(14.dp),
                    color = containerColor,
                    contentColor = contentColor,
                    tonalElevation = 2.dp,
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when (run.phase) {
                                Runner.ActiveRun.Phase.Running -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = contentColor,
                                    )
                                }
                                is Runner.ActiveRun.Phase.Done -> {
                                    AppIcon(R.drawable.ic_check_circle, contentDescription = "Done", modifier = Modifier.size(18.dp), tint = contentColor)
                                }
                                is Runner.ActiveRun.Phase.Failed -> {
                                    AppIcon(R.drawable.ic_error, contentDescription = "Failed", modifier = Modifier.size(18.dp), tint = contentColor)
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    text = when (run.phase) {
                                        Runner.ActiveRun.Phase.Running -> "Summarizing ${run.jobName}…"
                                        is Runner.ActiveRun.Phase.Done -> "${run.jobName} ready"
                                        is Runner.ActiveRun.Phase.Failed -> "${run.jobName} failed"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = when (val ph = run.phase) {
                                        Runner.ActiveRun.Phase.Running -> "${run.messageCount} msgs · ${run.model.substringAfter('/')}"
                                        is Runner.ActiveRun.Phase.Done -> "Tap View to read summary"
                                        is Runner.ActiveRun.Phase.Failed -> ph.message
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentColor.copy(alpha = 0.82f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            when (val ph = run.phase) {
                                Runner.ActiveRun.Phase.Running -> {}
                                is Runner.ActiveRun.Phase.Done -> {
                                    TextButton(onClick = {
                                        runner.dismissActiveRun(run.id)
                                        nav.push(Screen.Result(ph.ranAt))
                                    }) { Text("View", color = contentColor) }
                                    IconButton(onClick = { runner.dismissActiveRun(run.id) }, modifier = Modifier.size(32.dp)) {
                                        AppIcon(R.drawable.ic_close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp), tint = contentColor)
                                    }
                                }
                                is Runner.ActiveRun.Phase.Failed -> {
                                    IconButton(onClick = { runner.dismissActiveRun(run.id) }, modifier = Modifier.size(32.dp)) {
                                        AppIcon(R.drawable.ic_close, contentDescription = "Dismiss", modifier = Modifier.size(16.dp), tint = contentColor)
                                    }
                                }
                            }
                        }
                        if (run.phase is Runner.ActiveRun.Phase.Running) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = contentColor,
                                trackColor = contentColor.copy(alpha = 0.2f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResultScreen(nav: Nav, ranAt: Long) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    val runs by repo.runs.collectAsState()
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val r = runs.firstOrNull { it.ranAt == ranAt } ?: run {
        Page("Result", nav) {
            item {
                EmptyState(
                    icon = R.drawable.ic_digests,
                    title = "Result unavailable",
                    body = "This summary was deleted from history.",
                )
            }
        }
        return
    }

    val plainSummary = remember(r.ranAt, r.summary) {
        r.jobName + "\n\n" + Notifier.plainText(r.summary)
    }

    Page(
        title = r.jobName,
        nav = nav,
        actions = {
            if (r.error == null) {
                IconButton(onClick = {
                    val cm = ctx.getSystemService(ClipboardManager::class.java)
                    cm.setPrimaryClip(ClipData.newPlainText(r.jobName, plainSummary))
                    scope.launch { nav.snackbar.showSnackbar("Copied summary to clipboard") }
                }) {
                    AppIcon(R.drawable.ic_copy, contentDescription = "Copy summary")
                }
                IconButton(onClick = {
                    ctx.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, plainSummary),
                            null,
                        )
                    )
                }) {
                    AppIcon(R.drawable.ic_share, contentDescription = "Share summary")
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    AppIcon(R.drawable.ic_more, contentDescription = "More actions")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Delete result", color = MaterialTheme.colorScheme.error) },
                        onClick = { menuOpen = false; confirmDelete = true },
                    )
                }
            }
        },
    ) {
        item(key = "meta") {
            val totalMsgs = r.chats.sumOf { it.messages }
            val activeChats = r.chats.count { it.messages > 0 }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusPill(tone = StatusTone.Neutral, label = whenText(r.ranAt))
                    StatusPill(tone = StatusTone.Neutral, label = "$totalMsgs msgs · $activeChats chats")
                    StatusPill(tone = StatusTone.Neutral, label = money(r.costUsd))
                }
                ExpandableSection(
                    title = "Run details",
                    summary = "${r.model.substringAfter('/')} · ${whenText(r.sinceMs)} → ${whenText(r.untilMs)}",
                    icon = R.drawable.ic_info,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Hint("Window: ${whenText(r.sinceMs)} to ${whenText(r.untilMs)}")
                    Hint("Model: ${r.model}")
                    if (r.inputTokens > 0 || r.outputTokens > 0) {
                        Hint("Tokens: ${r.inputTokens} in · ${r.outputTokens} out · Cost: ${money(r.costUsd)}")
                    }
                }
            }
        }

        if (r.error != null) {
            item(key = "error") {
                SectionCard(title = "Run failed", icon = R.drawable.ic_error) {
                    InlineError(r.error!!)
                }
            }
        } else {
            val sections = markdownSections(r.summary)
            sections.forEachIndexed { idx, (rawTitle, lines) ->
                val isForYou = rawTitle == "For you"
                item(key = "sec-$idx") {
                    SelectionContainer {
                        CompositionLocalProvider(
                            LocalLayoutDirection provides if (rawTitle != null && !isForYou && isRtl(rawTitle)) LayoutDirection.Rtl else LayoutDirection.Ltr
                        ) {
                            SectionCard(
                                title = rawTitle,
                                icon = if (isForYou) R.drawable.ic_notifications else null,
                                containerColor = if (isForYou) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                                contentColor = if (isForYou) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    lines.forEach { MdLine(it) }
                                }
                            }
                        }
                    }
                }
            }

            val quiet = r.chats.filter { it.messages == 0 }
            if (quiet.isNotEmpty()) {
                item(key = "quiet") {
                    ExpandableSection(
                        title = "Quiet chats (${quiet.size})",
                        summary = quiet.joinToString(", ") { it.name },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Hint("No new messages in: " + quiet.joinToString(", ") { it.name })
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this summary?") },
            text = { Text("You can undo right after deleting.") },
            confirmButton = {
                TextButton(onClick = {
                    val snapshot = r
                    confirmDelete = false
                    repo.deleteRun(snapshot.ranAt)
                    nav.pop()
                    scope.launch {
                        val res = nav.snackbar.showSnackbar(
                            message = "Deleted summary",
                            actionLabel = "Undo",
                            duration = SnackbarDuration.Long,
                        )
                        if (res == SnackbarResult.ActionPerformed) {
                            repo.restoreRun(snapshot)
                        }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
fun HistoryScreen(nav: Nav) {
    val repo = LocalContext.current.app.repo
    val runs by repo.runs.collectAsState()
    val focusManager = LocalFocusManager.current
    var query by remember { mutableStateOf("") }
    var jobFilter by remember { mutableStateOf<String?>(null) }

    val thirtyDaysAgo = remember { System.currentTimeMillis() - 30L * 86_400_000 }
    val monthlyTotal = runs.filter { it.ranAt > thirtyDaysAgo }.sumOf { it.costUsd ?: 0.0 }
    val jobNames = remember(runs) { runs.map { it.jobName }.distinct() }

    val filtered = remember(runs, query, jobFilter) {
        val q = query.trim()
        runs.filter { r ->
            (jobFilter == null || r.jobName == jobFilter) &&
                (q.isBlank() || r.jobName.contains(q, ignoreCase = true) || r.summary.contains(q, ignoreCase = true))
        }
    }

    val grouped = remember(filtered) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        filtered.groupBy { r ->
            when (Instant.ofEpochMilli(r.ranAt).atZone(zone).toLocalDate()) {
                today -> "Today"
                yesterday -> "Yesterday"
                else -> "Earlier"
            }
        }
    }

    Page(title = "History", nav = nav) {
        if (runs.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = R.drawable.ic_history,
                    title = "No summaries yet",
                    body = "Run any digest from the Digests tab and your summaries will appear here.",
                    primaryLabel = "Go to Digests",
                    onPrimary = { nav.switchTab(RootTab.Digests) },
                )
            }
        } else {
            item(key = "search-bar") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Search history") },
                    placeholder = { Text("Digest name or summary text") },
                    leadingIcon = { AppIcon(R.drawable.ic_search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                AppIcon(R.drawable.ic_close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                )
            }

            item(key = "spend-and-chips") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Hint("${filtered.size} result${if (filtered.size == 1) "" else "s"}")
                        StatusPill(tone = StatusTone.Neutral, label = "30-day spend: ${money(monthlyTotal)}")
                    }
                    if (jobNames.size > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item(key = "all") {
                                FilterChip(
                                    selected = jobFilter == null,
                                    onClick = { jobFilter = null },
                                    label = { Text("All") },
                                )
                            }
                            items(jobNames, key = { it }) { name ->
                                FilterChip(
                                    selected = jobFilter == name,
                                    onClick = { jobFilter = if (jobFilter == name) null else name },
                                    label = { Text(name) },
                                )
                            }
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "no-matches") {
                    EmptyState(
                        icon = R.drawable.ic_search,
                        title = "No matching summaries",
                        body = "Try another keyword or clear your active digest filter.",
                        primaryLabel = "Clear filters",
                        onPrimary = { query = ""; jobFilter = null },
                    )
                }
            } else {
                listOf("Today", "Yesterday", "Earlier").forEach { groupTitle ->
                    val itemsInGroup = grouped[groupTitle].orEmpty()
                    if (itemsInGroup.isNotEmpty()) {
                        item(key = "hdr-$groupTitle") {
                            Text(
                                text = groupTitle,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                            )
                        }
                        items(itemsInGroup, key = { it.ranAt }) { r ->
                            RunRow(r) { nav.push(Screen.Result(r.ranAt)) }
                        }
                    }
                }
            }
        }
    }
}

// ---------- markdown renderer for the summary format ----------

/** Splits "## Title" sections. Text before the first heading goes into an untitled section. */
fun markdownSections(md: String): List<Pair<String?, List<String>>> {
    val out = mutableListOf<Pair<String?, MutableList<String>>>()
    for (line in md.lines()) {
        if (line.startsWith("## ") || line.startsWith("# ")) out += line.trimStart('#', ' ') to mutableListOf()
        else if (line.isNotBlank()) {
            if (out.isEmpty()) out += null to mutableListOf()
            out.last().second += line
        }
    }
    return out
}

private fun isRtl(s: String): Boolean {
    for (ch in s) {
        when (Character.getDirectionality(ch)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
        }
    }
    return false
}

@Composable
private fun MdLine(line: String) {
    val subheading = line.startsWith("### ")
    val bullet = Regex("^(\\s*)[-*•] (.*)").find(line)
    val text = when {
        subheading -> line.removePrefix("### ").trim()
        bullet != null -> bullet.groupValues[2]
        else -> line
    }
    val indent = (bullet?.groupValues?.get(1)?.length ?: 0) / 2
    CompositionLocalProvider(LocalLayoutDirection provides if (isRtl(text)) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().padding(start = (indent * 16).dp)) {
            if (bullet != null) Text("•", Modifier.width(16.dp), style = MaterialTheme.typography.bodyMedium)
            Text(
                text = inline(text),
                style = if (subheading) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                fontWeight = if (subheading) FontWeight.SemiBold else null,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

private fun inline(s: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < s.length) {
        when {
            s.startsWith("**", i) && s.indexOf("**", i + 2) > 0 -> {
                val end = s.indexOf("**", i + 2)
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(s.substring(i + 2, end)) }
                i = end + 2
            }
            s[i] == '`' && s.indexOf('`', i + 1) > 0 -> {
                val end = s.indexOf('`', i + 1)
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(s.substring(i + 1, end)) }
                i = end + 1
            }
            else -> {
                append(s[i]); i++
            }
        }
    }
}
