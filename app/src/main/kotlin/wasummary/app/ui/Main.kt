package wasummary.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import wasummary.Job
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data object History : Screen
    data class Edit(val isNew: Boolean, val oneOff: Boolean) : Screen
    data object PickChats : Screen
    data class Run(val job: Job) : Screen
    data class Result(val ranAt: Long) : Screen
    data class Models(val forJob: Boolean) : Screen
}

/** Simple back stack plus the job being edited (shared by the editor, chat picker and model picker). */
class Nav {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    var draft by mutableStateOf<Job?>(null)
    val top get() = stack.last()
    fun push(s: Screen) { stack += s }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun home() { stack.clear(); stack += Screen.Home }
}

class MainActivity : ComponentActivity() {
    private val nav = Nav()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        setContent { AppTheme { Root(nav) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val run = intent?.getLongExtra("run", 0L) ?: 0L
        if (run != 0L) { nav.home(); nav.push(Screen.Result(run)) }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx), content = content)
}

@Composable
fun Root(nav: Nav) {
    BackHandler(enabled = nav.stack.size > 1) { nav.pop() }
    when (val s = nav.top) {
        Screen.Home -> HomeScreen(nav)
        Screen.Settings -> SettingsScreen(nav)
        Screen.History -> HistoryScreen(nav)
        is Screen.Edit -> EditJobScreen(nav, s)
        Screen.PickChats -> ChatPickerScreen(nav)
        is Screen.Run -> RunScreen(nav, s.job)
        is Screen.Result -> ResultScreen(nav, s.ranAt)
        is Screen.Models -> ModelPickerScreen(nav, s.forJob)
    }
}

// ---------- shared bits ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    nav: Nav,
    actions: @Composable () -> Unit = {},
    bottom: (@Composable RowScope.() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { if (nav.stack.size > 1) TextButton(onClick = { nav.pop() }) { Text("‹ Back") } },
                actions = { actions() },
            )
        },
        bottomBar = { bottom?.let { Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { it() } } },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 4.dp, bottom = pad.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun Section(title: String? = null, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Gap(h: Int = 4) = Spacer(Modifier.height(h.dp))

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM")

/** "Today 05:01", "Yesterday 22:10", "Thu 12 Nov 08:00". */
fun whenText(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val day = when (t.toLocalDate()) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> dayFmt.format(t)
    }
    return "$day ${timeFmt.format(t)}"
}

fun money(usd: Double?): String = when {
    usd == null -> "?"
    usd == 0.0 -> "free"
    usd < 0.001 -> "<$0.001"
    usd < 1 -> "$" + "%.3f".format(usd)
    else -> "$" + "%.2f".format(usd)
}
