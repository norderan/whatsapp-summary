package wasummary.app

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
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
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import wasummary.Job
import wasummary.Range
import wasummary.RunResult
import wasummary.Schedule
import java.util.UUID

@Composable
fun HomeScreen(nav: Nav) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    val jobs by repo.jobs.collectAsState()
    val runs by repo.runs.collectAsState()
    val settings by repo.settingsVersion.collectAsState()
    var backupInfo by remember { mutableStateOf<Backup.Info?>(null) }
    var checked by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<Updater.Version?>(null) }
    val scope = rememberCoroutineScope()

    // Re-check the backup whenever the app comes back to the foreground (e.g. after "Back up now").
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(settings) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            backupInfo = withContext(Dispatchers.IO) { ctx.app.backup.newest() }
            checked = true
        }
    }
    LaunchedEffect(Unit) { update = runCatching { Updater.check(ctx) }.getOrNull() }

    Page("Chat Digest", nav, actions = {
        TextButton(onClick = { nav.push(Screen.History) }) { Text("History") }
        TextButton(onClick = { nav.push(Screen.Settings) }) { Text("Settings") }
    }, bottom = {
        Button(onClick = { nav.draft = newJob(); nav.push(Screen.Edit(isNew = true, oneOff = false)) }, Modifier.weight(1f)) { Text("+ New job") }
        OutlinedButton(onClick = { nav.draft = newJob().copy(name = "Run once", range = Range.LastHours(24)); nav.push(Screen.Edit(isNew = true, oneOff = true)) }, Modifier.weight(1f)) { Text("⚡ Run once") }
    }) {
        update?.let { v ->
            item {
                Section("Update available: ${v.versionName}") {
                    if (v.notes.isNotBlank()) Hint(v.notes)
                    FilledTonalButton(onClick = { scope.launch { runCatching { Updater.install(ctx, v) } } }) { Text("Install update") }
                }
            }
        }
        item { StatusCard(ctx, backupInfo, checked, hasKey = repo.openRouterKey != null, nav) }

        if (jobs.isEmpty()) {
            item {
                Section("No jobs yet") {
                    Hint("A job is a set of chats to summarize, how far back to look, and optionally a time to run every day. Tap “New job” to make one, or “Run once” for a quick summary right now.")
                }
            }
        }
        items(jobs, key = { it.id }) { job -> JobCard(job, runs.firstOrNull { it.jobId == job.id }, nav) }

        val recent = runs.take(3)
        if (recent.isNotEmpty()) {
            item { Text("Recent results", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
            items(recent, key = { it.ranAt }) { r -> RunRow(r) { nav.push(Screen.Result(r.ranAt)) } }
        }
    }
}

fun newJob() = Job(id = UUID.randomUUID().toString(), name = "", chats = emptyList(), schedule = null)

@Composable
private fun StatusCard(ctx: Context, info: Backup.Info?, checked: Boolean, hasKey: Boolean, nav: Nav) {
    val repo = ctx.app.repo
    val setUp = repo.folderUri != null && repo.backupKey != null
    Section {
        when {
            !setUp -> {
                Text("Set up the WhatsApp backup", fontWeight = FontWeight.SemiBold)
                Hint("Choose the backup folder and enter your 64-digit key in Settings.")
                FilledTonalButton(onClick = { nav.push(Screen.Settings) }) { Text("Open Settings") }
            }
            !checked -> Hint("Checking backup…")
            info == null -> {
                Text("No backup found", fontWeight = FontWeight.SemiBold)
                Hint("The chosen folder has no msgstore.db.crypt15. Check the folder in Settings.")
            }
            else -> {
                val ageH = (System.currentTimeMillis() - info.modified) / 3_600_000.0
                Text("Backup: ${whenText(info.modified)}", fontWeight = FontWeight.SemiBold)
                Hint(
                    if (ageH > 26) "This backup is over a day old. WhatsApp normally backs up every night around 2 AM."
                    else "Summaries include messages up to this time. For newer messages, back up WhatsApp first."
                )
                OutlinedButton(onClick = { openWhatsAppBackup(ctx) }) { Text("Back up WhatsApp now") }
            }
        }
        if (!hasKey) {
            Gap(4)
            Text("Not connected to OpenRouter", fontWeight = FontWeight.SemiBold)
            FilledTonalButton(onClick = { nav.push(Screen.Settings) }) { Text("Sign in in Settings") }
        }
    }
}

/** Opens WhatsApp. There is no public link to its backup screen, so we say where to tap. */
fun openWhatsAppBackup(ctx: Context) {
    val i = ctx.packageManager.getLaunchIntentForPackage("com.whatsapp") ?: return
    android.widget.Toast.makeText(ctx, "In WhatsApp: Settings → Chats → Chat backup → Back up, then come back.", android.widget.Toast.LENGTH_LONG).show()
    ctx.startActivity(i)
}

@Composable
private fun JobCard(job: Job, last: RunResult?, nav: Nav) {
    Card(
        Modifier.fillMaxWidth().clickable { nav.draft = job; nav.push(Screen.Edit(isNew = false, oneOff = false)) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(job.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Hint("${scheduleText(job.schedule)} · ${job.chats.size} chat${if (job.chats.size == 1) "" else "s"} · ${rangeText(job.range)}")
                if (last != null) Hint(
                    if (last.error != null) "Last run ${whenText(last.ranAt)}: failed"
                    else "Last run ${whenText(last.ranAt)} · ${last.chats.sumOf { it.messages }} messages · ${money(last.costUsd)}"
                )
            }
            Button(onClick = { nav.push(Screen.Run(job)) }) { Text("Run") }
        }
    }
}

@Composable
fun RunRow(r: RunResult, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row {
                Text(r.jobName, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Hint(whenText(r.ranAt))
            }
            Hint(
                if (r.error != null) "Failed: ${r.error}"
                else "${r.chats.sumOf { it.messages }} messages" + (r.chats.sumOf { it.toMe }.takeIf { it > 0 }?.let { " · $it for you" } ?: "") + " · ${money(r.costUsd)}"
            )
        }
    }
}

private val dayLetters = mapOf(7 to "Sun", 1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat")

fun scheduleText(s: Schedule?): String {
    if (s == null) return "Manual"
    val time = "%02d:%02d".format(s.hour, s.minute)
    val days = when (s.days.size) {
        7 -> "Daily"
        0 -> "Never"
        else -> listOf(7, 1, 2, 3, 4, 5, 6).filter { it in s.days }.joinToString(" ") { dayLetters[it]!! }
    }
    return "$days $time"
}

fun rangeText(r: Range) = when (r) {
    is Range.SinceLastRun -> "since last run"
    is Range.LastHours -> if (r.hours % 24 == 0 && r.hours >= 48) "last ${r.hours / 24} days" else "last ${r.hours} h"
}
