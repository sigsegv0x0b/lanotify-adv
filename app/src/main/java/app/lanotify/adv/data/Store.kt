package app.lanotify.adv.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "lanotify_adv")

/** Persists devices, settings and the delivery log in Preferences DataStore (JSON-encoded). */
class LanotifyStore(context: Context) {

    private val dataStore = context.applicationContext.dataStore
    private val mutex = Mutex()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val devicesKey = stringPreferencesKey("devices_json")
    private val settingsKey = stringPreferencesKey("settings_json")
    private val logsKey = stringPreferencesKey("logs_json")

    val devicesFlow: Flow<List<StoredDevice>> = dataStore.data.map { prefs ->
        prefs[devicesKey]?.let { runCatching { json.decodeFromString(ListSerializer(StoredDevice.serializer()), it) }.getOrDefault(emptyList()) }
            ?: emptyList()
    }

    val settingsFlow: Flow<AppSettings> = dataStore.data.map { prefs ->
        prefs[settingsKey]?.let { runCatching { json.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }
            ?: AppSettings()
    }

    val logsFlow: Flow<List<LogEntry>> = dataStore.data.map { prefs ->
        prefs[logsKey]?.let { runCatching { json.decodeFromString(ListSerializer(LogEntry.serializer()), it) }.getOrDefault(emptyList()) }
            ?: emptyList()
    }

    suspend fun devices(): List<StoredDevice> = devicesFlow.first()
    suspend fun settings(): AppSettings = settingsFlow.first()
    suspend fun logs(): List<LogEntry> = logsFlow.first()

    suspend fun upsertDevice(device: StoredDevice) = editDevices { list ->
        val existingIndex = list.indexOfFirst { it.id == device.id }
        if (existingIndex >= 0) list.toMutableList().apply { set(existingIndex, device) }
        else list + device
    }

    suspend fun deleteDevice(id: String) = editDevices { list -> list.filterNot { it.id == id } }

    suspend fun setDeviceEnabled(id: String, enabled: Boolean) = editDevices { list ->
        list.map { if (it.id == id) it.copy(enabled = enabled) else it }
    }

    /** Replaces all settings and devices atomically (import/restore). */
    suspend fun replaceAll(settings: AppSettings, devices: List<StoredDevice>) {
        mutex.withLock {
            dataStore.edit { prefs ->
                prefs[settingsKey] = json.encodeToString(AppSettings.serializer(), settings)
                prefs[devicesKey] = json.encodeToString(ListSerializer(StoredDevice.serializer()), devices)
            }
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        mutex.withLock {
            dataStore.edit { prefs ->
                val current = prefs[settingsKey]
                    ?.let { runCatching { json.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }
                    ?: AppSettings()
                prefs[settingsKey] = json.encodeToString(AppSettings.serializer(), transform(current))
            }
        }
    }

    suspend fun addLog(entry: LogEntry) {
        mutex.withLock {
            dataStore.edit { prefs ->
                val current = prefs[logsKey]
                    ?.let { runCatching { json.decodeFromString(ListSerializer(LogEntry.serializer()), it) }.getOrDefault(emptyList()) }
                    ?: emptyList()
                val updated = (listOf(entry) + current).take(MAX_LOGS)
                prefs[logsKey] = json.encodeToString(ListSerializer(LogEntry.serializer()), updated)
            }
        }
    }

    suspend fun clearLogs() {
        mutex.withLock {
            dataStore.edit { it[logsKey] = json.encodeToString(ListSerializer(LogEntry.serializer()), emptyList()) }
        }
    }

    private suspend fun editDevices(transform: (List<StoredDevice>) -> List<StoredDevice>) {
        mutex.withLock {
            dataStore.edit { prefs ->
                val current = prefs[devicesKey]
                    ?.let { runCatching { json.decodeFromString(ListSerializer(StoredDevice.serializer()), it) }.getOrDefault(emptyList()) }
                    ?: emptyList()
                prefs[devicesKey] = json.encodeToString(ListSerializer(StoredDevice.serializer()), transform(current))
            }
        }
    }

    private companion object {
        const val MAX_LOGS = 100
    }
}
