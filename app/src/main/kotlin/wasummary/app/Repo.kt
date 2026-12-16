package wasummary.app

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import wasummary.Job
import wasummary.OpenRouter
import wasummary.RunResult
import wasummary.UpdateSource
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Secrets (API key, 64-digit backup key) encrypted with a key that never leaves the phone's secure hardware. */
class Secrets(context: Context) {
    private val prefs = context.getSharedPreferences("secrets", Context.MODE_PRIVATE)
    private val alias = "chat_digest_secrets"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
        }.generateKey()
    }

    fun put(name: String, value: String?) {
        if (value.isNullOrBlank()) { prefs.edit().remove(name).apply(); return }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(value.toByteArray())
        prefs.edit().putString(name, Base64.encodeToString(out, Base64.NO_WRAP)).apply()
    }

    fun get(name: String): String? = runCatching {
        val raw = Base64.decode(prefs.getString(name, null) ?: return null, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
        String(c.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()
}

/** Settings, jobs and run history. UI observes the StateFlows. */
class Repo(private val context: Context) {
    private val secrets = Secrets(context)
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val jobsFile = File(context.filesDir, "jobs.json")
    private val runsDir = File(context.filesDir, "runs").apply { mkdirs() }

    /** Bumped whenever a setting changes, so screens can refresh. */
    val settingsVersion = MutableStateFlow(0)
    private fun changed() { settingsVersion.value++ }

    var openRouterKey: String?
        get() = secrets.get("openrouter_key")
        set(v) { secrets.put("openrouter_key", v?.trim()); changed() }

    var backupKey: String?
        get() = secrets.get("backup_key")
        set(v) { secrets.put("backup_key", v?.trim()); changed() }

    var folderUri: Uri?
        get() = prefs.getString("folder", null)?.let(Uri::parse)
        set(v) { prefs.edit().putString("folder", v?.toString()).apply(); changed() }

    var myNumber: String?
        get() = prefs.getString("my_number", null)
        set(v) { prefs.edit().putString("my_number", v?.filter(Char::isDigit)).apply(); changed() }

    var defaultModel: String
        get() = prefs.getString("model", null) ?: OpenRouter.DEFAULT_MODEL
        set(v) { prefs.edit().putString("model", v).apply(); changed() }

    var updateUrl: String
        get() {
            val saved = prefs.getString("update_url", null)?.trim()
            if (saved.isNullOrBlank() || saved == UpdateSource.LEGACY_TAILSCALE_URL) {
                return UpdateSource.DEFAULT_UPDATE_URL
            }
            return saved
        }
        set(v) {
            val normalized = UpdateSource.normalizeBaseUrl(v)
            prefs.edit().apply {
                if (normalized == UpdateSource.DEFAULT_UPDATE_URL) remove("update_url")
                else putString("update_url", normalized)
            }.apply()
            changed()
        }

    var dismissedUpdateCode: Int
        get() = prefs.getInt("dismissed_update_code", 0)
        set(v) { prefs.edit().putInt("dismissed_update_code", v).apply(); changed() }

    // ---- jobs ----
    private val _jobs = MutableStateFlow(loadJobs())
    val jobs: StateFlow<List<Job>> = _jobs

    private fun loadJobs(): List<Job> = runCatching {
        json.decodeFromString<List<Job>>(jobsFile.readText())
    }.getOrDefault(emptyList())

    @Synchronized fun saveJob(job: Job) {
        val list = _jobs.value.toMutableList()
        val i = list.indexOfFirst { it.id == job.id }
        if (i >= 0) list[i] = job else list += job
        write(list)
    }

    @Synchronized fun deleteJob(id: String) = write(_jobs.value.filterNot { it.id == id })

    fun job(id: String) = _jobs.value.firstOrNull { it.id == id }

    private fun write(list: List<Job>) {
        val tmp = File(jobsFile.path + ".tmp")
        tmp.writeText(json.encodeToString(list))
        tmp.renameTo(jobsFile)
        _jobs.value = list
    }

    // ---- run history ----
    private val _runs = MutableStateFlow(loadRuns())
    val runs: StateFlow<List<RunResult>> = _runs

    private fun loadRuns(): List<RunResult> = (runsDir.listFiles() ?: emptyArray())
        .mapNotNull { f -> runCatching { json.decodeFromString<RunResult>(f.readText()) }.getOrNull() }
        .sortedByDescending { it.ranAt }

    @Synchronized fun addRun(r: RunResult) {
        File(runsDir, "${r.ranAt}.json").writeText(json.encodeToString(r))
        val all = (listOf(r) + _runs.value).sortedByDescending { it.ranAt }
        all.drop(300).forEach { File(runsDir, "${it.ranAt}.json").delete() }
        _runs.value = all.take(300)
    }

    fun run(ranAt: Long) = _runs.value.firstOrNull { it.ranAt == ranAt }

    @Synchronized fun deleteRun(ranAt: Long) {
        File(runsDir, "$ranAt.json").delete()
        _runs.value = _runs.value.filterNot { it.ranAt == ranAt }
    }

    @Synchronized fun restoreRun(r: RunResult) {
        File(runsDir, "${r.ranAt}.json").writeText(json.encodeToString(r))
        val all = (_runs.value.filterNot { it.ranAt == r.ranAt } + r).sortedByDescending { it.ranAt }
        all.drop(300).forEach { File(runsDir, "${it.ranAt}.json").delete() }
        _runs.value = all.take(300)
    }

    // ---- model list (cached for the session) ----
    val models = MutableStateFlow<List<OpenRouter.ModelInfo>>(emptyList())

    fun modelInfo(id: String) = models.value.firstOrNull { it.id == id }

    companion object {
        const val DEFAULT_UPDATE_URL = UpdateSource.DEFAULT_UPDATE_URL
    }
}
