package com.androidharness.app.agent

import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One line of an agent's work log: what was dispatched, how it ended. */
@Serializable
data class AgentWorklogEntry(
    /** Timestamp of the line, milliseconds since the epoch. */
    val ts: Long,
    /** The task description the agent was dispatched with (truncated). */
    val task: String,
    /** Outcome category, e.g. "completed", "failed", "stopped". */
    val status: String,
    /** Short result summary or failure reason (truncated). */
    val summary: String = "",
)

/**
 * Persistent agent registry. Application-owned, following [SubagentRuns]:
 * the whole list lives in one JSON file (default `persistent-agents.json`
 * under the app private files dir), is published through [agents] as a
 * [StateFlow], and every mutation is written atomically (`.next` file,
 * fsync, rename) so a crash mid-write can never leave a half-saved list.
 *
 * Loading happens once in the background right after construction; callers
 * that read through the registry before the first screen shows should
 * [awaitReady] first. A corrupt file is set aside as `<file>.corrupt` and
 * the registry starts empty instead of crash-looping the app.
 *
 * Each agent also keeps a per-agent work log: JSONL lines appended to
 * `persistent-agents/<id>/worklog.jsonl` next to the registry file, written
 * through [appendWorklog] and read back with [readWorklog]. Work logs are
 * kept when an agent is removed, so dispatch history survives renames and
 * re-creations under a new id.
 */
class PersistentAgents(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val values = MutableStateFlow<List<PersistentAgent>>(emptyList())

    /** Live view of the registry; emitted after every load, upsert, change or remove. */
    val agents: StateFlow<List<PersistentAgent>> = values.asStateFlow()

    private val ready = scope.async {
        mutex.withLock {
            val stored = if (file.exists())
                runCatching { json.decodeFromString<List<PersistentAgent>>(file.readText()) }.getOrNull()
                    ?.filter { it.id.isNotBlank() && it.name.isNotBlank() }
                    ?.distinctBy { it.id }
            else emptyList()
            if (stored == null) {
                // Corrupt file: set it aside and start empty rather than crash-loop.
                android.util.Log.w(TAG, "Saved persistent agents could not be read; starting empty.")
                runCatching { file.renameTo(File(file.path + ".corrupt")) }
            }
            values.value = stored ?: emptyList()
        }
    }

    /** Completes once the file has been read and [agents] is populated. */
    suspend fun awaitReady() { ready.await() }

    /** The agent with [id], or null. Call [awaitReady] first after startup. */
    fun forId(id: String): PersistentAgent? = values.value.firstOrNull { it.id == id }

    /** Creates the agent, or replaces the saved one with the same [PersistentAgent.id]. */
    suspend fun upsert(agent: PersistentAgent) {
        require(agent.id.isNotBlank()) { "Agents need an id." }
        require(agent.name.isNotBlank()) { "Agents need a name." }
        require(agent.maxChildren >= 0) { "Max children cannot be negative." }
        ready.await()
        withContext(Dispatchers.IO) { mutex.withLock {
            val existing = values.value.indexOfFirst { it.id == agent.id }
            val next = if (existing >= 0) values.value.toMutableList().also { it[existing] = agent }
                else values.value + agent
            save(next)
            values.value = next
        } }
    }

    /** Applies [transform] to the agent with [id] and persists the result. */
    suspend fun change(id: String, transform: (PersistentAgent) -> PersistentAgent) {
        ready.await()
        withContext(Dispatchers.IO) { mutex.withLock {
            check(values.value.any { it.id == id }) { "No persistent agent with this id." }
            val next = values.value.map { if (it.id == id) transform(it) else it }
            save(next)
            values.value = next
        } }
    }

    /** Marks [id] as active right now, so idle ordering in pickers stays honest. */
    suspend fun touch(id: String) = change(id) { it.copy(lastActiveAt = System.currentTimeMillis()) }

    /** Removes the agent with [id]; fails when no agent has it. */
    suspend fun remove(id: String) {
        ready.await()
        withContext(Dispatchers.IO) { mutex.withLock {
            check(values.value.any { it.id == id }) { "No persistent agent with this id." }
            val next = values.value.filterNot { it.id == id }
            save(next)
            values.value = next
        } }
    }

    /**
     * Appends one JSONL line `{ts, task, status, summary}` to the agent's work
     * log. The agent must exist; ids are sanitized before they reach the file
     * system, so a crafted id can never escape the work-log directory.
     */
    suspend fun appendWorklog(id: String, task: String, status: String, summary: String = "") {
        ready.await()
        check(forId(id) != null) { "No persistent agent with this id." }
        withContext(Dispatchers.IO) {
            val dir = worklogDir(id)
            dir.mkdirs()
            val line = json.encodeToString(AgentWorklogEntry.serializer(), AgentWorklogEntry(
                ts = System.currentTimeMillis(), task = task.take(2000),
                status = status.take(64), summary = summary.take(4000)))
            File(dir, "worklog.jsonl").appendText(line + "\n", Charsets.UTF_8)
        }
    }

    /**
     * The most recent work-log entries of an agent, oldest first within the
     * returned window (at most [limit] lines, clamped to 1..500). Missing or
     * unreadable logs simply yield fewer entries; a malformed line is skipped
     * instead of failing the read.
     */
    suspend fun readWorklog(id: String, limit: Int = 50): List<AgentWorklogEntry> =
        withContext(Dispatchers.IO) {
            val log = File(worklogDir(id), "worklog.jsonl")
            if (!log.exists()) return@withContext emptyList()
            log.readLines(Charsets.UTF_8).takeLast(limit.coerceIn(1, 500)).mapNotNull { line ->
                runCatching { json.decodeFromString(AgentWorklogEntry.serializer(), line) }.getOrNull()
            }
        }

    private fun save(snapshot: List<PersistentAgent> = values.value) {
        file.parentFile?.mkdirs()
        val next = File(file.path + ".next")
        FileOutputStream(next).use { stream ->
            stream.write(json.encodeToString(snapshot).toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        check(next.renameTo(file)) { "Could not save persistent agents." }
    }

    /**
     * Work-log directory of an agent, next to the registry file. The id is
     * sanitized like [MemoryTopics.sanitize] does for memory topics, so path
     * separators and traversal segments cannot survive into the file name.
     */
    private fun worklogDir(id: String): File {
        val safe = id.trim().lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "-").trim('-')
            .take(48).ifEmpty { "agent" }
        return File(file.absoluteFile.parentFile, "persistent-agents/$safe")
    }

    private companion object {
        const val TAG = "PersistentAgents"
    }
}
