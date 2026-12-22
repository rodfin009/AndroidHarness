package com.androidharness.app.tools

import com.androidharness.app.agent.PersistentAgent
import com.androidharness.app.agent.PersistentAgents
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Manages persistent agents: long-lived coding agents with identity, role, model
 * pinning, memory topic, work log, and the ability to spawn temporary subagents.
 * Intercepted by [AgentEngine] and never executed directly here.
 */
class PersistentAgentTools(
    private val runs: PersistentAgents,
    private val sessionId: String,
) : Tool {
    override val name = "persistent_agent"
    override val description =
        "Create, list, update, delete, and message persistent agents. Persistent agents " +
            "survive restarts, keep their own memory topic and work log, and can spawn temporary " +
            "subagents within their child budget. Use persistent_agent_message to send a task to " +
            "an agent and receive its final answer. Use subagent_status/subagent_wait to monitor " +
            "background delegates spawned by a persistent agent."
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

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult =
        ToolResult(false, "persistent_agent is handled by the engine and cannot be executed directly.")
}
