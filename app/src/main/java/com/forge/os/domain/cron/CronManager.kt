package com.forge.os.domain.cron

import com.forge.os.data.sandbox.SandboxManager
import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.memory.MemoryManager
import com.forge.os.domain.notifications.NotificationHelper
import timber.log.Timber
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * High-level cron façade used by tools, the UI, and the worker.
 *
 * - addJob / listJobs / removeJob / toggleJob — CRUD
 * - runDueJobs — invoked by CronExecutionWorker (or manually for tests)
 */
@Singleton
class CronManager @Inject constructor(
    private val repository: CronRepository,
    private val sandboxManager: SandboxManager,
    private val configRepository: ConfigRepository,
    private val memoryManager: MemoryManager,
    private val notificationHelper: NotificationHelper
) {

    // ─── CRUD ────────────────────────────────────────────────────────────────

    /**
     * Add a new cron job with a free-text schedule expression
     * (e.g. "every 15 minutes", "daily at 09:00").
     */
    fun addJob(
        name: String,
        taskType: TaskType,
        payload: String,
        scheduleText: String,
        notifyOnComplete: Boolean = true,
        tags: List<String> = emptyList()
    ): Result<CronJob> {
        val limits = configRepository.get().cronSettings
        if (repository.all().size >= limits.maxJobs) {
            return Result.failure(IllegalStateException("Cron quota reached (${limits.maxJobs} jobs)"))
        }
        val schedule = CronScheduler.parse(scheduleText)
            ?: return Result.failure(IllegalArgumentException("Could not parse schedule: '$scheduleText'"))

        val now = System.currentTimeMillis()
        val job = CronJob(
            id = "cron_${UUID.randomUUID().toString().take(8)}",
            name = name,
            taskType = taskType,
            payload = payload,
            schedule = schedule,
            nextRunAt = CronScheduler.nextRun(schedule, lastRun = null, now = now),
            tags = tags,
            notifyOnComplete = notifyOnComplete
        )
        repository.add(job)
        Timber.i("CronManager: added job ${job.id} '$name' — next run at ${java.util.Date(job.nextRunAt)}")
        return Result.success(job)
    }

    fun listJobs(): List<CronJob> = repository.all().sortedBy { it.nextRunAt }

    fun getJob(id: String): CronJob? = repository.byId(id)

    fun removeJob(id: String): Boolean {
        val ok = repository.remove(id)
        Timber.i("CronManager: removed job $id (existed=$ok)")
        return ok
    }

    fun toggleJob(id: String, enabled: Boolean): Boolean = repository.setEnabled(id, enabled)

    fun recentHistory(limit: Int = 20) = repository.recentHistory(limit = limit)

    // ─── Execution ───────────────────────────────────────────────────────────

    /**
     * Execute every job that is due right now.
     * Called by [com.forge.os.data.workers.CronExecutionWorker].
     */
    suspend fun runDueJobs(): List<CronExecution> {
        val due = repository.dueJobs()
        if (due.isEmpty()) return emptyList()
        Timber.i("CronManager: ${due.size} job(s) due")
        return due.map { runJob(it) }
    }

    /**
     * Execute a single job immediately, regardless of its schedule. Returns the
     * execution record. The job is rescheduled (or removed if one-shot).
     */
    suspend fun runJob(job: CronJob): CronExecution {
        val started = System.currentTimeMillis()
        var success = false
        var output = ""
        var error: String? = null

        try {
            val result: Result<String> = when (job.taskType) {
                TaskType.PYTHON -> sandboxManager.executePython(job.payload)
                TaskType.SHELL  -> sandboxManager.executeShell(job.payload)
                TaskType.PROMPT -> Result.success(
                    "(prompt jobs require an active agent session — payload stored: ${job.payload.take(120)})"
                )
            }
            output = result.getOrElse { throw it }
            success = true
        } catch (e: Exception) {
            Timber.e(e, "Cron job ${job.id} failed")
            error = e.message ?: e::class.java.simpleName
            output = "Error: $error"
        }

        val finished = System.currentTimeMillis()
        val execution = CronExecution(
            jobId = job.id, jobName = job.name,
            startedAt = started, finishedAt = finished,
            success = success, output = output.take(4000), error = error
        )
        repository.recordExecution(execution)

        // Reschedule or remove
        if (job.schedule.oneShotAt != null) {
            repository.remove(job.id)
        } else {
            val next = CronScheduler.nextRun(job.schedule, lastRun = finished, now = finished)
            repository.update(job.copy(
                lastRunAt = finished,
                nextRunAt = next,
                runCount = job.runCount + 1,
                failureCount = job.failureCount + if (success) 0 else 1
            ))
        }

        // Side effects: memory log + notification
        try {
            memoryManager.logEvent(
                role = "cron",
                content = "Job '${job.name}' ${if (success) "✓" else "✗"} in ${execution.durationMs}ms",
                tags = listOf("cron", job.id) + job.tags
            )
        } catch (_: Exception) {}

        if (job.notifyOnComplete && configRepository.get().cronSettings.notifyOnFailure || success) {
            notificationHelper.notifyJobComplete(job, execution)
        }

        return execution
    }

    fun summary(): String {
        val all = repository.all()
        val enabled = all.count { it.enabled }
        val dueSoon = all.count { it.enabled && it.nextRunAt - System.currentTimeMillis() < 3_600_000L }
        return "⏰ Cron: ${all.size} jobs ($enabled enabled, $dueSoon due within 1h)"
    }
}
