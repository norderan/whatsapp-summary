package wasummary.app

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import wasummary.Job

private sealed interface RunState {
    data object Preparing : RunState
    data class Ready(val p: Runner.Prepared) : RunState
    data class Running(val p: Runner.Prepared) : RunState
    data class Failed(val message: String) : RunState
}

@Composable
fun RunScreen(nav: Nav, job: Job) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<RunState>(RunState.Preparing) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        state = RunState.Preparing
        state = try { RunState.Ready(ctx.app.runner.prepare(job)) } catch (e: Exception) { RunState.Failed(e.message ?: e.toString()) }
    }

    fun go(p: Runner.Prepared) {
        state = RunState.Running(p)
        scope.launch {
            try {
                val r = ctx.app.runner.execute(p)
                nav.replace(Screen.Result(r.ranAt))
            } catch (e: Exception) {
                state = RunState.Failed(e.message ?: e.toString())
            }
        }
    }

    Page(job.name.ifBlank { "Run once" }, nav, bottom = {
        when (val s = state) {
            is RunState.Ready -> if (s.p.plan.messageCount > 0) Button(onClick = { go(s.p) }, Modifier.weight(1f)) {
                Text("Summarize · ~${money(s.p.estCost)}")
            }
            is RunState.Failed -> Button(onClick = { attempt++ }, Modifier.weight(1f)) { Text("Try again") }
            else -> {}
        }
    }) {
        when (val s = state) {
            RunState.Preparing -> item { Busy("Reading the backup…") }
            is RunState.Running -> item { Busy("Summarizing ${s.p.plan.messageCount} messages with ${s.p.model}…") }
            is RunState.Failed -> item {
                Section("Couldn't run") {
                    Text(s.message)
                    TextButton(onClick = { nav.push(Screen.Settings) }) { Text("Open Settings") }
                }
            }
            is RunState.Ready -> {
                val plan = s.p.plan
                item {
                    Section(if (plan.messageCount == 0) "No new messages" else "${plan.messageCount} new messages") {
                        Hint("From ${whenText(plan.sinceMs)} to the backup of ${whenText(s.p.backup.modified)}")
                        if (plan.toMeCount > 0) Text("${plan.toMeCount} mention or reply to you", fontWeight = FontWeight.SemiBold)
                        Hint("Model: ${s.p.model} · estimated cost ${money(s.p.estCost)}")
                        if (System.currentTimeMillis() - s.p.backup.modified > 3 * 3_600_000L) {
                            Gap(4)
                            Hint("Messages after ${whenText(s.p.backup.modified)} aren't in the backup yet.")
                            OutlinedButton(onClick = { openWhatsAppBackup(ctx) }) { Text("Back up WhatsApp now") }
                            TextButton(onClick = { attempt++ }) { Text("Re-read backup") }
                        }
                    }
                }
                items(plan.batches, key = { it.chat.id }) { b ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        Text(b.chat.name, Modifier.weight(1f))
                        val me = b.messages.count { it.toMe }
                        Hint("${b.messages.size}" + if (me > 0) " · $me for you" else "")
                    }
                }
            }
        }
    }
}

@Composable
private fun Busy(text: String) = Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
    CircularProgressIndicator(); Text(text, Modifier.padding(start = 16.dp))
}

@Composable
fun ResultScreen(nav: Nav, ranAt: Long) {
    val ctx = LocalContext.current
    val runs by ctx.app.repo.runs.collectAsState()
    val r = runs.firstOrNull { it.ranAt == ranAt } ?: run { Page("Result", nav) { item { Hint("This result was deleted.") } }; return }

    Page(r.jobName, nav, actions = {
        TextButton(onClick = {
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, r.jobName + "\n\n" + Notifier.plainText(r.summary)), null))
        }) { Text("Share") }
        TextButton(onClick = { ctx.app.repo.deleteRun(r.ranAt); nav.pop() }) { Text("Delete") }
    }) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Hint("${whenText(r.ranAt)} · messages from ${whenText(r.sinceMs)} to ${whenText(r.untilMs)}")
                Hint("${r.chats.sumOf { it.messages }} messages in ${r.chats.count { it.messages > 0 }} chats · ${r.model} · ${money(r.costUsd)}")
                val quiet = r.chats.filter { it.messages == 0 }
                if (quiet.isNotEmpty()) Hint("No new messages: " + quiet.joinToString(", ") { it.name })
            }
        }
        if (r.error != null) item { Section("Failed") { Text(r.error!!) } }
        else markdownSections(r.summary).forEach { (title, lines) ->
            item {
                Section(title) { lines.forEach { MdLine(it) } }
            }
        }
    }
}

@Composable
fun HistoryScreen(nav: Nav) {
    val runs by LocalContext.current.app.repo.runs.collectAsState()
    Page("History", nav) {
        if (runs.isEmpty()) item { Hint("No results yet.") }
        val total = runs.filter { it.ranAt > System.currentTimeMillis() - 30L * 86_400_000 }.sumOf { it.costUsd ?: 0.0 }
        if (runs.isNotEmpty()) item { Hint("Last 30 days: ${money(total)}") }
        items(runs, key = { it.ranAt }) { r -> RunRow(r) { nav.push(Screen.Result(r.ranAt)) } }
    }
}

// ---------- tiny markdown renderer for the summary format ----------

/** Splits "## Title" sections. Text before the first heading goes into an untitled section. */
fun markdownSections(md: String): List<Pair<String?, List<String>>> {
    val out = mutableListOf<Pair<String?, MutableList<String>>>()
    for (line in md.lines()) {
        if (line.startsWith("## ") || line.startsWith("# ")) out += line.trimStart('#', ' ') to mutableListOf()
        else if (line.isNotBlank()) { if (out.isEmpty()) out += null to mutableListOf(); out.last().second += line }
    }
    return out.map { (t, l) -> (if (t == "For you") "🔔 For you" else t) to l }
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
    val bullet = Regex("^(\\s*)[-*•] (.*)").find(line)
    val text = bullet?.groupValues?.get(2) ?: line
    val indent = (bullet?.groupValues?.get(1)?.length ?: 0) / 2
    CompositionLocalProvider(LocalLayoutDirection provides if (isRtl(text)) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().padding(start = (indent * 16).dp)) {
            if (bullet != null) Text("•", Modifier.width(16.dp), style = MaterialTheme.typography.bodyMedium)
            Text(inline(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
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
            else -> { append(s[i]); i++ }
        }
    }
}
