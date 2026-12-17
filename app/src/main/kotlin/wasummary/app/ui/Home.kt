package wasummary.app

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wasummary.Job
import wasummary.Range
import wasummary.ReleaseManifest
import wasummary.RunResult
import wasummary.Schedule
import wasummary.SummaryStyle
import java.util.UUID

@Composable
fun DigestsScreen(nav: Nav) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    val jobs by repo.jobs.collectAsState()
    val runs by repo.runs.collectAsState()
    val activeRuns by ctx.app.runner.activeRuns.collectAsState()
    val settings by repo.settingsVersion.collectAsState()

    var backupInfo by remember { mutableStateOf<Backup.Info?>(null) }
    var checkedBackup by remember { mutableStateOf(false) }
    var refreshBump by remember { mutableStateOf(0) }

    var update by remember { mutableStateOf<ReleaseManifest?>(null) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var updateError by remember { mutableStateOf<String?>(null) }
    var showInstallPermission by remember { mutableStateOf(false) }
    var deleteCandidate by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    val hasKey = repo.openRouterKey != null
    val hasFolder = repo.folderUri != null
    val hasBackupKey = repo.backupKey != null
    val setupDone = hasKey && hasFolder && hasBackupKey

    // Re-check backup freshness whenever the user returns to the app or saves settings.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(settings, refreshBump) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            backupInfo = withContext(Dispatchers.IO) { ctx.app.backup.newest() }
            checkedBackup = true
        }
    }

    // Check GitHub Releases once per launch unless dismissed for that versionCode.
    LaunchedEffect(settings) {
        val found = runCatching { Updater.check(ctx) }.getOrNull()
        update = found?.takeIf { it.versionCode <= 0 || it.versionCode != repo.dismissedUpdateCode }
    }

    fun startQuickSummary() {
        nav.startEdit(
            job = newJob().copy(name = "Quick summary", range = Range.LastHours(24)),
            isNew = true,
            oneOff = true,
        )
    }

    fun startNewDigest() {
        nav.startEdit(job = newJob(), isNew = true, oneOff = false)
    }

    fun triggerUpdateInstall(manifest: ReleaseManifest) {
        if (!Updater.canInstallPackages(ctx)) {
            showInstallPermission = true
            return
        }
        downloadingUpdate = true
        downloadProgress = null
        updateError = null
        scope.launch {
            try {
                Updater.install(ctx, manifest) { p -> downloadProgress = p }
            } catch (e: Exception) {
                updateError = e.message ?: "Update download failed."
            } finally {
                downloadingUpdate = false
            }
        }
    }

    Page(
        title = "Chat Digest",
        nav = nav,
        actions = {
            if (setupDone) {
                TextButton(
                    onClick = ::startQuickSummary,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    AppIcon(R.drawable.ic_bolt, null, Modifier.size(18.dp))
                    Text("Quick", Modifier.padding(start = 4.dp))
                }
            }
        },
        floatingActionButton = {
            if (setupDone) {
                ExtendedFloatingActionButton(
                    onClick = ::startNewDigest,
                    icon = { AppIcon(R.drawable.ic_add, null) },
                    text = { Text("New digest") },
                )
            }
        },
    ) {
        update?.let { v ->
            item(key = "update") {
                UpdateBanner(
                    manifest = v,
                    downloading = downloadingUpdate,
                    progress = downloadProgress,
                    error = updateError,
                    onInstall = { triggerUpdateInstall(v) },
                    onDismiss = {
                        if (v.versionCode > 0) repo.dismissedUpdateCode = v.versionCode
                        update = null
                    },
                )
            }
        }

        if (!setupDone) {
            item(key = "setup") {
                SetupChecklistCard(
                    hasKey = hasKey,
                    hasFolder = hasFolder,
                    hasBackupKey = hasBackupKey,
                    onOpenSettings = { nav.switchTab(RootTab.Settings) },
                )
            }
            item(key = "how-it-works") {
                ExpandableSection(
                    title = "How Chat Digest works",
                    summary = "Private on-device decryption · OpenRouter AI",
                    icon = R.drawable.ic_info,
                ) {
                    Hint("1. WhatsApp writes an encrypted local backup on your phone using your 64-digit key.")
                    Hint("2. Chat Digest decrypts that local backup on your phone — never touching WhatsApp servers.")
                    Hint("3. Only new messages from your chosen chats are sent to the OpenRouter model you pick.")
                }
            }
        } else {
            item(key = "backup-strip") {
                BackupFreshnessStrip(
                    ctx = ctx,
                    info = backupInfo,
                    checked = checkedBackup,
                    onRefresh = {
                        checkedBackup = false
                        refreshBump++
                    },
                    onOpenSettings = { nav.switchTab(RootTab.Settings) },
                )
            }
        }

        if (setupDone) {
            if (jobs.isEmpty()) {
                item(key = "empty-digests") {
                    EmptyState(
                        icon = R.drawable.ic_digests,
                        title = "No digests yet",
                        body = "Create a digest for the chats you want to keep up with, or run a one-off quick summary anytime.",
                        primaryLabel = "Create your first digest",
                        onPrimary = ::startNewDigest,
                        secondaryLabel = "Try a quick summary",
                        onSecondary = ::startQuickSummary,
                    )
                }
            } else {
                item(key = "digests-header") {
                    Text(
                        text = "Your digests",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp).semantics { heading() },
                    )
                }
                items(jobs, key = { it.id }) { job ->
                    val last = runs.firstOrNull { it.jobId == job.id }
                    val isRunning = activeRuns.any { it.jobId == job.id && it.phase is Runner.ActiveRun.Phase.Running }
                    DigestCard(
                        job = job,
                        last = last,
                        isRunning = isRunning,
                        onRun = { nav.openRunSheet(job) },
                        onEdit = { nav.startEdit(job, isNew = false, oneOff = false) },
                        onOpenLast = last?.let { r -> { nav.push(Screen.Result(r.ranAt)) } },
                        onDuplicate = {
                            val copy = job.copy(
                                id = UUID.randomUUID().toString(),
                                name = "${job.name} (copy)",
                                coveredUntil = null,
                            )
                            nav.startEdit(copy, isNew = true, oneOff = false)
                        },
                        onDelete = { deleteCandidate = job },
                    )
                }
            }

            if (runs.isNotEmpty()) {
                val latest = runs.first()
                item(key = "latest-header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Latest result",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        TextButton(onClick = { nav.switchTab(RootTab.History) }) {
                            Text("All in History")
                        }
                    }
                }
                item(key = "latest-run") {
                    RunRow(latest) { nav.push(Screen.Result(latest.ranAt)) }
                }
            }
        }
    }

    deleteCandidate?.let { job ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("Delete “${job.name}”?") },
            text = { Text("Past results stay available in History.") },
            confirmButton = {
                TextButton(onClick = {
                    Scheduler.cancel(ctx, job)
                    repo.deleteJob(job.id)
                    deleteCandidate = null
                    scope.launch { nav.snackbar.showSnackbar("Deleted “${job.name}”") }
                }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("Cancel") }
            },
        )
    }

    if (showInstallPermission) {
        InstallPermissionDialog(
            onOpenSettings = {
                showInstallPermission = false
                Updater.openInstallPermissionSettings(ctx)
            },
            onDismiss = { showInstallPermission = false },
        )
    }
}

fun newJob() = Job(id = UUID.randomUUID().toString(), name = "", chats = emptyList(), schedule = null)

@Composable
private fun SetupChecklistCard(
    hasKey: Boolean,
    hasFolder: Boolean,
    hasBackupKey: Boolean,
    onOpenSettings: () -> Unit,
) {
    val completed = listOf(hasKey, hasFolder, hasBackupKey).count { it }
    SectionCard(
        title = "Finish setup",
        subtitle = "$completed of 3 steps complete",
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        LinearProgressIndicator(
            progress = { completed / 3f },
            modifier = Modifier.fillMaxWidth(),
        )
        ChecklistRow(done = hasKey, title = "Connect OpenRouter AI", detail = "Sign in or paste your API key", onClick = onOpenSettings)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ChecklistRow(done = hasFolder, title = "Pick WhatsApp backup folder", detail = "Android › media › com.whatsapp › … › Databases", onClick = onOpenSettings)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        ChecklistRow(done = hasBackupKey, title = "Enter 64-digit backup key", detail = "Stored encrypted on this device", onClick = onOpenSettings)
        Gap(2)
        Button(
            onClick = onOpenSettings,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("Open Settings")
        }
    }
}

@Composable
private fun ChecklistRow(done: Boolean, title: String, detail: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AppIcon(
            id = if (done) R.drawable.ic_check_circle else R.drawable.ic_info,
            contentDescription = if (done) "Completed" else "Pending",
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Hint(detail)
        }
        AppIcon(R.drawable.ic_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BackupFreshnessStrip(
    ctx: Context,
    info: Backup.Info?,
    checked: Boolean,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val ageHours = info?.let { (System.currentTimeMillis() - it.modified) / 3_600_000.0 }
    val stale = ageHours != null && ageHours > 26.0
    val missing = checked && info == null

    val containerColor = when {
        missing || stale -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        missing || stale -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor, contentColor = contentColor),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppIcon(
                    id = when {
                        !checked -> R.drawable.ic_refresh
                        missing || stale -> R.drawable.ic_error
                        else -> R.drawable.ic_check_circle
                    },
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = if (!missing && !stale && checked) MaterialTheme.colorScheme.primary else contentColor,
                )
                Text(
                    text = when {
                        !checked -> "Checking local backup…"
                        info == null -> "No WhatsApp backup found"
                        else -> "Backup: ${whenText(info.modified)}"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (info == null && checked) {
                    TextButton(onClick = onOpenSettings) { Text("Settings") }
                } else {
                    TextButton(onClick = { openWhatsAppBackup(ctx) }) { Text("Back up") }
                }
                IconButton(onClick = onRefresh) {
                    AppIcon(R.drawable.ic_refresh, contentDescription = "Refresh backup status", modifier = Modifier.size(18.dp))
                }
            }
            if (missing) {
                Text(
                    "No msgstore.db.crypt15 found in your picked folder. Verify the folder in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.85f),
                )
            } else if (stale) {
                Text(
                    "Over 24 hours old — tap Back up in WhatsApp for today's messages.",
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.85f),
                )
            }
        }
    }
}

/** Opens WhatsApp; there is no public deep-link to its Chat backup screen, so a toast explains the path. */
fun openWhatsAppBackup(ctx: Context) {
    val i = ctx.packageManager.getLaunchIntentForPackage("com.whatsapp")
    if (i == null) {
        android.widget.Toast.makeText(ctx, "WhatsApp is not installed on this device.", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    android.widget.Toast.makeText(
        ctx,
        "In WhatsApp: Settings → Chats → Chat backup → Back up, then return.",
        android.widget.Toast.LENGTH_LONG,
    ).show()
    ctx.startActivity(i)
}

@Composable
private fun DigestCard(
    job: Job,
    last: RunResult?,
    isRunning: Boolean,
    onRun: () -> Unit,
    onEdit: () -> Unit,
    onOpenLast: (() -> Unit)?,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = job.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Hint(
                        buildString {
                            append(scheduleText(job.schedule))
                            append(" · ${job.chats.size} chat${if (job.chats.size == 1) "" else "s"}")
                            append(" · ${rangeText(job.range)}")
                            if (job.style == SummaryStyle.GENERAL) append(" · General")
                        }
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        AppIcon(R.drawable.ic_more, contentDescription = "More options for ${job.name}")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Edit digest") },
                            onClick = { menuOpen = false; onEdit() },
                        )
                        if (onOpenLast != null) {
                            DropdownMenuItem(
                                text = { Text("View last result") },
                                onClick = { menuOpen = false; onOpenLast() },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Duplicate") },
                            onClick = { menuOpen = false; onDuplicate() },
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            onClick = { menuOpen = false; onDelete() },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (last != null) {
                    val isErr = last.error != null
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        AppIcon(
                            id = if (isErr) R.drawable.ic_error else R.drawable.ic_check_circle,
                            contentDescription = if (isErr) "Last run failed" else "Last run succeeded",
                            modifier = Modifier.size(15.dp),
                            tint = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = if (isErr) {
                                "Failed ${whenText(last.ranAt)}"
                            } else {
                                "${whenText(last.ranAt)} · ${last.chats.sumOf { it.messages }} msgs · ${money(last.costUsd)}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = "Never run yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                }
                FilledTonalButton(
                    onClick = onRun,
                    enabled = !isRunning,
                    modifier = Modifier.heightIn(min = 48.dp).semantics {
                        contentDescription = if (isRunning) "${job.name} is running" else "Run ${job.name}"
                    },
                ) {
                    if (isRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Running", Modifier.padding(start = 6.dp))
                    } else {
                        AppIcon(R.drawable.ic_play, null, Modifier.size(18.dp))
                        Text("Run", Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun RunRow(r: RunResult, onClick: () -> Unit) {
    val isErr = r.error != null
    val msgCount = r.chats.sumOf { it.messages }
    val toMe = r.chats.sumOf { it.toMe }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AppIcon(
                id = if (isErr) R.drawable.ic_error else R.drawable.ic_digests,
                contentDescription = if (isErr) "Failed run" else "Completed digest",
                tint = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = r.jobName,
                        modifier = Modifier.weight(1f),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Hint(whenText(r.ranAt))
                }
                Text(
                    text = if (isErr) {
                        "Failed: ${r.error}"
                    } else {
                        buildString {
                            append("$msgCount messages")
                            if (toMe > 0) append(" · $toMe for you")
                            append(" · ${money(r.costUsd)}")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isErr) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            AppIcon(R.drawable.ic_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val dayLetters = mapOf(7 to "Sun", 1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat")

fun scheduleText(s: Schedule?): String {
    if (s == null) return "Manual"
    val time = "%02d:%02d".format(s.hour, s.minute)
    val days = when (s.days.size) {
        7 -> "Daily"
        0 -> "Paused"
        else -> listOf(7, 1, 2, 3, 4, 5, 6).filter { it in s.days }.joinToString(" ") { dayLetters[it]!! }
    }
    return "$days $time"
}

fun rangeText(r: Range) = when (r) {
    is Range.SinceLastRun -> "since last run"
    is Range.LastHours -> if (r.hours % 24 == 0 && r.hours >= 48) "last ${r.hours / 24} days" else "last ${r.hours} h"
}
