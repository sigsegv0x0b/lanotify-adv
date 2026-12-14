package app.lanotify.adv.state

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/** One phone notification currently mirrored (or being renotified) on the clocks. */
data class ActiveNotification(
    val key: String,
    val fingerprint: String,
    val sourceLabel: String,
    val sourcePackage: String,
    val preview: String,
    /** deviceId -> LaMetric notification id */
    val lametricIds: Map<String, String>,
    val createdAtMillis: Long,
    /** Renotify policy label for display, e.g. "Persist until cleared/read"; null = one-shot. */
    val renotifyLabel: String? = null,
)

/**
 * In-memory registry of active forwarded notifications and their renotify
 * jobs. Shared between the notification listener service (which writes) and
 * the State tab (which reads and can clear entries).
 */
class ActiveState {

    private val _items = MutableStateFlow<Map<String, ActiveNotification>>(emptyMap())
    val items: StateFlow<Map<String, ActiveNotification>> = _items.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()

    fun get(key: String): ActiveNotification? = _items.value[key]

    fun put(notification: ActiveNotification) {
        _items.update { it + (notification.key to notification) }
    }

    fun remove(key: String): ActiveNotification? {
        var removed: ActiveNotification? = null
        _items.update { map ->
            removed = map[key]
            map - key
        }
        return removed
    }

    fun removeAll(): List<ActiveNotification> {
        val all = _items.value.values.toList()
        _items.value = emptyMap()
        return all
    }

    fun clear() {
        _items.value = emptyMap()
    }

    fun setJob(key: String, job: Job) {
        jobs.remove(key)?.cancel()
        jobs[key] = job
        job.invokeOnCompletion { jobs.remove(key, job) }
    }

    /** Cancels the renotify loop for [key]; true if one was running. */
    fun cancelJob(key: String): Boolean = jobs.remove(key)?.also { it.cancel() } != null

    fun cancelAllJobs() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
    }
}
