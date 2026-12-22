package com.androidharness.app.llm

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

/** One provider's persisted daily request counter; [day] is the local epoch day the count belongs to. */
@Serializable
data class RateUsageDay(val day: Long, val requests: Int)

/** The on-disk shape of [RateUsageStore]: one entry per provider id. */
@Serializable
data class RateUsageFile(val providers: Map<String, RateUsageDay> = emptyMap())

/**
 * Request accounting for [RateLimitedProvider].
 *
 * The daily counter is persisted as JSON under the app private files dir (the
 * [file] the app hands in at startup), so restarting the process does not
 * reset the day's budget; it rolls over when the local calendar day changes.
 * The per-second and per-minute token buckets stay in memory only: they refill
 * within seconds and a restart losing them is harmless. With a null [file]
 * nothing is persisted and the store degrades to in-memory accounting.
 *
 * Thread-safe: daily counters are guarded by the store's monitor and the
 * burst windows by their own. Only provider ids and counts are stored or
 * logged; API key values never reach this class.
 */
class RateUsageStore(private val file: File? = null) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val windows = ConcurrentHashMap<String, Windows>()
    private val daily = ConcurrentHashMap<String, RateUsageDay>()
    private var loaded = false

    /** Requests already made today for [providerId]; 0 until the first request or after local midnight. */
    fun dailyRequests(providerId: String): Int = synchronized(this) {
        ensureLoaded()
        val entry = daily[providerId] ?: return@synchronized 0
        if (entry.day != LocalDate.now().toEpochDay()) return@synchronized 0
        entry.requests
    }

    /**
     * Counts one more request for [providerId] today, persists the counter and
     * returns the new total. Persistence is best effort: a failed write costs
     * durability across restarts only, never the request itself.
     */
    fun recordRequest(providerId: String): Int = synchronized(this) {
        ensureLoaded()
        val today = LocalDate.now().toEpochDay()
        val entry = daily[providerId]
        val next = RateUsageDay(today, if (entry != null && entry.day == today) entry.requests + 1 else 1)
        daily[providerId] = next
        save()
        next.requests
    }

    /**
     * Consumes one slot from the per-second and per-minute windows of
     * [providerId]. Returns 0 when the request may start immediately, else the
     * milliseconds to wait until its slot arrives. The slot is committed only
     * when it fits within [maxWaitMs]: a longer wait is reported without
     * consuming, so a rejected request never skews the ones behind it.
     * Recreating the windows after the budget was edited starts them full.
     */
    fun reserve(providerId: String, perSecond: Int, perMinute: Int, maxWaitMs: Long): Long {
        // The remapper never yields null, so checkNotNull only documents that.
        val perKey = checkNotNull(windows.compute(providerId) { _, existing ->
            if (existing == null || existing.perSecond != perSecond || existing.perMinute != perMinute) {
                Windows(perSecond, perMinute)
            } else existing
        })
        return synchronized(perKey) { perKey.reserve(maxWaitMs) }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val target = file ?: return
        if (!target.exists()) return
        runCatching { json.decodeFromString(RateUsageFile.serializer(), target.readText()) }
            .getOrNull()?.let { daily.putAll(it.providers) }
    }

    /** Atomic replace, the same write-then-rename pattern SubagentRuns uses for its progress file. */
    private fun save() {
        val target = file ?: return
        try {
            target.parentFile?.mkdirs()
            val next = File(target.path + ".next")
            FileOutputStream(next).use { stream ->
                stream.write(json.encodeToString(RateUsageFile.serializer(), RateUsageFile(daily.toMap())).toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            check(next.renameTo(target)) { "Could not save provider rate usage" }
        } catch (_: Exception) {
            // Best effort: a failed write costs durability across restarts only, never the request.
        }
    }

    /**
     * Two token buckets (per-second and per-minute) sharing one refill clock.
     * Tokens may go negative: a negative balance is a committed future request,
     * so a queued request keeps its slot while the caller is still waiting.
     * Mutations happen only under the instance monitor held by [reserve].
     */
    private class Windows(perSecond: Int, perMinute: Int) {
        val perSecond: Int = perSecond.coerceAtLeast(1)
        val perMinute: Int = perMinute.coerceAtLeast(1)
        private var tokensSecond = this.perSecond.toDouble()
        private var tokensMinute = this.perMinute.toDouble()
        private var lastRefillNanos = System.nanoTime()

        fun reserve(maxWaitMs: Long): Long {
            val now = System.nanoTime()
            val elapsed = (now - lastRefillNanos).coerceAtLeast(0L)
            lastRefillNanos = now
            tokensSecond = Math.min(perSecond.toDouble(), tokensSecond + elapsed * perSecond / 1_000_000_000.0)
            tokensMinute = Math.min(perMinute.toDouble(), tokensMinute + elapsed * perMinute / 60_000_000_000.0)
            val waitSecond = if (tokensSecond >= 1.0) 0.0 else (1.0 - tokensSecond) * 1_000_000_000.0 / perSecond
            val waitMinute = if (tokensMinute >= 1.0) 0.0 else (1.0 - tokensMinute) * 60_000_000_000.0 / perMinute
            val waitMs = Math.ceil(Math.max(waitSecond, waitMinute) / 1_000_000.0).toLong()
            if (waitMs > maxWaitMs) return waitMs
            tokensSecond -= 1.0
            tokensMinute -= 1.0
            return waitMs
        }
    }
}
