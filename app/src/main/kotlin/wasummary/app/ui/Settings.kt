package wasummary.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wasummary.Crypt15
import wasummary.OpenRouter
import wasummary.ReleaseManifest
import wasummary.UpdateSource

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(nav: Nav) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val version by repo.settingsVersion.collectAsState()

    var credit by remember { mutableStateOf<String?>(null) }
    var creditTick by remember { mutableStateOf(0) }
    var signInBusy by remember { mutableStateOf(false) }
    var signInMessage by remember { mutableStateOf<String?>(null) }
    var signInIsError by remember { mutableStateOf(false) }
    var pasteKeyDialog by remember { mutableStateOf(false) }

    var backupKeyText by remember { mutableStateOf("") }
    var showBackupKey by remember { mutableStateOf(false) }
    var backupKeyError by remember { mutableStateOf<String?>(null) }
    var confirmRemoveBackupKey by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }

    var number by remember { mutableStateOf(repo.myNumber?.let { "+$it" } ?: "") }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }

    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var availableUpdate by remember { mutableStateOf<ReleaseManifest?>(null) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var showInstallPermission by remember { mutableStateOf(false) }

    var updateUrl by remember { mutableStateOf(repo.updateUrl) }
    var updateUrlError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(version, creditTick) {
        val key = repo.openRouterKey
        credit = if (key == null) null else withContext(Dispatchers.IO) { OpenRouter(key).credits() }?.let { money(it) } ?: "unknown"
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            repo.folderUri = uri
            ctx.app.backup.reset()
            scope.launch { nav.snackbar.showSnackbar("Backup folder saved") }
        }
    }
    var permTick by remember { mutableStateOf(0) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permTick++ }
    fun granted(p: String): Boolean {
        permTick // observe refresh
        return ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    }

    fun triggerInstall(v: ReleaseManifest) {
        if (!Updater.canInstallPackages(ctx)) {
            showInstallPermission = true
            return
        }
        downloadingUpdate = true
        downloadProgress = null
        downloadError = null
        scope.launch {
            try {
                Updater.install(ctx, v) { p -> downloadProgress = p }
            } catch (e: Exception) {
                downloadError = e.message ?: "Update download failed."
            } finally {
                downloadingUpdate = false
            }
        }
    }

    Page("Settings", nav) {
        // ---- AI (OpenRouter) ----
        item(key = "ai") {
            val connected = repo.openRouterKey != null
            SectionCard(
                title = "AI (OpenRouter)",
                icon = R.drawable.ic_bolt,
                trailing = {
                    StatusPill(
                        tone = if (connected) StatusTone.Success else StatusTone.Warning,
                        label = if (connected) "Connected" else "Not signed in",
                        icon = if (connected) R.drawable.ic_check_circle else R.drawable.ic_error,
                    )
                },
            ) {
                if (connected) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Credit left: ${credit ?: "Checking…"}", fontWeight = FontWeight.Medium)
                            Hint("Billed directly to your OpenRouter account.")
                        }
                        IconButton(onClick = { credit = null; creditTick++ }) {
                            AppIcon(R.drawable.ic_refresh, contentDescription = "Refresh credit balance")
                        }
                        TextButton(onClick = { confirmSignOut = true }) { Text("Sign out") }
                    }
                } else {
                    Hint("Summaries use your own OpenRouter account so nothing goes through a middleman server.")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            enabled = !signInBusy,
                            onClick = {
                                signInBusy = true; signInMessage = null; signInIsError = false
                                scope.launch {
                                    try {
                                        repo.openRouterKey = SignIn.run(ctx)
                                        signInMessage = "Signed in to OpenRouter"
                                        signInIsError = false
                                    } catch (e: Exception) {
                                        signInMessage = "Sign-in failed: ${e.message}"
                                        signInIsError = true
                                    } finally {
                                        signInBusy = false
                                    }
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(if (signInBusy) "Waiting for browser…" else "Sign in with OpenRouter") }
                        OutlinedButton(
                            onClick = { pasteKeyDialog = true },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Paste API key") }
                    }
                }
                signInMessage?.let { msg ->
                    if (signInIsError) InlineError(msg) else Hint(msg)
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable { nav.push(Screen.Models(forJob = false)) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Default model", fontWeight = FontWeight.Medium)
                        Hint(repo.defaultModel)
                    }
                    Text("Change", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    AppIcon(R.drawable.ic_chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Hint("Privacy: requests ask OpenRouter to route only to zero-retention providers.")
            }
        }

        // ---- WhatsApp backup ----
        item(key = "backup") {
            val backupReady = repo.folderUri != null && repo.backupKey != null
            SectionCard(
                title = "WhatsApp backup",
                icon = R.drawable.ic_folder,
                trailing = {
                    StatusPill(
                        tone = if (backupReady) StatusTone.Success else StatusTone.Warning,
                        label = if (backupReady) "Ready" else "Setup needed",
                        icon = if (backupReady) R.drawable.ic_check_circle else R.drawable.ic_error,
                    )
                },
            ) {
                ExpandableSection(
                    title = "How to enable WhatsApp 64-digit backup",
                    summary = "Step-by-step instructions in WhatsApp",
                    icon = R.drawable.ic_info,
                    initiallyExpanded = !backupReady,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Hint("1. Open WhatsApp → Settings → Chats → Chat backup → End-to-end encrypted backup.")
                    Hint("2. Turn it on using “Use 64-digit encryption key instead” and save/copy the key.")
                    Hint("3. Tap Back up in WhatsApp so msgstore.db.crypt15 is written on this phone.")
                    Hint("4. Pick Android › media › com.whatsapp › WhatsApp › Databases below.")
                }

                // Folder
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Backup folder", fontWeight = FontWeight.Medium)
                        Hint(repo.folderUri?.let { Uri.decode(it.lastPathSegment ?: "").substringAfter(':') } ?: "Not selected")
                    }
                    OutlinedButton(
                        onClick = {
                            pickFolder.launch(
                                DocumentsContract.buildDocumentUri(
                                    "com.android.externalstorage.documents",
                                    "primary:Android/media/com.whatsapp/WhatsApp/Databases",
                                )
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(if (repo.folderUri == null) "Choose" else "Change") }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // 64-digit key
                Text("64-digit backup key", fontWeight = FontWeight.Medium)
                if (repo.backupKey != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        StatusPill(tone = StatusTone.Success, label = "Encrypted in Android Keystore", icon = R.drawable.ic_key)
                        TextButton(onClick = { confirmRemoveBackupKey = true }) { Text("Remove") }
                    }
                } else {
                    Hint("Accepts 64 hex characters (spaces or dashes allowed).")
                    OutlinedTextField(
                        value = backupKeyText,
                        onValueChange = { backupKeyText = it; backupKeyError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("64-digit key") },
                        placeholder = { Text("Paste key from WhatsApp") },
                        visualTransformation = if (showBackupKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showBackupKey = !showBackupKey }) {
                                AppIcon(
                                    id = if (showBackupKey) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                                    contentDescription = if (showBackupKey) "Hide key" else "Show key",
                                )
                            }
                        },
                        singleLine = true,
                        isError = backupKeyError != null,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    )
                    backupKeyError?.let { InlineError(it) }
                    Button(
                        onClick = {
                            try {
                                Crypt15.parseRootKey(backupKeyText)
                                repo.backupKey = backupKeyText
                                backupKeyText = ""
                                backupKeyError = null
                                ctx.app.backup.reset()
                                testResult = null
                                focusManager.clearFocus()
                                scope.launch { nav.snackbar.showSnackbar("Backup key saved") }
                            } catch (e: Crypt15.BadKeyException) {
                                backupKeyError = e.message
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Save key") }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Phone number
                Text("Your WhatsApp number (optional)", fontWeight = FontWeight.Medium)
                Hint("Include country code to highlight mentions and replies to you in “For you”.")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = number,
                        onValueChange = { number = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Phone number") },
                        placeholder = { Text("+1 555 123 4567") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    )
                    FilledTonalButton(
                        onClick = {
                            repo.myNumber = number
                            focusManager.clearFocus()
                            scope.launch { nav.snackbar.showSnackbar("Phone number saved") }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Save") }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Test backup
                Button(
                    enabled = !testing,
                    onClick = {
                        testing = true; testResult = null
                        scope.launch {
                            testResult = try {
                                withContext(Dispatchers.IO) {
                                    val (store, info) = ctx.app.backup.open()
                                    val chats = store.chats()
                                    val extra = if (repo.myNumber != null) " · ${store.mentionsOfMeCount()} mentions of you" else ""
                                    true to "Backup from ${whenText(info.modified)} · ${chats.size} chats (${chats.count { it.isGroup }} groups)$extra"
                                }
                            } catch (e: Exception) {
                                false to (e.message ?: e.toString())
                            }
                            testing = false
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    if (testing) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Decrypting backup…", Modifier.padding(start = 10.dp))
                    } else {
                        Text("Test backup")
                    }
                }
                testResult?.let { (ok, msg) ->
                    if (ok) {
                        StatusPill(tone = StatusTone.Success, label = "Verified", icon = R.drawable.ic_check_circle)
                        Text(msg, style = MaterialTheme.typography.bodySmall)
                    } else {
                        InlineError(msg)
                    }
                }
            }
        }

        // ---- Permissions ----
        item(key = "permissions") {
            SectionCard(title = "Permissions", icon = R.drawable.ic_notifications) {
                PermissionRow(
                    title = "Contacts",
                    why = "Show saved contact names instead of phone numbers.",
                    granted = granted(Manifest.permission.READ_CONTACTS),
                    onAllow = { askPermission.launch(Manifest.permission.READ_CONTACTS) },
                    onOpenAppSettings = {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                PermissionRow(
                    title = "Notifications",
                    why = "Alert you when scheduled digests finish.",
                    granted = granted(Manifest.permission.POST_NOTIFICATIONS),
                    onAllow = { askPermission.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    onOpenAppSettings = {
                        ctx.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                )
            }
        }

        // ---- App & GitHub Updates ----
        item(key = "updates") {
            SectionCard(
                title = "App & updates",
                subtitle = "Version ${Updater.currentName(ctx)} (${Updater.currentCode(ctx)})",
                icon = R.drawable.ic_download,
            ) {
                Hint("Updates are fetched automatically from GitHub Releases and verified by SHA-256 checksum.")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        enabled = !checkingUpdate && !downloadingUpdate,
                        onClick = {
                            checkingUpdate = true
                            updateStatus = null
                            availableUpdate = null
                            scope.launch {
                                try {
                                    val v = Updater.check(ctx)
                                    if (v == null) {
                                        updateStatus = true to "You're on the latest version."
                                    } else {
                                        availableUpdate = v
                                        updateStatus = true to "Found v${v.versionName}."
                                    }
                                } catch (e: Exception) {
                                    updateStatus = false to (e.message ?: "Couldn't check GitHub for updates.")
                                } finally {
                                    checkingUpdate = false
                                }
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        if (checkingUpdate) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Checking…", Modifier.padding(start = 10.dp))
                        } else {
                            Text("Check for updates")
                        }
                    }
                }

                updateStatus?.let { (ok, msg) ->
                    if (ok && availableUpdate == null) {
                        StatusPill(tone = StatusTone.Success, label = msg, icon = R.drawable.ic_check_circle)
                    } else if (!ok) {
                        InlineError(msg)
                    }
                }

                availableUpdate?.let { v ->
                    UpdateBanner(
                        manifest = v,
                        downloading = downloadingUpdate,
                        progress = downloadProgress,
                        error = downloadError,
                        onInstall = { triggerInstall(v) },
                    )
                }

                ExpandableSection(
                    title = "Advanced update source",
                    summary = UpdateSource.githubRepoSlug(repo.updateUrl) ?: repo.updateUrl,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Hint("Enter a GitHub repository (owner/repo) or HTTPS release base URL hosting version.json.")
                    OutlinedTextField(
                        value = updateUrl,
                        onValueChange = { updateUrl = it; updateUrlError = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("GitHub repo or HTTPS URL") },
                        singleLine = true,
                        isError = updateUrlError != null,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                    )
                    updateUrlError?.let { InlineError(it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = updateUrl.trim() != repo.updateUrl,
                            onClick = {
                                try {
                                    repo.updateUrl = updateUrl
                                    updateUrl = repo.updateUrl
                                    updateUrlError = null
                                    focusManager.clearFocus()
                                    scope.launch { nav.snackbar.showSnackbar("Update source saved") }
                                } catch (e: Exception) {
                                    updateUrlError = e.message ?: "Invalid update source."
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text("Save") }
                        if (repo.updateUrl != UpdateSource.DEFAULT_UPDATE_URL) {
                            OutlinedButton(
                                onClick = {
                                    repo.updateUrl = UpdateSource.DEFAULT_UPDATE_URL
                                    updateUrl = repo.updateUrl
                                    updateUrlError = null
                                    scope.launch { nav.snackbar.showSnackbar("Reset to official GitHub Releases") }
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("Reset default") }
                        }
                    }
                }
            }
        }
    }

    if (pasteKeyDialog) {
        var k by remember { mutableStateOf("") }
        var showK by remember { mutableStateOf(false) }
        var kErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { pasteKeyDialog = false },
            title = { Text("OpenRouter API key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Hint("Create a key at openrouter.ai › Keys (starts with sk-or-).")
                    OutlinedTextField(
                        value = k,
                        onValueChange = { k = it; kErr = null },
                        label = { Text("API key") },
                        singleLine = true,
                        isError = kErr != null,
                        visualTransformation = if (showK) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showK = !showK }) {
                                AppIcon(
                                    id = if (showK) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
                                    contentDescription = if (showK) "Hide API key" else "Show API key",
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    )
                    kErr?.let { InlineError(it) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val trimmed = k.trim()
                    if (trimmed.length < 10) {
                        kErr = "Paste your full OpenRouter API key."
                    } else {
                        repo.openRouterKey = trimmed
                        pasteKeyDialog = false
                        scope.launch { nav.snackbar.showSnackbar("OpenRouter key saved") }
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { pasteKeyDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out of OpenRouter?") },
            text = { Text("Scheduled digests won't run until you sign in again.") },
            confirmButton = {
                TextButton(onClick = {
                    repo.openRouterKey = null
                    confirmSignOut = false
                }) { Text("Sign out", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                Button(onClick = { confirmSignOut = false }) { Text("Cancel") }
            },
        )
    }

    if (confirmRemoveBackupKey) {
        AlertDialog(
            onDismissRequest = { confirmRemoveBackupKey = false },
            title = { Text("Remove 64-digit backup key?") },
            text = { Text("You'll need to re-enter it to decrypt future WhatsApp backups.") },
            confirmButton = {
                TextButton(onClick = {
                    repo.backupKey = null
                    ctx.app.backup.reset()
                    confirmRemoveBackupKey = false
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                Button(onClick = { confirmRemoveBackupKey = false }) { Text("Cancel") }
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

@Composable
private fun PermissionRow(
    title: String,
    why: String,
    granted: Boolean,
    onAllow: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Hint(why)
        }
        if (granted) {
            StatusPill(tone = StatusTone.Success, label = "Allowed", icon = R.drawable.ic_check_circle)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onOpenAppSettings) { Text("App info") }
                FilledTonalButton(onClick = onAllow, modifier = Modifier.heightIn(min = 48.dp)) { Text("Allow") }
            }
        }
    }
}

/** Typical run used to compare prices: ~10k tokens in, ~1.5k out. */
private fun typicalCost(m: OpenRouter.ModelInfo) = 10_000 * m.inputPrice + 1_500 * m.outputPrice

@Composable
fun ModelPickerScreen(nav: Nav, forJob: Boolean) {
    val ctx = LocalContext.current
    val repo = ctx.app.repo
    val focusManager = LocalFocusManager.current
    var models by remember { mutableStateOf<List<OpenRouter.ModelInfo>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val current = if (forJob) nav.draft?.model else repo.defaultModel

    LaunchedEffect(Unit) {
        try {
            models = ctx.app.runner.models()
        } catch (e: Exception) {
            error = e.message ?: "Failed to load models."
        }
    }

    fun choose(id: String?) {
        if (forJob) nav.draft = nav.draft?.copy(model = id) else if (id != null) repo.defaultModel = id
        nav.pop()
    }

    Page("Choose model", nav) {
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Search models") },
                placeholder = { Text("Gemini, Claude, GPT, DeepSeek…") },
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
        item(key = "price-note") {
            Hint("Estimated prices shown per typical summary (~100–300 messages).")
        }
        if (forJob) {
            item(key = "job-default") {
                ModelRow("Default model", repo.defaultModel, null, current == null) { choose(null) }
            }
        }
        when {
            error != null -> item(key = "error") {
                SectionCard(title = "Couldn't load models", icon = R.drawable.ic_error) {
                    InlineError(error!!)
                }
            }
            models == null -> item(key = "loading") {
                Row(
                    modifier = Modifier.padding(vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                    Text("Loading OpenRouter models…")
                }
            }
            else -> {
                val all = models!!
                val q = query.trim()
                val match = { m: OpenRouter.ModelInfo -> q.isEmpty() || m.id.contains(q, true) || m.name.contains(q, true) }
                val rec = OpenRouter.RECOMMENDED.mapNotNull { id -> all.firstOrNull { it.id == id } }.filter(match)
                val rest = all.filter(match).sortedBy { it.name.lowercase() }

                if (rec.isEmpty() && rest.isEmpty()) {
                    item(key = "no-match") {
                        EmptyState(
                            icon = R.drawable.ic_search,
                            title = "No models match “$q”",
                            body = "Try another model name or clear the search.",
                            primaryLabel = "Clear search",
                            onPrimary = { query = "" },
                        )
                    }
                } else {
                    if (rec.isNotEmpty()) {
                        item(key = "hdr-rec") {
                            Text("Recommended", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        items(rec, key = { "r-" + it.id }) { m ->
                            ModelRow(m.name, m.id, typicalCost(m), m.id == current) { choose(m.id) }
                        }
                    }
                    item(key = "hdr-all") {
                        Text("All models (${rest.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(rest, key = { it.id }) { m ->
                        ModelRow(m.name, m.id, typicalCost(m), m.id == current) { choose(m.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelRow(name: String, id: String, cost: Double?, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (selected) {
            AppIcon(R.drawable.ic_check_circle, contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium)
            Hint(id)
        }
        if (cost != null) {
            StatusPill(tone = StatusTone.Neutral, label = "~" + money(cost))
        }
    }
}
