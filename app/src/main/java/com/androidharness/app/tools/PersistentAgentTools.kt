package com.androidharness.app.tools

import com.androidharness.app.agent.PersistentAgent
import com.androidharness.app.agent.PersistentAgents
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Manages persistent agents: long-lived coding agents with identity, role, model
 * pinning, memory topic, work log, and the ability to spawn temporary subagents.
 * Executed directly by the engine (not intercepted).
 */
class PersistentAgentTools(
    private val runs: PersistentAgents,
) : Tool {
    override val name = "persistent_agent"
    override val description =
        "Create, list, update, delete, message, and inspect persistent agents. Persistent agents " +
            "survive restarts, keep their own memory topic and work log, and can spawn temporary " +
            "subagents within their child budget. Use message to send a task to an agent. Use " +
            "subagent_status/subagent_wait to monitor background delegates spawned by an agent."
    override val parametersSchema = Schema.obj(
        mapOf(
            "action" to Schema.string(
                "create | update | list | delete | message | status | worklog",
            ),
            "id" to Schema.string("Persistent agent id (required for update/delete/message/status/worklog)."),
            "name" to Schema.string("Human-readable display name (for create/update)."),
            "role" to Schema.string("Permanent role instructions appended to the system prompt on every run (for create/update)."),
            "providerId" to Schema.string("Provider id to pin the model to (optional; null = inherit leader model)."),
            "model" to Schema.string("Model id override (optional; null = inherit leader model)."),
            "enabled" to Schema.boolean("Whether the agent is active (default true)."),
            "allowSubagents" to Schema.boolean("Whether this agent may spawn temporary subagents (default true)."),
            "maxChildren" to Schema.integer("Max temporary subagents this agent may spawn (default 4)."),
            "memoryTopic" to Schema.string("Memory topic id for durable cross-restart memory (optional)."),
            "prompt" to Schema.string("Task prompt to send to the agent (for message action)."),
        ),
        required = listOf("action"),
    )
    override val isReadOnly = false

    private fun String.toBool(): Boolean = lowercase() == "true"

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
        val action = args["action"]?.let { it as JsonPrimitive }?.content
            ?: return ToolResult(false, "persistent_agent requires an action: create|update|list|delete|message|status|worklog")
        val id = args["id"]?.let { it as JsonPrimitive }?.content
        val name = args["name"]?.let { it as JsonPrimitive }?.content
        val role = args["role"]?.let { it as JsonPrimitive }?.content
        val providerId = args["providerId"]?.let { it as JsonPrimitive }?.content?.takeIf { it.isNotBlank() }
        val model = args["model"]?.let { it as JsonPrimitive }?.content?.takeIf { it.isNotBlank() }
        val enabled = args["enabled"]?.let { it as JsonPrimitive }?.content?.let { it.lowercase() == "true" }
        val allowSubagents = args["allowSubagents"]?.let { it as JsonPrimitive }?.content?.let { it.lowercase() == "true" }
        val maxChildren = args["maxChildren"]?.let { it as JsonPrimitive }?.content?.toIntOrNull()
        val memoryTopic = args["memoryTopic"]?.let { it as JsonPrimitive }?.content?.takeIf { it.isNotBlank() }
        val prompt = args["prompt"]?.let { it as JsonPrimitive }?.content

        return when (action) {
            "list" -> {
                val list = runs.agents.value
                ToolResult(true, list.joinToString("\n") { a ->
                    "${a.name} [${a.id}] model=${a.model ?: "inherit"} subagents=${a.allowSubagents} maxChildren=${a.maxChildren} enabled=${a.enabled}"
                }.ifBlank { "No persistent agents yet." })
            }
            "create" -> {
                if (name.isNullOrBlank() || role.isNullOrBlank()) return ToolResult(false, "persistent_agent create requires name and role.")
                val agent = PersistentAgent(
                    id = java.util.UUID.randomUUID().toString(),
                    name = name,
                    role = role,
                    providerId = providerId,
                    model = model,
                    enabled = enabled ?: true,
                    allowSubagents = allowSubagents ?: true,
                    maxChildren = maxChildren ?: 4,
                    memoryTopic = memoryTopic,
                    createdAt = System.currentTimeMillis(),
                    lastActiveAt = System.currentTimeMillis(),
                )
                runCatching { runs.upsert(agent) }.getOrElse { e ->
                    return ToolResult(false, "Failed to create persistent agent: ${e.message ?: e}")
                }
                ToolResult(true, "Created persistent agent ${agent.name} [${agent.id}].")
            }
            "update" -> {
                if (id.isNullOrBlank()) return ToolResult(false, "persistent_agent update requires id.")
                val existing = runs.forId(id) ?: return ToolResult(false, "No persistent agent with id $id.")
                val updated = existing.copy(
                    name = name.takeIf { it.isNotBlank() } ?: existing.name,
                    role = role.takeIf { it.isNotBlank() } ?: existing.role,
                    providerId = providerId ?: existing.providerId,
                    model = model ?: existing.model,
                    enabled = enabled ?: existing.enabled,
                    allowSubagents = allowSubagents ?: existing.allowSubagents,
                    maxChildren = maxChildren ?: existing.maxChildren,
                    memoryTopic = memoryTopic ?: existing.memoryTopic,
                )
                runCatching { runs.upsert(updated) }.getOrElse { e ->
                    return ToolResult(false, "Failed to update persistent agent: ${e.message ?: e}")
                }
                ToolResult(true, "Updated persistent agent ${updated.name} [${updated.id}].")
            }
            "delete" -> {
                if (id.isNullOrBlank()) return ToolResult(false, "persistent_agent delete requires id.")
                runCatching { runs.remove(id) }.getOrElse { e ->
                    return ToolResult(false, "Failed to delete persistent agent: ${e.message ?: e}")
                }
                ToolResult(true, "Deleted persistent agent $id.")
            }
            "status" -> {
                if (id.isNullOrBlank()) return ToolResult(false, "persistent_agent status requires id.")
                val a = runs.forId(id) ?: return ToolResult(false, "No persistent agent with id $id.")
                ToolResult(true, buildString {
                    appendLine("${a.name} [${a.id}]")
                    appendLine("Role: ${a.role.take(80)}")
                    appendLine("Model: ${a.model ?: "inherit leader"}")
                    appendLine("Provider: ${a.providerId ?: "default"}")
                    appendLine("Enabled: ${a.enabled}")
                    appendLine("Subagents: ${a.allowSubagents} (max ${a.maxChildren})")
                    appendLine("Last active: ${(System.currentTimeMillis() - a.lastActiveAt) / 60_000}m ago")
                })
            }
            "worklog" -> {
                if (id.isNullOrBlank()) return ToolResult(false, "persistent_agent worklog requires id.")
                val log = runs.readWorklog(id, limit = 20)
                ToolResult(true, log.joinToString("\n") { "[$it.ts] ${it.status}: ${it.task.take(100)}" }.ifBlank { "No work log entries." })
            }
            "message" -> {
                if (id.isNullOrBlank() || prompt.isNullOrBlank()) return ToolResult(false, "persistent_agent message requires id and prompt.")
                ToolResult(false, "Persistent agent message dispatch is not yet implemented in this build. Use status/worklog to inspect agents.")
            }
            else -> ToolResult(false, "Unknown persistent_agent action: $action. Use create|update|list|delete|message|status|worklog.")
        }
    }
}
