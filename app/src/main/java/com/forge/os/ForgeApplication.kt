package com.forge.os

import android.app.Application
import androidx.work.WorkManager
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.forge.os.data.workers.CronExecutionWorker
import com.forge.os.data.workers.HeartbeatWorker
import com.forge.os.data.workers.MemoryCompressionWorker
import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.heartbeat.HeartbeatMonitor
import com.forge.os.domain.memory.MemoryManager
import com.forge.os.domain.plugins.BuiltInPlugins
import dagger.hilt.android.HiltAndroidApp
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class ForgeApplication : Application() {

    @Inject lateinit var configRepository: ConfigRepository
    @Inject lateinit var heartbeatMonitor: HeartbeatMonitor
    @Inject lateinit var workManager: WorkManager
    @Inject lateinit var memoryManager: MemoryManager
    @Inject lateinit var builtInPlugins: BuiltInPlugins

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) Timber.plant(Timber.DebugTree())
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        initWorkspaceDirs()
        heartbeatMonitor.start()
        HeartbeatWorker.schedule(workManager, intervalMinutes = 15)
        MemoryCompressionWorker.schedule(workManager)
        CronExecutionWorker.schedule(workManager)
        memoryManager.rebuildIndex()
        builtInPlugins.seedIfMissing()
        val identity = configRepository.get().agentIdentity
        Timber.i("Forge OS Kernel initialized — Agent: ${identity.name} — Memory + Cron + Plugins online")
    }

    private fun initWorkspaceDirs() {
        val base = filesDir.resolve("workspace")
        listOf(
            "memory/daily", "memory/longterm", "memory/skills", "memory/embeddings",
            "cron/queue", "cron/history",
            "plugins/core", "plugins/user",
            "heartbeat/metrics", "heartbeat/alerts",
            "projects", "system/versions", "agents"
        ).forEach { base.resolve(it).mkdirs() }
    }

    override fun onTerminate() {
        super.onTerminate()
        heartbeatMonitor.stop()
        memoryManager.longterm.persist()
    }
}
