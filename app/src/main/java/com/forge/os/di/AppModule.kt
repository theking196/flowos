package com.forge.os.di

import android.content.Context
import androidx.work.WorkManager
import com.chaquo.python.Python
import com.forge.os.data.api.AiApiManager
import com.forge.os.data.sandbox.PythonRunner
import com.forge.os.data.sandbox.SandboxManager
import com.forge.os.data.sandbox.SecurityPolicy
import com.forge.os.data.sandbox.ShellExecutor
import com.forge.os.domain.agent.ReActAgent
import com.forge.os.domain.agent.ToolRegistry
import com.forge.os.domain.agents.DelegationManager
import com.forge.os.domain.agents.SubAgentRepository
import com.forge.os.domain.config.ConfigMutationEngine
import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.cron.CronManager
import com.forge.os.domain.cron.CronRepository
import com.forge.os.domain.heartbeat.AlertManager
import com.forge.os.domain.heartbeat.HeartbeatMonitor
import com.forge.os.domain.memory.DailyMemory
import com.forge.os.domain.memory.LongtermMemory
import com.forge.os.domain.memory.MemoryManager
import com.forge.os.domain.memory.SkillMemory
import com.forge.os.domain.notifications.AgentNotifier
import com.forge.os.domain.notifications.NotificationHelper
import com.forge.os.domain.plugins.BuiltInPlugins
import com.forge.os.domain.plugins.PluginManager
import com.forge.os.domain.plugins.PluginRepository
import com.forge.os.domain.plugins.PluginValidator
import com.forge.os.domain.security.PermissionManager
import com.forge.os.domain.security.SecureKeyStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    // Phase 0 — Sandbox
    @Provides @Singleton fun providePythonInstance(): Python = Python.getInstance()
    @Provides @Singleton fun provideSecurityPolicy(): SecurityPolicy = SecurityPolicy()
    @Provides @Singleton fun provideShellExecutor(): ShellExecutor = ShellExecutor()
    @Provides @Singleton fun providePythonRunner(p: Python): PythonRunner = PythonRunner(p)
    @Provides @Singleton fun provideSandboxManager(
        @ApplicationContext ctx: Context, sp: SecurityPolicy, se: ShellExecutor, pr: PythonRunner
    ): SandboxManager = SandboxManager(ctx, sp, se, pr)

    // Phase 1 — Kernel
    @Provides @Singleton fun provideConfigRepository(@ApplicationContext ctx: Context) = ConfigRepository(ctx)
    @Provides @Singleton fun providePermissionManager(r: ConfigRepository) = PermissionManager(r)
    @Provides @Singleton fun provideAlertManager() = AlertManager()
    @Provides @Singleton fun provideHeartbeatMonitor(
        @ApplicationContext ctx: Context, r: ConfigRepository, a: AlertManager
    ) = HeartbeatMonitor(ctx, r, a)
    @Provides @Singleton fun provideConfigMutationEngine(r: ConfigRepository) = ConfigMutationEngine(r)
    @Provides @Singleton fun provideWorkManager(@ApplicationContext ctx: Context): WorkManager =
        WorkManager.getInstance(ctx)

    // Phase 2 — API + Agent
    @Provides @Singleton fun provideSecureKeyStore(@ApplicationContext ctx: Context) = SecureKeyStore(ctx)
    @Provides @Singleton fun provideAiApiManager(
        ks: SecureKeyStore, cr: ConfigRepository
    ) = AiApiManager(ks, cr)

    // Phase 3 — Memory
    @Provides @Singleton fun provideDailyMemory(@ApplicationContext ctx: Context) = DailyMemory(ctx)
    @Provides @Singleton fun provideLongtermMemory(@ApplicationContext ctx: Context) = LongtermMemory(ctx)
    @Provides @Singleton fun provideSkillMemory(@ApplicationContext ctx: Context) = SkillMemory(ctx)
    @Provides @Singleton fun provideMemoryManager(
        daily: DailyMemory, longterm: LongtermMemory, skill: SkillMemory
    ) = MemoryManager(daily, longterm, skill)

    // Phase 4 — Cron + Notifications
    @Provides @Singleton fun provideNotificationHelper(@ApplicationContext ctx: Context) =
        NotificationHelper(ctx)
    @Provides @Singleton fun provideCronRepository(@ApplicationContext ctx: Context) =
        CronRepository(ctx)
    @Provides @Singleton fun provideCronManager(
        repo: CronRepository, sm: SandboxManager, cr: ConfigRepository,
        mm: MemoryManager, nh: NotificationHelper
    ) = CronManager(repo, sm, cr, mm, nh)

    // Phase 5 — Plugins
    @Provides @Singleton fun providePluginRepository(@ApplicationContext ctx: Context) =
        PluginRepository(ctx)
    @Provides @Singleton fun providePluginValidator(cr: ConfigRepository) =
        PluginValidator(cr)
    @Provides @Singleton fun providePluginManager(
        repo: PluginRepository, v: PluginValidator, sm: SandboxManager,
        cr: ConfigRepository, mm: MemoryManager
    ) = PluginManager(repo, v, sm, cr, mm)
    @Provides @Singleton fun provideBuiltInPlugins(pm: PluginManager) = BuiltInPlugins(pm)

    // Phase 6 — Sub-Agent Delegation
    @Provides @Singleton fun provideSubAgentRepository(@ApplicationContext ctx: Context) =
        SubAgentRepository(ctx)
    @Provides @Singleton fun provideAgentNotifier(@ApplicationContext ctx: Context) =
        AgentNotifier(ctx)
    @Provides @Singleton fun provideDelegationManager(
        repo: SubAgentRepository, cr: ConfigRepository, mm: MemoryManager,
        agentProvider: javax.inject.Provider<ReActAgent>, notifier: AgentNotifier
    ) = DelegationManager(repo, cr, mm, agentProvider, notifier)

    @Provides @Singleton fun provideToolRegistry(
        sm: SandboxManager, cr: ConfigRepository, cm: ConfigMutationEngine,
        pm: PermissionManager, hm: HeartbeatMonitor, mm: MemoryManager,
        cron: CronManager, plugins: PluginManager, delegation: DelegationManager
    ) = ToolRegistry(sm, cr, cm, pm, hm, mm, cron, plugins, delegation)

    @Provides @Singleton fun provideReActAgent(
        api: AiApiManager, tr: ToolRegistry, cr: ConfigRepository, mm: MemoryManager
    ) = ReActAgent(api, tr, cr, mm)
}
