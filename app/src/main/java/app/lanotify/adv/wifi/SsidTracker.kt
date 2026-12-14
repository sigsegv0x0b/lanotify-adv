package app.lanotify.adv.wifi

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import app.lanotify.adv.domain.Routing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Tracks the currently connected Wi-Fi SSID.
 *
 * Registers a single network callback (idempotent) and caches the normalized
 * SSID in [currentSsid]. Reading a real SSID on Android 10+ requires location
 * permission (or NEARBY_WIFI_DEVICES); without it the value stays null and
 * routing forwards nowhere.
 */
class SsidTracker(private val appContext: Context) {

    private val _currentSsid = MutableStateFlow<String?>(null)
    val currentSsid: StateFlow<String?> = _currentSsid.asStateFlow()

    @Volatile
    private var registered = false

    private val callback by lazy { createCallback() }

    /**
     * On API 31+ the callback must be created with
     * [ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO] or the
     * SSID/BSSID in the delivered [WifiInfo] stay redacted (`<unknown ssid>`),
     * local-emulator or not. Requires ACCESS_FINE_LOCATION to be granted.
     */
    private fun createCallback(): ConnectivityManager.NetworkCallback {
        fun onCaps(capabilities: NetworkCapabilities) {
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                _currentSsid.value = ssidFromCapabilities(capabilities)
                    ?: ssidFromWifiManager(appContext)
                    ?: _currentSsid.value
            }
        }

        fun onLostCb() {
            // Another network may still be Wi-Fi; re-query rather than blindly clearing.
            _currentSsid.value = queryCurrentSsid(appContext)
        }

        fun onAvailCb() {
            _currentSsid.value = queryCurrentSsid(appContext) ?: _currentSsid.value
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            object : ConnectivityManager.NetworkCallback(
                ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO,
            ) {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                    onCaps(capabilities)
                override fun onLost(network: Network) = onLostCb()
                override fun onAvailable(network: Network) = onAvailCb()
            }
        } else {
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                    onCaps(capabilities)
                override fun onLost(network: Network) = onLostCb()
                override fun onAvailable(network: Network) = onAvailCb()
            }
        }
    }

    fun ensureRegistered() {
        if (registered) return
        registered = true
        refresh()
        try {
            val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            manager.registerNetworkCallback(request, callback)
        } catch (_: Exception) {
            registered = false
        }
    }

    fun refresh() {
        queryCurrentSsid(appContext)?.let { _currentSsid.value = it }
    }

    companion object {
        fun queryCurrentSsid(context: Context): String? {
            return try {
                val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                val network = manager.activeNetwork ?: return null
                val capabilities = manager.getNetworkCapabilities(network) ?: return null
                if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
                ssidFromCapabilities(capabilities) ?: ssidFromWifiManager(context)
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Fallback via [WifiManager]: capabilities sometimes carry a redacted
         * `<unknown ssid>` (notably on the emulator). Connection info, then
         * the scan result flagged as the current network, usually have it.
         */
        @Suppress("DEPRECATION")
        private fun ssidFromWifiManager(context: Context): String? {
            val fineGranted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
            val nearbyGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.NEARBY_WIFI_DEVICES,
                ) == PackageManager.PERMISSION_GRANTED
            if (!fineGranted && !nearbyGranted) return null
            return try {
                val wifiManager = context.applicationContext
                    .getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
                @Suppress("DEPRECATION")
                val connection = wifiManager.connectionInfo
                Routing.normalizeSsid(connection?.ssid)?.let { return it }
                if (fineGranted) {
                    @Suppress("DEPRECATION")
                    val configured = wifiManager.configuredNetworks.firstOrNull { it.networkId == connection?.networkId }
                    Routing.normalizeSsid(configured?.SSID)?.let { return it }
                    @Suppress("DEPRECATION")
                    val scanned = wifiManager.scanResults.firstOrNull {
                        connection?.bssid != null &&
                            it.BSSID.equals(connection.bssid, ignoreCase = true) &&
                            Routing.normalizeSsid(it.SSID) != null
                    }
                    Routing.normalizeSsid(scanned?.SSID)?.let { return it }
                }
                null
            } catch (_: Exception) {
                null
            }
        }

        private fun ssidFromCapabilities(capabilities: NetworkCapabilities): String? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
            val info = capabilities.transportInfo as? WifiInfo ?: return null
            @Suppress("DEPRECATION")
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) info.ssid else info.ssid
            return Routing.normalizeSsid(raw)
        }
    }
}
