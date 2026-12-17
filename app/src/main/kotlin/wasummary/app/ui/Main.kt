package wasummary.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import wasummary.Job
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class RootTab(val label: String, @DrawableRes val icon: Int) {
    Digests("Digests", R.drawable.ic_digests),
    History("History", R.drawable.ic_history),
    Settings("Settings", R.drawable.ic_settings),
}

sealed interface Screen {
    data class Edit(val isNew: Boolean, val oneOff: Boolean) : Screen
    data object PickChats : Screen
    data class Result(val ranAt: Long) : Screen
    data class Models(val forJob: Boolean) : Screen
}

/** Root tabs plus a drill-down back stack, draft job state, and shared snackbar host. */
class Nav {
    var tab by mutableStateOf(RootTab.Digests)
    val stack = mutableStateListOf<Screen>()
    var navDirection by mutableStateOf(0) // +1 push, -1 pop, 0 tab/replace
    var draft by mutableStateOf<Job?>(null)
    var draftOriginal by mutableStateOf<Job?>(null)
    var runSheetJob by mutableStateOf<Job?>(null)
    val snackbar = SnackbarHostState()

    val isRoot get() = stack.isEmpty()
    val top get() = stack.lastOrNull()

    fun openRunSheet(job: Job) {
        runSheetJob = job
    }

    fun closeRunSheet() {
        runSheetJob = null
    }

    fun startEdit(job: Job, isNew: Boolean, oneOff: Boolean) {
        draft = job
        draftOriginal = job
        push(Screen.Edit(isNew = isNew, oneOff = oneOff))
    }

    fun push(s: Screen) {
        navDirection = 1
        stack += s
    }

    fun pop() {
        if (stack.isNotEmpty()) {
            navDirection = -1
            stack.removeAt(stack.lastIndex)
        }
    }

    fun replace(s: Screen) {
        navDirection = 0
        if (stack.isNotEmpty()) stack[stack.lastIndex] = s else stack += s
    }

    fun switchTab(t: RootTab) {
        navDirection = 0
        stack.clear()
        tab = t
    }

    fun home() {
        navDirection = -1
        stack.clear()
        tab = RootTab.Digests
    }

    fun openResult(ranAt: Long) {
        navDirection = 1
        stack.clear()
        tab = RootTab.History
        stack += Screen.Result(ranAt)
    }

    fun parentTitle(): String {
        if (stack.size <= 1) return tab.label
        return when (val prev = stack[stack.size - 2]) {
            is Screen.Edit -> when {
                prev.oneOff -> "Quick summary"
                prev.isNew -> "New digest"
                else -> "Edit digest"
            }
            Screen.PickChats -> "Choose chats"
            is Screen.Result -> "Result"
            is Screen.Models -> "Choose model"
        }
    }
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
        if (run != 0L) nav.openResult(run)
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val base = MaterialTheme.typography
    val typography = base.copy(
        bodyLarge = base.bodyLarge.copy(lineHeight = 24.sp),
        bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp),
    )
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx),
        typography = typography,
        content = content,
    )
}

private sealed interface ViewKey {
    data class Root(val tab: RootTab) : ViewKey
    data class Detail(val screen: Screen) : ViewKey
}

@Composable
fun Root(nav: Nav) {
    BackHandler(enabled = !nav.isRoot || nav.tab != RootTab.Digests) {
        if (!nav.isRoot) nav.pop() else nav.switchTab(RootTab.Digests)
    }

    val currentKey: ViewKey = nav.top?.let { ViewKey.Detail(it) } ?: ViewKey.Root(nav.tab)
    AnimatedContent(
        targetState = currentKey,
        transitionSpec = {
            when {
                nav.navDirection > 0 -> {
                    (slideInHorizontally(tween(240)) { it / 3 } + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally(tween(220)) { -it / 5 } + fadeOut(tween(160)))
                }
                nav.navDirection < 0 -> {
                    (slideInHorizontally(tween(240)) { -it / 5 } + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(160)))
                }
                else -> fadeIn(tween(180)) togetherWith fadeOut(tween(150))
            }
        },
        label = "navigation",
    ) { key ->
        when (key) {
            is ViewKey.Root -> when (key.tab) {
                RootTab.Digests -> DigestsScreen(nav)
                RootTab.History -> HistoryScreen(nav)
                RootTab.Settings -> SettingsScreen(nav)
            }
            is ViewKey.Detail -> when (val s = key.screen) {
                is Screen.Edit -> EditJobScreen(nav, s)
                Screen.PickChats -> ChatPickerScreen(nav)
                is Screen.Result -> ResultScreen(nav, s.ranAt)
                is Screen.Models -> ModelPickerScreen(nav, s.forJob)
            }
        }
    }

    nav.runSheetJob?.let { job ->
        RunPreviewSheet(nav = nav, job = job)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    nav: Nav,
    listState: LazyListState = rememberLazyListState(),
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    bottom: (@Composable RowScope.() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val showBottomNav = nav.isRoot && bottom == null

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                navigationIcon = {
                    if (!nav.isRoot) {
                        IconButton(onClick = { onBack?.invoke() ?: nav.pop() }) {
                            AppIcon(
                                id = R.drawable.ic_back,
                                contentDescription = "Back to ${nav.parentTitle()}",
                            )
                        }
                    }
                },
                actions = actions,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(nav.snackbar) },
        floatingActionButton = floatingActionButton,
        bottomBar = {
            Column {
                ActiveRunsBar(nav = nav, addNavBarPadding = bottom == null && !showBottomNav)
                when {
                    bottom != null -> Surface(tonalElevation = 3.dp) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .imePadding()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            content = bottom,
                        )
                    }
                    showBottomNav -> NavigationBar {
                        RootTab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = nav.tab == tab,
                                onClick = { if (nav.tab != tab) nav.switchTab(tab) },
                                icon = { AppIcon(tab.icon, contentDescription = null) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { pad ->
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = pad.calculateTopPadding() + 8.dp,
                bottom = pad.calculateBottomPadding() + if (showBottomNav) 88.dp else 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
fun Section(title: String? = null, content: @Composable () -> Unit) =
    SectionCard(title = title) { content() }

@Composable
fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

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
