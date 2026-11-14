package wasummary.app

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI

/** Self-update from the home server over Tailscale: {url}/version.json + {url}/<apk>. */
object Updater {
    @Serializable
    data class Version(val versionCode: Int, val versionName: String, val apk: String, val notes: String = "")

    private val json = Json { ignoreUnknownKeys = true }

    fun currentCode(context: Context): Long = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    fun currentName(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    /** Newer version on the server, or null. Throws if the server can't be reached. */
    suspend fun check(context: Context): Version? = withContext(Dispatchers.IO) {
        val base = context.app.repo.updateUrl.trimEnd('/')
        val conn = URI("$base/version.json").toURL().openConnection().apply { connectTimeout = 8000; readTimeout = 8000 }
        val v = json.decodeFromString<Version>(conn.getInputStream().bufferedReader().use { it.readText() })
        if (v.versionCode > currentCode(context)) v else null
    }

    suspend fun install(context: Context, v: Version) {
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val f = File(dir, "update.apk")
            val base = context.app.repo.updateUrl.trimEnd('/')
            URI("$base/${v.apk}").toURL().openStream().use { i -> f.outputStream().use { i.copyTo(it) } }
            f
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
