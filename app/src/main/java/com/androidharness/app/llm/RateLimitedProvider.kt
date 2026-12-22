package com.androidharness.app.llm

import com.androidharness.app.core.ChatMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.LocalTime

/**
 * Client-side rate limiting for one provider connection.
 *
 * Wraps any [LlmProvider] and gates each request against the connection's
 * [RateBudget]: per-second and per-minute token buckets plus a daily counter
 * from [RateUsageStore], which persists across restarts. A key's
 * [ProviderApiKey.requestsPerDay] overrides the pool's daily budget; the
 * rotated key arrives as [apiKey], so this wrapper belongs between the key
 * rotation and the raw transport. A connection without a budget, or one whose
 * controls cannot be read, passes straight through with no buckets, counters
 * or delays.
 *
 * When the short-window budget is exhausted the request waits if the next slot
 * arrives within [MAX_WAIT_MS], else it fails with a retryable 429 without
 * calling the delegate. Daily exhaustion is a terminal failure for the day.
 * Usage is counted only when the delegate call is actually made; every other
 * [StreamEvent] passes through unchanged.
 */
class RateLimitedProvider(
    private val delegate: LlmProvider,
    private val poolFor: suspend (ProviderConfig) -> ProviderKeyPool?,
    private val usage: RateUsageStore,
) : LlmProvider {
    override fun streamChat(config: ProviderConfig, apiKey: String, systemPrompt: String, messages: List<ChatMessage>,
        tools: List<ToolSchema>, options: RequestOptions): Flow<StreamEvent> = flow {
        val pool = poolFor(config)
        // Master switch: when off, the pool behaves exactly like before the limiter existed.
        if (pool != null && !pool.rateLimitingEnabled) {
            delegate.streamChat(config, apiKey, systemPrompt, messages, tools, options).collect { emit(it) }
            return@flow
        }
        val budget = pool?.rateBudget
        if (pool == null || budget == null) {
            delegate.streamChat(config, apiKey, systemPrompt, messages, tools, options).collect { emit(it) }
            return@flow
        }
        // The daily cap of the key about to be used, which the rotation picked for this request.
        val dailyCap = pool.keys.firstOrNull { it.value == apiKey && it.requestsPerDay != null }?.requestsPerDay ?: budget.perDay
        if (usage.dailyRequests(config.id) >= dailyCap) {
            emit(StreamEvent.Failure("Daily request budget for ${config.name} is exhausted — $dailyCap requests per day. It resets at local midnight.",
                retryable = false, retryAfterSeconds = (86_400 - LocalTime.now().toSecondOfDay()).toLong()))
            return@flow
        }
        val waitMs = usage.reserve(config.id, budget.perSecond, budget.perMinute, MAX_WAIT_MS)
        if (waitMs > MAX_WAIT_MS) {
            emit(StreamEvent.Failure("Rate budget for ${config.name} exhausted — retry later", code = 429, retryable = true))
            return@flow
        }
        if (waitMs > 0) delay(waitMs)
        // Counted here and not at reserve time: a request that never reaches the delegate must not spend the daily budget.
        usage.recordRequest(config.id)
        delegate.streamChat(config, apiKey, systemPrompt, messages, tools, options).collect { emit(it) }
    }

    companion object {
        /** The longest wait a request tolerates in silence before failing with a retryable 429. */
        const val MAX_WAIT_MS = 30_000L

        @Volatile var pools: suspend (ProviderConfig) -> ProviderKeyPool? = { null }

        /** Replaced at startup with the file-backed store; the default keeps bursts and the daily count in memory only. */
        @Volatile var usage: RateUsageStore = RateUsageStore()

        fun wrap(config: ProviderConfig, provider: LlmProvider): LlmProvider =
            if (!ProviderHeaders.editable(config)) provider
            else RateLimitedProvider(provider, { pools(it) }, usage)
    }
}
