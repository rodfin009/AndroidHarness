package com.androidharness.app.agent

import kotlinx.serialization.Serializable

/**
 * One persistent agent: a named, saved identity the orchestrator dispatches
 * tasks to across restarts. Unlike a temporary subagent (see [SubagentRun]),
 * a persistent agent outlives any single task: its role, model pinning and
 * memory topic stay configured until they are edited or the agent is removed.
 * The registry that stores them is [PersistentAgents].
 */
@Serializable
data class PersistentAgent(
    /**
     * Stable unique identifier (identity half 1 of 2). Also the key of the
     * agent's work-log directory; never reused after deletion.
     */
    val id: String,
    /**
     * Human-readable display name (identity half 2 of 2), shown in lists and
     * used when the agent reports results back to the caller.
     */
    val name: String,
    /**
     * Permanent role instructions. Appended to the system prompt of every run
     * dispatched to this agent, so its persona and standing rules survive
     * restarts and never have to be repeated in the task prompt.
     */
    val role: String,
    /**
     * Pinned provider connection: the id of a saved [com.androidharness.app.llm.ProviderConfig].
     * Null inherits whatever connection the dispatching session uses.
     */
    val providerId: String? = null,
    /**
     * Model override applied on top of [providerId]; null lets the provider
     * run its own default model. Resolved like a task model override, against
     * the provider's catalog, so an unknown id is refused instead of guessed.
     */
    val model: String? = null,
    /** Disabled agents stay configured but are skipped by dispatch until re-enabled. */
    val enabled: Boolean = true,
    /**
     * Nesting permission for temporary children: when true, runs dispatched to
     * this agent may spawn temporary subagents (the task tool) for parallel
     * work. Children are still bound by [maxChildren] and die with the run.
     */
    val allowSubagents: Boolean = true,
    /** Hard cap on concurrent temporary children of one run of this agent. */
    val maxChildren: Int = 4,
    /**
     * Topic of this agent's long-term memory: the `.harness/memory/<topic>.md`
     * notes file it reads and writes (see [MemoryTopics]). Null keeps the
     * agent's notes in the default memory scope instead of a topic file.
     */
    val memoryTopic: String? = null,
    /** Creation timestamp, milliseconds since the epoch. */
    val createdAt: Long,
    /** Timestamp of the agent's most recent dispatched run, milliseconds since the epoch. */
    val lastActiveAt: Long,
)
