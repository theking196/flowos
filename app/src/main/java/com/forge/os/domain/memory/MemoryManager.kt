package com.forge.os.domain.memory

import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

private const val MAX_CONTEXT_CHARS = 1500
private const val RECALL_HITS = 6

/**
 * Facade over all three memory tiers + the semantic index.
 *
 * Responsibilities:
 *  - store(): route writes to correct tier(s) and update the index
 *  - recall(): semantic + key search across all tiers
 *  - buildContext(): produce a compact memory block for the agent's system prompt
 *  - logEvent(): append to the daily JSONL tier
 */
@Singleton
class MemoryManager @Inject constructor(
    val daily: DailyMemory,
    val longterm: LongtermMemory,
    val skill: SkillMemory
) {
    private val index = MemoryIndex()
    private var indexBuilt = false

    init {
        rebuildIndex()
    }

    // ─── Write API ────────────────────────────────────────────────────────────

    /**
     * Store a fact in long-term memory and index it.
     * @param key   Unique identifier (e.g. "user_name", "preferred_language")
     * @param content  The fact/value to remember
     * @param tags  Optional grouping tags
     */
    fun store(key: String, content: String, tags: List<String> = emptyList()) {
        longterm.store(key, content, tags)
        index.add("lt:$key", "$key: $content", MemoryTier.LONGTERM, System.currentTimeMillis())
        indexBuilt = false
        Timber.d("MemoryManager: stored fact '$key'")
    }

    /**
     * Store a skill snippet in Tier 3.
     */
    fun storeSkill(name: String, description: String, code: String, tags: List<String> = emptyList()) {
        skill.store(name, description, code, tags)
        index.add("sk:$name", "$name $description", MemoryTier.SKILL, System.currentTimeMillis())
        indexBuilt = false
        Timber.d("MemoryManager: stored skill '$name'")
    }

    /**
     * Log a conversation event to today's daily JSONL.
     */
    fun logEvent(role: String, content: String, tags: List<String> = emptyList()) {
        daily.append(DailyEvent(role = role, content = content, tags = tags))
    }

    // ─── Recall API ──────────────────────────────────────────────────────────

    /**
     * Semantic recall across all tiers.
     * Returns [MemoryHit] list sorted by relevance score.
     */
    fun recall(query: String, k: Int = RECALL_HITS): List<MemoryHit> {
        if (!indexBuilt) {
            index.build()
            indexBuilt = true
        }
        val hits = index.query(query, k)
        return hits.mapNotNull { (doc, score) ->
            when {
                doc.id.startsWith("lt:") -> {
                    val key = doc.id.removePrefix("lt:")
                    val entry = longterm.recall(key) ?: return@mapNotNull null
                    MemoryHit(MemoryTier.LONGTERM, key, entry.content, score, entry.timestamp)
                }
                doc.id.startsWith("sk:") -> {
                    val name = doc.id.removePrefix("sk:")
                    val entry = skill.recall(name) ?: return@mapNotNull null
                    MemoryHit(MemoryTier.SKILL, name, "```python\n${entry.code}\n```", score, entry.lastUsed)
                }
                doc.id.startsWith("daily:") -> {
                    MemoryHit(MemoryTier.DAILY, doc.id, doc.text, score, doc.timestamp)
                }
                else -> null
            }
        }
    }

    /**
     * Direct key lookup in long-term memory.
     */
    fun recallByKey(key: String): FactEntry? = longterm.recall(key)

    // ─── Context Injection ───────────────────────────────────────────────────

    /**
     * Build a compact memory context block to prepend to the agent's system prompt.
     * Combines:
     *  1. Recent daily summary (last 2 days)
     *  2. Semantic recall against the current user message
     *  3. Top accessed facts
     */
    fun buildContext(userMessage: String): String {
        val sb = StringBuilder()

        // 1. Daily recent activity
        val recent = daily.readRecent(days = 2)
        if (recent.isNotEmpty()) {
            sb.appendLine("RECENT ACTIVITY (last 2 days):")
            recent.takeLast(8).forEach { event ->
                val roleLabel = when (event.role) {
                    "user" -> "User"
                    "assistant" -> "Forge"
                    "tool_call" -> "Tool"
                    else -> event.role
                }
                val snippet = event.content.take(120).let {
                    if (event.content.length > 120) "$it…" else it
                }
                sb.appendLine("  [$roleLabel] $snippet")
            }
            sb.appendLine()
        }

        // 2. Semantic recall
        val hits = recall(userMessage, k = 5)
        if (hits.isNotEmpty()) {
            sb.appendLine("RELEVANT MEMORIES:")
            hits.forEach { hit ->
                val tierLabel = when (hit.source) {
                    MemoryTier.LONGTERM -> "Fact"
                    MemoryTier.SKILL -> "Skill"
                    MemoryTier.DAILY -> "Log"
                }
                sb.appendLine("  [$tierLabel:${hit.key}] ${hit.content.take(200)}")
            }
            sb.appendLine()
        }

        // 3. Top facts (most accessed)
        val topFacts = longterm.getAll().values
            .sortedByDescending { it.accessCount }
            .take(4)
            .filter { !hits.any { h -> h.key == it.key } }  // avoid duplicates
        if (topFacts.isNotEmpty()) {
            sb.appendLine("PINNED FACTS:")
            topFacts.forEach { f ->
                sb.appendLine("  [${f.key}] ${f.content.take(150)}")
            }
            sb.appendLine()
        }

        val result = sb.toString().take(MAX_CONTEXT_CHARS)
        return if (result.isBlank()) "" else "MEMORY CONTEXT:\n$result"
    }

    // ─── Maintenance ─────────────────────────────────────────────────────────

    fun rebuildIndex() {
        index.clear()
        longterm.getAll().forEach { (key, entry) ->
            index.add("lt:$key", "$key: ${entry.content}", MemoryTier.LONGTERM, entry.timestamp)
        }
        skill.getAll().forEach { entry ->
            index.add("sk:${entry.name}", "${entry.name} ${entry.description}", MemoryTier.SKILL, entry.lastUsed)
        }
        daily.readRecent(days = 1).forEachIndexed { i, event ->
            index.add("daily:$i", event.content, MemoryTier.DAILY, event.timestamp)
        }
        index.build()
        indexBuilt = true
        Timber.d("MemoryManager: index rebuilt — ${longterm.getAll().size} facts, ${skill.getAll().size} skills")
    }

    fun fullSummary(): String = buildString {
        appendLine("📦 Memory Summary")
        appendLine(daily.todaySummary())
        appendLine(longterm.summary())
        appendLine(skill.summary())
    }
}
