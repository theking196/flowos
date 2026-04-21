package com.forge.os.domain.agents

import com.forge.os.data.api.ApiMessage
import com.forge.os.domain.agent.AgentEvent
import com.forge.os.domain.agent.ReActAgent
import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.memory.MemoryManager
import com.forge.os.domain.notifications.AgentNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Spawns and supervises sub-agents that run on the same ReActAgent infrastructure.
 *
 * Re-entrancy guard: tracks the active depth via a coroutine-thread-local map
 * (keyed by agent id) so that delegate_task inside a sub-agent can be rejected
 * unless config.delegationRules.allowRecursiveDelegation is true.
 *
 * ReActAgent is injected via Provider to break the circular dependency
 * ToolRegistry → DelegationManager → ReActAgent → ToolRegistry.
 */
@Singleton
class DelegationManager @Inject constructor(
    private val repository: SubAgentRepository,
    private val configRepository: ConfigRepository,
    private val memoryManager: MemoryManager,
    private val reActAgentProvider: Provider<ReActAgent>,
    private val agentNotifier: AgentNotifier
) {
    private val supervisorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** id → running coroutine (so we can cancel it). */
    private val activeJobs = ConcurrentHashMap<String, Job>()

    /** Re-entrancy depth tracker per spawn root. */
    @Volatile private var currentDepth: Int = 0

    // ─── Spawn API ───────────────────────────────────────────────────────────

    /**
     * Spawn a sub-agent and immediately await its completion.
     * Suspends until the sub-agent terminates (success, failure, timeout, cancel).
     */
    suspend fun spawnAndAwait(
        goal: String,
        context: String = "",
        parentId: String? = null,
        tags: List<String> = emptyList()
    ): DelegationOutcome {
        val rules = configRepository.get().delegationRules
        if (currentDepth >= 1 && !rules.allowRecursiveDelegation) {
            val rejected = SubAgent(
                id = "agent_rejected_${System.currentTimeMillis()}",
                goal = goal, context = context, parentId = parentId,
                status = SubAgentStatus.FAILED,
                error = "Recursive delegation disabled (depth=$currentDepth)",
                depth = currentDepth + 1, tags = tags
            )
            repository.save(rejected)
            return DelegationOutcome(rejected, "", success = false)
        }

        val active = repository.listActive().size
        if (active >= rules.maxSubAgents) {
            val rejected = SubAgent(
                id = "agent_quota_${System.currentTimeMillis()}",
                goal = goal, context = context, parentId = parentId,
                status = SubAgentStatus.FAILED,
                error = "Sub-agent quota reached (${rules.maxSubAgents})",
                depth = currentDepth + 1, tags = tags
            )
            repository.save(rejected)
            return DelegationOutcome(rejected, "", success = false)
        }

        val agent = SubAgent(
            id = "agent_${UUID.randomUUID().toString().take(8)}",
            parentId = parentId,
            goal = goal,
            context = context,
            depth = currentDepth + 1,
            tags = tags
        )
        repository.save(agent)
        agentNotifier.notifyAgentStarted(agent.id, agent.goal)
        Timber.i("DelegationManager: spawned ${agent.id} (depth=${agent.depth}) — $goal")

        val outcome = runAgent(agent, rules.subAgentTimeout)
        agentNotifier.notifyAgentFinished(
            agentId = outcome.agent.id,
            success = outcome.success,
            summary = outcome.agent.result?.take(180) ?: outcome.agent.error.orEmpty(),
            durationMs = outcome.agent.durationMs
        )
        return outcome
    }

    /**
     * Spawn N sub-agents (one per goal) and aggregate using the chosen strategy.
     */
    suspend fun spawnBatch(
        goals: List<String>,
        strategy: AggregationStrategy = AggregationStrategy.SEQUENTIAL,
        sharedContext: String = "",
        parentId: String? = null
    ): List<DelegationOutcome> {
        if (goals.isEmpty()) return emptyList()
        val rules = configRepository.get().delegationRules
        if (goals.size > rules.maxSubAgents) {
            return listOf(DelegationOutcome(
                SubAgent(
                    id = "batch_rejected_${System.currentTimeMillis()}",
                    goal = goals.joinToString(" | ").take(120),
                    status = SubAgentStatus.FAILED,
                    error = "Batch size ${goals.size} exceeds maxSubAgents=${rules.maxSubAgents}"
                ), "", false
            ))
        }

        return when (strategy) {
            AggregationStrategy.SEQUENTIAL ->
                goals.map { spawnAndAwait(it, sharedContext, parentId) }

            AggregationStrategy.PARALLEL, AggregationStrategy.BEST_OF -> {
                withContext(Dispatchers.IO) {
                    goals.map { goal ->
                        async { spawnAndAwait(goal, sharedContext, parentId) }
                    }.awaitAll()
                }.let { results ->
                    if (strategy == AggregationStrategy.BEST_OF) {
                        results.sortedByDescending { (it.agent.result ?: "").length }
                    } else results
                }
            }
        }
    }

    // ─── Inspection / control ────────────────────────────────────────────────

    fun listAll(): List<SubAgent> = repository.listAll()
    fun listActive(): List<SubAgent> = repository.listActive()
    fun get(id: String): SubAgent? = repository.load(id)
    fun transcript(id: String): String = repository.loadTranscript(id)

    fun cancel(id: String): Boolean {
        val job = activeJobs[id] ?: return false
        job.cancel()
        repository.load(id)?.let {
            repository.save(it.copy(
                status = SubAgentStatus.CANCELLED,
                finishedAt = System.currentTimeMillis(),
                error = "cancelled by user"
            ))
        }
        activeJobs.remove(id)
        return true
    }

    fun summary(): String {
        val all = listAll()
        val active = all.count { !it.isTerminal }
        val succeeded = all.count { it.status == SubAgentStatus.COMPLETED }
        val failed = all.count { it.status == SubAgentStatus.FAILED }
        return "🤖 Sub-agents: ${all.size} total ($active active, $succeeded ✓, $failed ✗)"
    }

    // ─── Internals ───────────────────────────────────────────────────────────

    private suspend fun runAgent(agent: SubAgent, timeoutSeconds: Int): DelegationOutcome {
        var record = agent.copy(status = SubAgentStatus.RUNNING, startedAt = System.currentTimeMillis())
        repository.save(record)

        val transcriptBuf = StringBuilder()
        var finalResult: String? = null
        var toolCalls = 0
        var lastError: String? = null

        // Compose the user message for the sub-agent
        val userMessage = if (record.context.isBlank()) record.goal
        else "${record.goal}\n\n--- context from delegator ---\n${record.context}"

        val jobScope = SupervisorJob()
        currentDepth++
        try {
            val outcome = withTimeoutOrNull(timeoutSeconds * 1000L) {
                supervisorScope.launch(jobScope) {
                    try {
                        reActAgentProvider.get().run(userMessage, history = emptyList<ApiMessage>()).collect { ev ->
                            when (ev) {
                                is AgentEvent.Thinking   -> { /* streamed; skip to keep transcript readable */ }
                                is AgentEvent.ToolCall   -> {
                                    toolCalls++
                                    transcriptBuf.appendLine("→ tool ${ev.name}(${ev.args.take(160)})")
                                    repository.appendTranscript(record.id, "→ tool ${ev.name}")
                                }
                                is AgentEvent.ToolResult -> {
                                    transcriptBuf.appendLine("← ${ev.name}: ${ev.result.take(200)}")
                                    repository.appendTranscript(record.id, "← ${ev.name}")
                                }
                                is AgentEvent.Response   -> {
                                    finalResult = ev.text
                                    transcriptBuf.appendLine("✓ ${ev.text.take(200)}")
                                    repository.appendTranscript(record.id, "✓ response (${ev.text.length} chars)")
                                }
                                is AgentEvent.Error      -> {
                                    lastError = ev.message
                                    transcriptBuf.appendLine("✗ error: ${ev.message}")
                                    repository.appendTranscript(record.id, "✗ ${ev.message}")
                                }
                                is AgentEvent.Done       -> { /* loop exit */ }
                            }
                        }
                    } catch (e: Exception) {
                        lastError = e.message ?: e::class.java.simpleName
                    }
                }.also { activeJobs[record.id] = it }.join()
                true
            }

            val now = System.currentTimeMillis()
            record = if (outcome == null) {
                record.copy(
                    status = SubAgentStatus.TIMED_OUT,
                    finishedAt = now,
                    toolCallCount = toolCalls,
                    error = "timeout after ${timeoutSeconds}s"
                )
            } else if (lastError != null && finalResult == null) {
                record.copy(
                    status = SubAgentStatus.FAILED,
                    finishedAt = now,
                    toolCallCount = toolCalls,
                    error = lastError,
                    result = transcriptBuf.toString().take(2000)
                )
            } else {
                record.copy(
                    status = SubAgentStatus.COMPLETED,
                    finishedAt = now,
                    toolCallCount = toolCalls,
                    result = finalResult ?: transcriptBuf.toString().take(2000)
                )
            }
        } finally {
            currentDepth--
            activeJobs.remove(record.id)
        }

        repository.save(record)
        try {
            memoryManager.logEvent(
                role = "delegation",
                content = "Sub-agent ${record.id} ${record.status} — '${record.goal.take(80)}' (${record.toolCallCount} tools)",
                tags = listOf("agent", record.id) + record.tags
            )
        } catch (_: Exception) {}

        return DelegationOutcome(
            agent = record,
            transcript = transcriptBuf.toString(),
            success = record.status == SubAgentStatus.COMPLETED
        )
    }
}
