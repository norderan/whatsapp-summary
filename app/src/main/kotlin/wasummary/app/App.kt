package wasummary.app

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wasummary.Job
import wasummary.JobRunner
import wasummary.OpenRouter
import wasummary.Range
import wasummary.RunResult
import wasummary.Schedule
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

class App : Application() {
    lateinit var repo: Repo
    lateinit var backup: Backup
    lateinit var runner: Runner

    override fun onCreate() {
        super.onCreate()
        repo = Repo(this)
        backup = Backup(this, repo)
        runner = Runner(this, repo, backup)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Summaries", NotificationManager.IMPORTANCE_DEFAULT)
        )
        Scheduler.rescheduleAll(this)
    }

    companion object { const val CHANNEL = "summaries" }
}

val Context.app get() = applicationContext as App

/** Plans and runs jobs. Used by the UI ("Run now") and by the scheduled worker. */
class Runner(private val context: Context, private val repo: Repo, private val backup: Backup) {

    class Prepared(val plan: JobRunner.Plan, val backup: Backup.Info, val model: String, val estCost: Double?)

    data class ActiveRun(
        val id: String,
        val jobId: String,
        val jobName: String,
        val messageCount: Int,
        val model: String,
        val phase: Phase,
    ) {
        sealed interface Phase {
            data object Running : Phase
            data class Done(val ranAt: Long) : Phase
            data class Failed(val message: String) : Phase
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _activeRuns = MutableStateFlow<List<ActiveRun>>(emptyList())
    val activeRuns: StateFlow<List<ActiveRun>> = _activeRuns

    fun startRun(p: Prepared) {
        val runId = UUID.randomUUID().toString()
        val label = p.plan.job.name.ifBlank { "Quick summary" }
        val entry = ActiveRun(
            id = runId,
            jobId = p.plan.job.id,
            jobName = label,
            messageCount = p.plan.messageCount,
            model = p.model,
            phase = ActiveRun.Phase.Running,
        )
        _activeRuns.update { list -> list.filterNot { it.jobId == p.plan.job.id && it.phase !is ActiveRun.Phase.Running } + entry }
        scope.launch {
            try {
                val r = execute(p)
                val nextPhase = if (r.error != null) ActiveRun.Phase.Failed(r.error!!) else ActiveRun.Phase.Done(r.ranAt)
                _activeRuns.update { list -> list.map { if (it.id == runId) it.copy(phase = nextPhase) else it } }
            } catch (e: Exception) {
                val msg = e.message ?: e.toString()
                _activeRuns.update { list -> list.map { if (it.id == runId) it.copy(phase = ActiveRun.Phase.Failed(msg)) else it } }
            }
        }
    }

    fun dismissActiveRun(id: String) {
        _activeRuns.update { list -> list.filterNot { it.id == id } }
    }

    suspend fun prepare(job: Job): Prepared = withContext(Dispatchers.IO) {
        val (store, info) = backup.open()
        val plan = JobRunner(store, ZoneId.systemDefault()).plan(job)
        val model = job.model ?: repo.defaultModel
        Prepared(plan, info, model, modelInfo(model)?.let { plan.estCost(it) })
    }

    suspend fun execute(p: Prepared): RunResult = withContext(Dispatchers.IO) {
        val key = repo.openRouterKey ?: throw Backup.SetupException("Sign in to OpenRouter in Settings.")
        val (store, _) = backup.open()
        val result = JobRunner(store, ZoneId.systemDefault()).run(p.plan, OpenRouter(key, p.model))
        repo.addRun(result)
        val saved = repo.job(p.plan.job.id)
        if (saved != null && result.error == null && saved.range is Range.SinceLastRun && p.plan.messageCount > 0) {
            repo.saveJob(saved.copy(coveredUntil = maxOf(p.plan.untilMs, saved.coveredUntil ?: 0)))
        }
        if (p.plan.job.notify) Notifier.show(context, result)
        result
    }

    suspend fun models(): List<OpenRouter.ModelInfo> = withContext(Dispatchers.IO) {
        if (repo.models.value.isEmpty()) repo.models.value = OpenRouter(repo.openRouterKey ?: "").listModels()
        repo.models.value
    }

    private suspend fun modelInfo(id: String) = runCatching { models() }.getOrNull()?.firstOrNull { it.id == id }
}

object Notifier {
    fun show(context: Context, r: RunResult) {
        val open = PendingIntent.getActivity(
            context, r.ranAt.toInt(),
            Intent(context, MainActivity::class.java).putExtra("run", r.ranAt).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = r.error?.let { "Failed: $it" } ?: plainText(r.summary)
        val n = NotificationCompat.Builder(context, App.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(r.jobName)
            .setContentText(text.lineSequence().firstOrNull { it.isNotBlank() } ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(1500)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(r.ranAt.toInt(), n) }
    }

    /** Markdown -> readable notification text. "For you" comes first, as in the summary. */
    fun plainText(md: String) = md.lineSequence()
        .map { it.replace("**", "").replace("`", "") }
        .map { if (it.startsWith("## ")) "▸ " + it.removePrefix("## ") else it.replace(Regex("^\\s*[-*] "), "• ") }
        .filter { it.isNotBlank() }
        .joinToString("\n")
}

object Scheduler {
    fun next(s: Schedule, now: ZonedDateTime = ZonedDateTime.now()): ZonedDateTime? {
        if (s.days.isEmpty()) return null
        var t = now.withHour(s.hour).withMinute(s.minute).withSecond(0).withNano(0)
        if (!t.isAfter(now)) t = t.plusDays(1)
        repeat(8) { if (t.dayOfWeek.value in s.days) return t; t = t.plusDays(1) }
        return null
    }

    private fun intent(context: Context, job: Job) = PendingIntent.getBroadcast(
        context, job.id.hashCode(),
        Intent(context, AlarmReceiver::class.java).putExtra("job", job.id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun schedule(context: Context, job: Job) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = intent(context, job)
        val at = job.schedule?.let { next(it) }
        if (at == null) { am.cancel(pi); return }
        if (am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), pi)
    }

    fun cancel(context: Context, job: Job) = context.getSystemService(AlarmManager::class.java).cancel(intent(context, job))

    fun rescheduleAll(context: Context) = context.app.repo.jobs.value.forEach { schedule(context, it) }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("job") ?: return
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<JobWorker>()
                .setInputData(workDataOf("job" to id))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
        )
        context.app.repo.job(id)?.let { Scheduler.schedule(context, it) }   // next occurrence
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Scheduler.rescheduleAll(context)
}

class JobWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext.app
        val job = app.repo.job(inputData.getString("job") ?: return Result.failure()) ?: return Result.failure()
        return try {
            app.runner.execute(app.runner.prepare(job))
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 2) return Result.retry()
            val failed = RunResult(job.id, job.name, System.currentTimeMillis(), 0, 0, emptyList(), "", job.model ?: app.repo.defaultModel, error = e.message ?: e.toString())
            app.repo.addRun(failed)
            Notifier.show(applicationContext, failed)
            Result.failure()
        }
    }
}
