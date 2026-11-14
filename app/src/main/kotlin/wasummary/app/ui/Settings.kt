package wasummary.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wasummary.Crypt15
import wasummary.OpenRouter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(nav: Nav) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    val scope = rememberCoroutineScope()
    val version by repo.settingsVersion.collectAsState()

    var credit by remember { mutableStateOf<String?>(null) }
    var signInBusy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var pasteKey by remember { mutableStateOf(false) }
    var backupKeyText by remember { mutableStateOf("") }
    var number by remember { mutableStateOf(repo.myNumber?.let { "+$it" } ?: "") }
    var test by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var updateText by remember { mutableStateOf<String?>(null) }
    var updateUrl by remember { mutableStateOf(repo.updateUrl) }

    LaunchedEffect(version) {
        val key = repo.openRouterKey
        credit = if (key == null) null else withContext(Dispatchers.IO) { OpenRouter(key).credits() }?.let { money(it) } ?: "unknown"
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            repo.folderUri = uri
            ctx.app.backup.reset()
        }
    }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { repo.myNumber = repo.myNumber }
    fun granted(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    Page("Settings", nav) {
        // ---- OpenRouter ----
        item {
            Section("AI (OpenRouter)") {
                if (repo.openRouterKey != null) {
                    Text("Connected ✓ · credit left: ${credit ?: "…"}", fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = { repo.openRouterKey = null }) { Text("Sign out") }
                } else {
                    Hint("Summaries are made by an AI model through OpenRouter, billed to your OpenRouter credit.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !signInBusy, onClick = {
                            signInBusy = true; message = null
                            scope.launch {
                                try { repo.openRouterKey = SignIn.run(ctx); message = "Signed in ✓" }
                                catch (e: Exception) { message = "Sign-in failed: ${e.message}" }
                                finally { signInBusy = false }
                            }
                        }) { Text(if (signInBusy) "Waiting for browser…" else "Sign in with OpenRouter") }
                        OutlinedButton(onClick = { pasteKey = true }) { Text("Paste key") }
                    }
                }
                message?.let { Hint(it) }
                Gap(4)
                Row(Modifier.fillMaxWidth().clickable { nav.push(Screen.Models(forJob = false)) }) {
                    Column(Modifier.weight(1f)) { Text("Default model"); Hint(repo.defaultModel) }
                    TextButton(onClick = { nav.push(Screen.Models(forJob = false)) }) { Text("Change") }
                }
                Hint("Requests only go to providers that don't store or train on your messages.")
            }
        }

        // ---- WhatsApp backup ----
        item {
            Section("WhatsApp backup") {
                Text("Folder", fontWeight = FontWeight.SemiBold)
                Hint(repo.folderUri?.let { Uri.decode(it.lastPathSegment ?: "").substringAfter(':') } ?: "Not chosen")
                OutlinedButton(onClick = {
                    pickFolder.launch(DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Android/media/com.whatsapp/WhatsApp/Databases"))
                }) { Text(if (repo.folderUri == null) "Choose folder" else "Change folder") }
                Hint("Pick Android › media › com.whatsapp › WhatsApp › Databases, then “Use this folder”.")

                Gap(8)
                Text("64-digit key", fontWeight = FontWeight.SemiBold)
                if (repo.backupKey != null) {
                    Hint("Saved ✓ (stored encrypted on this phone)")
                    TextButton(onClick = { repo.backupKey = null; ctx.app.backup.reset() }) { Text("Remove key") }
                } else {
                    OutlinedTextField(
                        backupKeyText, { backupKeyText = it }, Modifier.fillMaxWidth(),
                        placeholder = { Text("Paste the key from WhatsApp") },
                        visualTransformation = PasswordVisualTransformation(), singleLine = true,
                    )
                    Button(enabled = backupKeyText.isNotBlank(), onClick = {
                        try { Crypt15.parseRootKey(backupKeyText); repo.backupKey = backupKeyText; backupKeyText = ""; ctx.app.backup.reset(); test = null }
                        catch (e: Crypt15.BadKeyException) { test = e.message }
                    }) { Text("Save key") }
                }

                Gap(8)
                Text("Your WhatsApp number", fontWeight = FontWeight.SemiBold)
                Hint("Used to find mentions of you and replies to your messages.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(number, { number = it }, Modifier.weight(1f), placeholder = { Text("+972 5…") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                    FilledTonalButton(onClick = { repo.myNumber = number }, Modifier.padding(top = 8.dp)) { Text("Save") }
                }

                Gap(8)
                Button(enabled = !testing, onClick = {
                    testing = true; test = null
                    scope.launch {
                        test = try {
                            withContext(Dispatchers.IO) {
                                val (store, info) = ctx.app.backup.open()
                                val chats = store.chats()
                                "✓ Backup of ${whenText(info.modified)} · ${chats.size} chats (${chats.count { it.isGroup }} groups)" +
                                    if (repo.myNumber != null) " · ${store.mentionsOfMeCount()} mentions of you" else ""
                            }
                        } catch (e: Exception) { "✗ " + (e.message ?: e.toString()) }
                        testing = false
                    }
                }) { Text(if (testing) "Decrypting…" else "Test backup") }
                if (testing) CircularProgressIndicator()
                test?.let { Text(it) }
            }
        }

        // ---- Permissions ----
        item {
            Section("Permissions") {
                PermissionRow("Contacts", "Show your saved names instead of phone numbers.", granted(Manifest.permission.READ_CONTACTS)) {
                    askPermission.launch(Manifest.permission.READ_CONTACTS)
                }
                PermissionRow("Notifications", "Show summaries when scheduled jobs finish.", granted(Manifest.permission.POST_NOTIFICATIONS)) {
                    askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        }

        // ---- Updates ----
        item {
            Section("App") {
                Text("Version ${Updater.currentName(ctx)} (${Updater.currentCode(ctx)})")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        updateText = "Checking…"
                        scope.launch {
                            updateText = try {
                                val v = Updater.check(ctx)
                                if (v == null) "Up to date ✓" else { Updater.install(ctx, v); "Installing ${v.versionName}…" }
                            } catch (e: Exception) { "Can't reach the update server (is Tailscale on?)" }
                        }
                    }) { Text("Check for updates") }
                }
                updateText?.let { Hint(it) }
                OutlinedTextField(updateUrl, { updateUrl = it }, Modifier.fillMaxWidth(), label = { Text("Update server") }, singleLine = true)
                if (updateUrl != repo.updateUrl) TextButton(onClick = { repo.updateUrl = updateUrl }) { Text("Save") }
            }
        }
    }

    if (pasteKey) {
        var k by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pasteKey = false },
            title = { Text("OpenRouter API key") },
            text = {
                Column {
                    Hint("Create one at openrouter.ai › Keys. It starts with sk-or-.")
                    OutlinedTextField(k, { k = it }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = { TextButton(enabled = k.isNotBlank(), onClick = { repo.openRouterKey = k; pasteKey = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { pasteKey = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PermissionRow(title: String, why: String, granted: Boolean, ask: () -> Unit) {
    Row {
        Column(Modifier.weight(1f)) { Text(title); Hint(why) }
        if (granted) Text("Allowed ✓", Modifier.padding(top = 4.dp)) else TextButton(onClick = ask) { Text("Allow") }
    }
}

/** Typical run used to compare prices: ~10k tokens in, ~1.5k out. */
private fun typicalCost(m: OpenRouter.ModelInfo) = 10_000 * m.inputPrice + 1_500 * m.outputPrice

@Composable
fun ModelPickerScreen(nav: Nav, forJob: Boolean) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    var models by remember { mutableStateOf<List<OpenRouter.ModelInfo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val current = if (forJob) nav.draft?.model else repo.defaultModel

    LaunchedEffect(Unit) {
        try { models = ctx.app.runner.models() } catch (e: Exception) { error = e.message }
    }

    fun choose(id: String?) {
        if (forJob) nav.draft = nav.draft?.copy(model = id) else if (id != null) repo.defaultModel = id
        nav.pop()
    }

    Page("Choose model", nav) {
        item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search models") }, singleLine = true) }
        item { Hint("Price is for a typical summary (about 100–300 messages).") }
        if (forJob) item {
            ModelRow("Default", repo.defaultModel, null, current == null) { choose(null) }
        }
        when {
            error != null -> item { Text("Couldn't load models: $error") }
            models == null -> item { CircularProgressIndicator() }
            else -> {
                val all = models!!
                val q = query.trim()
                val match = { m: OpenRouter.ModelInfo -> q.isEmpty() || m.id.contains(q, true) || m.name.contains(q, true) }
                val rec = OpenRouter.RECOMMENDED.mapNotNull { id -> all.firstOrNull { it.id == id } }.filter(match)
                if (rec.isNotEmpty()) {
                    item { Text("Recommended", style = MaterialTheme.typography.titleSmall) }
                    items(rec, key = { "r" + it.id }) { m -> ModelRow(m.name, m.id, typicalCost(m), m.id == current) { choose(m.id) } }
                }
                item { Text("All models", style = MaterialTheme.typography.titleSmall) }
                items(all.filter(match).sortedBy { it.name.lowercase() }, key = { it.id }) { m ->
                    ModelRow(m.name, m.id, typicalCost(m), m.id == current) { choose(m.id) }
                }
            }
        }
    }
}

@Composable
private fun ModelRow(name: String, id: String, cost: Double?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp)) {
        Column(Modifier.weight(1f)) {
            Text((if (selected) "✓ " else "") + name, fontWeight = if (selected) FontWeight.SemiBold else null)
            Hint(id)
        }
        if (cost != null) Text("~" + money(cost), style = MaterialTheme.typography.bodySmall)
    }
}
