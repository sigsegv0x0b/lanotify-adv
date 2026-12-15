package app.lanotify.lametric

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Minimal logging hook. Implementations must never receive or log tokens (they won't). */
fun interface LaMetricLogger {
    fun log(message: String)
}

/**
 * Client for a LaMetric device's local v2 API.
 *
 * Quirks handled here (observed on this firmware, contrary to public docs):
 *  - Auth is sent as a cookie, `Cookie: authorization=<hex-key>:` — a
 *    `Bearer` header is rejected even with a valid key.
 *  - Deleting the whole notifications collection returns 403; only single
 *    ids can be deleted, exposed via [dismissNotification].
 *
 * All functions throw [LaMetricException] subtypes on failure. The configured
 * OkHttp clients may be injected for tests.
 */
class LaMetricClient(
    private val httpsClient: OkHttpClient = Transports.httpsTls12TrustAll,
    private val httpClient: OkHttpClient = Transports.http,
    private val logger: LaMetricLogger? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        // Omit nulls entirely ("icon":null on icon-less frames is rejected with
        // HTTP 400 by this firmware; absent keys are the documented form).
        explicitNulls = false
    }

    /** Sends a notification; returns the LaMetric notification id. */
    suspend fun sendNotification(
        device: DeviceConfig,
        notification: NotificationRequest,
    ): String = withContext(Dispatchers.IO) {
        val body = json.encodeToString(NotificationRequest.serializer(), notification)
        val request = authorizedRequest(device, path = "/api/v2/device/notifications")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        val responseBody = execute(device, request)
        val id = runCatching {
            json.parseToJsonElement(responseBody).jsonObject["success"]
                ?.jsonObject?.get("id")?.jsonPrimitive?.content
        }.getOrNull()
        id ?: throw LaMetricException.Parse("no notification id in response: $responseBody")
    }

    /** Dismisses one previously sent notification by id. */
    suspend fun dismissNotification(device: DeviceConfig, id: String) {
        withContext(Dispatchers.IO) {
            val request = authorizedRequest(device, path = "/api/v2/device/notifications/$id")
                .delete()
                .build()
            execute(device, request)
        }
    }

    /** Fetches basic device info (name/model/os) — handy for a "test connection" action. */
    suspend fun deviceInfo(device: DeviceConfig): DeviceInfo = withContext(Dispatchers.IO) {
        val request = authorizedRequest(device, path = "/api/v2/device").get().build()
        val body = execute(device, request)
        runCatching { json.decodeFromString(DeviceInfo.serializer(), body) }
            .getOrElse { throw LaMetricException.Parse("cannot parse device info: $body", it) }
    }

    /**
     * Updates display brightness (2..100) and/or brightness mode ("auto" or
     * "manual") via `PUT /api/v2/device/display`.
     *
     * Note: in "auto" mode the ambient sensor can keep the actual LED output
     * below the stored brightness value, so a visible full-brightness flash
     * needs `brightnessMode = "manual"` during the flash.
     */
    suspend fun setDisplay(
        device: DeviceConfig,
        brightness: Int? = null,
        brightnessMode: String? = null,
    ) {
        withContext(Dispatchers.IO) {
            val body = json.encodeToString(
                DisplayUpdate.serializer(),
                DisplayUpdate(brightness = brightness, brightnessMode = brightnessMode),
            )
            val request = authorizedRequest(device, path = "/api/v2/device/display")
                .put(body.toRequestBody("application/json".toMediaType()))
                .build()
            execute(device, request)
        }
    }

    /**
     * Blinks the clock display [count] times: dim to [dimPercent], then
     * full [brightPercent] (manual mode so auto-brightness cannot swallow the
     * flash), holding each level for [stepMillis]. The device's original
     * brightness and mode are restored afterwards even on failure.
     */
    suspend fun blinkDisplay(
        device: DeviceConfig,
        count: Int,
        dimPercent: Int = 2,
        brightPercent: Int = 100,
        stepMillis: Long = 500L,
    ) {
        if (count <= 0) return
        val original = runCatching { deviceInfo(device).display }.getOrNull()
        try {
            repeat(count) {
                setDisplay(device, brightness = dimPercent, brightnessMode = "manual")
                if (stepMillis > 0) delay(stepMillis)
                setDisplay(device, brightness = brightPercent, brightnessMode = "manual")
                if (stepMillis > 0) delay(stepMillis)
            }
        } finally {
            // Restore must run even when the coroutine was cancelled, and gets
            // one retry so a transient LAN error doesn't leave the clock in
            // manual/dim state.
            val restoreBrightness = original?.brightness ?: brightPercent
            val restoreMode = original?.brightnessMode ?: "auto"
            withContext(NonCancellable) {
                for (attempt in 0..1) {
                    val restored = runCatching {
                        setDisplay(device, brightness = restoreBrightness, brightnessMode = restoreMode)
                    }.isSuccess
                    if (restored) break
                    if (attempt == 0) delay(250)
                }
            }
        }
    }

    private fun authorizedRequest(device: DeviceConfig, path: String): Request.Builder =
        Request.Builder()
            .url(device.baseUrl + path)
            .header("Cookie", "authorization=${device.token}:")

    private fun execute(device: DeviceConfig, request: okhttp3.Request): String {
        val client = if (device.transport == Transport.HTTPS_TLS12_TRUST_ALL) httpsClient else httpClient
        logger?.log("request ${request.method} ${request.url.host}:${request.url.port} ${request.url.encodedPath}")
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    when {
                        body.contains("Only notifications with priority 'critical'", ignoreCase = true) ->
                            throw LaMetricException.CriticalOnly(body.ifBlank { "critical only" })
                        response.code == 401 || response.code == 403 ->
                            throw LaMetricException.AuthRequired("HTTP ${response.code}: $body")
                        else -> throw LaMetricException.HttpError(response.code, body)
                    }
                }
                return body
            }
        } catch (e: LaMetricException) {
            throw e
        } catch (e: IOException) {
            throw LaMetricException.Unreachable("${device.host}:${device.port} unreachable: ${e.message}", e)
        }
    }
}
