package com.androidharness.app.llm

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One saved model of the persistent model pool: a named reference to a model
 * on a saved provider connection. The pool itself stores no credentials and no
 * endpoints; [resolveEntry] plus the wired [PoolStore.providers] list turn an
 * entry back into a live [ProviderConfig] at dispatch time.
 */
@Serializable
data class PoolEntry(
    /** Stable unique identifier of this pool entry; also its key for update/remove. */
    val id: String,
    /** Id of the saved provider connection this entry points at. */
    val providerId: String,
    /** Model id as reported by that provider's catalog. */
    val modelId: String,
    /** Optional display name for pickers and logs; blank falls back to [modelId]. */
    val label: String = "",
)

/**
 * Persistent model pool registry. Entries live in one JSON file under the app
 * private files dir (see [FILE_NAME]) and are published through [entries] as a
 * [StateFlow], so screens and tools observe the pool without polling.
 *
 * Wiring style follows [RotatingKeyProvider.pools]: the app container assigns
 * [providers] once at startup (`poolStore.providers = { ... }`), and every
 * [liveConfig] call reads the current list, so connection edits apply to the
 * very next resolution without a restart. Call [load] once during startup
 * (mutators load lazily themselves); a corrupt file is set aside as
 * `<file>.corrupt` and the pool starts empty instead of crashing the app.
 *
 * Persistence is atomic: writes go to `<file>.next`, are fsynced, then renamed
 * over the target, so a crash mid-write can never leave a half-written pool.
 */
class PoolStore(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private val values = MutableStateFlow<List<PoolEntry>>(emptyList())

    /** Live view of the pool; emitted after every load, append, update or remove. */
    val entries: StateFlow<List<PoolEntry>> = values.asStateFlow()

    /**
     * Settable providers-list hook, wired by the app container the same way
     * [RotatingKeyProvider.pools] is: a plain getter returning the currently
     * saved [ProviderConfig] list. Defaults to empty so an unwired store
     * resolves nothing instead of throwing.
     */
    @Volatile var providers: () -> List<ProviderConfig> = { emptyList() }

    /** Reads the persisted pool once; later calls are no-ops. */
    suspend fun load() = withContext(Dispatchers.IO) { mutex.withLock { loadLocked() } }

    /**
     * Replaces the whole pool (bulk edit or import) and persists it. [snapshot]
     * defaults to the current live pool, resolved only after the file has been
     * loaded, so an early save can never wipe a pool that was not read yet.
     */
    suspend fun save(snapshot: List<PoolEntry>? = null) =
        withContext(Dispatchers.IO) { mutex.withLock {
            loadLocked()
            val target = snapshot ?: values.value
            target.forEach { require(it.id.isNotBlank()) { "Pool entries need an id." } }
            saveLocked(target)
            values.value = target
        } }

    /** Adds a new entry; fails when its id is already taken. */
    suspend fun append(entry: PoolEntry) = withContext(Dispatchers.IO) { mutex.withLock {
        loadLocked()
        require(entry.id.isNotBlank()) { "Pool entries need an id." }
        check(values.value.none { it.id == entry.id }) { "A pool entry with this id already exists." }
        val next = values.value + entry
        saveLocked(next)
        values.value = next
    } }

    /** Deletes the entry with [id]; fails when no entry has it. */
    suspend fun remove(id: String) = withContext(Dispatchers.IO) { mutex.withLock {
        loadLocked()
        check(values.value.any { it.id == id }) { "No pool entry with this id." }
        val next = values.value.filterNot { it.id == id }
        saveLocked(next)
        values.value = next
    } }

    /** Applies [transform] to the entry with [id] and persists the result. */
    suspend fun update(id: String, transform: (PoolEntry) -> PoolEntry) =
        withContext(Dispatchers.IO) { mutex.withLock {
            loadLocked()
            check(values.value.any { it.id == id }) { "No pool entry with this id." }
            val next = values.value.map { if (it.id == id) transform(it) else it }
            saveLocked(next)
            values.value = next
        } }

    /**
     * Resolver hook: the pool entry pointing at [modelId] on [providerId], or
     * null when the pool holds none. Exact match on both ids; the first
     * matching entry wins when duplicates were imported by hand.
     */
    fun resolveEntry(providerId: String, modelId: String): PoolEntry? =
        values.value.firstOrNull { it.providerId == providerId && it.modelId == modelId }

    /**
     * Turns [entry] into a live [ProviderConfig] through the wired
     * [providers] list: the saved connection of the entry's provider with
     * [PoolEntry.modelId] applied as its model. Null when that provider is no
     * longer saved, so callers can report a stale pool entry instead of
     * dispatching against a deleted connection.
     */
    fun liveConfig(entry: PoolEntry): ProviderConfig? =
        providers().firstOrNull { it.id == entry.providerId }?.copy(model = entry.modelId)

    private fun loadLocked() {
        if (loaded) return
        loaded = true
        if (!file.exists()) return
        val stored = runCatching { json.decodeFromString<List<PoolEntry>>(file.readText()) }.getOrNull()
            ?.filter { it.id.isNotBlank() && it.providerId.isNotBlank() && it.modelId.isNotBlank() }
            ?.distinctBy { it.id }
        if (stored == null) {
            // Corrupt file: set it aside and start empty rather than crash-loop.
            Log.w(TAG, "Saved model pool could not be read; starting with an empty pool.")
            runCatching { file.renameTo(File(file.path + ".corrupt")) }
            values.value = emptyList()
        } else values.value = stored
    }

    private fun saveLocked(snapshot: List<PoolEntry>) {
        file.parentFile?.mkdirs()
        val next = File(file.path + ".next")
        FileOutputStream(next).use { stream ->
            stream.write(json.encodeToString(snapshot).toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
        check(next.renameTo(file)) { "Could not save the model pool." }
    }

    @Volatile private var loaded = false

    companion object {
        /** Default file name under the app private files dir. */
        const val FILE_NAME = "model-pool.json"
        private const val TAG = "PoolStore"
    }
}

/**
 * ModelPool is a façade over [PoolStore] that provides a simplified interface
 * for managing a pool of models from multiple providers. It exposes the pool
 * entries as a [StateFlow] and delegates persistence operations to [PoolStore].
 */
class ModelPool(private val store: PoolStore) {

    /** Live view of the pool entries. */
    val entries: StateFlow<List<PoolEntry>> = store.entries

    /** Loads the pool from disk if not already loaded. */
    suspend fun load() = store.load()

    /** Adds a new entry to the pool. */
    suspend fun append(entry: PoolEntry) = store.append(entry)

    /** Removes an entry by id. */
    suspend fun remove(id: String) = store.remove(id)

    /** Updates an entry by id. */
    suspend fun update(id: String, transform: (PoolEntry) -> PoolEntry) = store.update(id, transform)

    /** Finds an entry by provider and model id. */
    fun resolveEntry(providerId: String, modelId: String): PoolEntry? = store.resolveEntry(providerId, modelId)

    /** Gets a live [ProviderConfig] for an entry. */
    fun liveConfig(entry: PoolEntry): ProviderConfig? = store.liveConfig(entry)

    companion object {
        /** Default file name under the app private files dir. */
        const val FILE_NAME = "model-pool.json"
    }
}
