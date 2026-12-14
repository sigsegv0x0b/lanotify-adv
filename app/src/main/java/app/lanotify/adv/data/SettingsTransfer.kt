package app.lanotify.adv.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.UUID

/**
 * JSON backup/restore of all settings (app settings + devices).
 *
 * Exported device tokens are **plaintext** in the file by design (a backup
 * must be restorable on another phone whose Keystore key differs) — which is
 * why the UI warns loudly before exporting. On import they are immediately
 * re-encrypted with this device's Android Keystore key and never persisted
 * in plain form. Delivery history is not part of the backup.
 */
@Serializable
data class ExportedSettingsFile(
    val format: String,
    val version: Int,
    val exportedAt: String? = null,
    val settings: AppSettings,
    val devices: List<ExportedDevice> = emptyList(),
)

@Serializable
data class ExportedDevice(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val host: String,
    val port: Int = 4343,
    val transport: String = "HTTPS_TLS12_TRUST_ALL",
    /** Plaintext API token in the export file only; blank if unknown/not exported. */
    val token: String = "",
    val ssids: List<String> = emptyList(),
    val enabled: Boolean = true,
)

object SettingsTransfer {

    const val FORMAT = "lanotify-adv-settings"
    const val CURRENT_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    /** Builds the export JSON. [devicesWithPlainTokens] pairs each device with its decrypted token. */
    fun exportJson(
        settings: AppSettings,
        devicesWithPlainTokens: List<Pair<StoredDevice, String>>,
        exportedAtMillis: Long,
    ): String {
        val file = ExportedSettingsFile(
            format = FORMAT,
            version = CURRENT_VERSION,
            exportedAt = Instant.ofEpochMilli(exportedAtMillis).toString(),
            settings = settings,
            devices = devicesWithPlainTokens.map { (device, plainToken) ->
                ExportedDevice(
                    id = device.id,
                    name = device.name,
                    host = device.host,
                    port = device.port,
                    transport = device.transport,
                    token = plainToken,
                    ssids = device.ssids,
                    enabled = device.enabled,
                )
            },
        )
        return json.encodeToString(file)
    }

    /** Parses and validates an exported file. Throws [IllegalArgumentException] with a readable message. */
    fun parse(jsonText: String): ExportedSettingsFile {
        val parsed = try {
            json.decodeFromString<ExportedSettingsFile>(jsonText)
        } catch (e: Exception) {
            throw IllegalArgumentException("Not a LANotify Adv settings file (${e.message})", e)
        }
        require(parsed.format == FORMAT) { "Unsupported file format: '${parsed.format}'" }
        require(parsed.version in 1..CURRENT_VERSION) {
            "Unsupported settings version ${parsed.version} (this app understands up to $CURRENT_VERSION)"
        }
        return parsed
    }

    /**
     * Converts imported devices to stored form, encrypting tokens via
     * [encrypt] (blank tokens stay empty — the user re-enters them in the
     * device editor). Sanitizes ports/transports/SSIDs and de-duplicates ids.
     */
    fun toStoredDevices(
        file: ExportedSettingsFile,
        encrypt: (String) -> String,
    ): List<StoredDevice> {
        val seenIds = mutableSetOf<String>()
        return file.devices.mapNotNull { exported ->
            val host = exported.host.trim()
            if (host.isBlank()) return@mapNotNull null
            val baseId = exported.id.trim().ifBlank { UUID.randomUUID().toString() }
            val id = if (seenIds.add(baseId)) baseId else UUID.randomUUID().toString()
            val plainToken = exported.token.trim()
            StoredDevice(
                id = id,
                name = exported.name.trim().ifBlank { host },
                host = host,
                port = exported.port.coerceIn(1, 65_535),
                transport = if (
                    runCatching { app.lanotify.lametric.Transport.valueOf(exported.transport) }.isSuccess
                ) {
                    exported.transport
                } else {
                    app.lanotify.lametric.Transport.HTTPS_TLS12_TRUST_ALL.name
                },
                tokenEncrypted = if (plainToken.isBlank()) "" else encrypt(plainToken),
                ssids = exported.ssids.map { it.trim() }.filter { it.isNotBlank() }.distinct(),
                enabled = exported.enabled,
            )
        }
    }
}
