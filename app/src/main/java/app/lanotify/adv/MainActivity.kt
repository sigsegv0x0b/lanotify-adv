package app.lanotify.adv

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.lanotify.adv.battery.BatteryExemption
import app.lanotify.adv.data.AppRenotifyConfig
import app.lanotify.adv.data.AppSettings
import app.lanotify.adv.data.ExportedSettingsFile
import app.lanotify.adv.data.SettingsTransfer
import app.lanotify.adv.icons.AppIconArt
import app.lanotify.adv.state.ActiveNotification
import app.lanotify.adv.data.LogEntry
import app.lanotify.adv.data.PriorityMode
import app.lanotify.adv.data.RenotifyMode
import app.lanotify.adv.data.StoredDevice
import app.lanotify.adv.domain.Routing
import app.lanotify.adv.ui.AppPixelIconPreview
import app.lanotify.adv.ui.LaMetricIconPreview
import app.lanotify.lametric.Transport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF0B6E4F))) {
                LanotifyRoot()
            }
        }
    }
}

private sealed interface Screen {
    data object Home : Screen
    data object Devices : Screen
    data object Apps : Screen
    data object Active : Screen
    data object Settings : Screen
    data class DeviceEdit(val deviceId: String?) : Screen
    data class AppDetail(val app: InstalledApp) : Screen
}

@Composable
private fun LanotifyRoot() {
    val context = LocalContext.current
    val app = context.applicationContext as LanotifyApp
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val devices by app.store.devicesFlow.collectAsState(initial = emptyList())
    val settings by app.store.settingsFlow.collectAsState(initial = AppSettings())
    val logs by app.store.logsFlow.collectAsState(initial = emptyList())
    val currentSsid by app.ssidTracker.currentSsid.collectAsState()
    val activeMap by app.activeState.items.collectAsState(initial = emptyMap())
    val activeList = activeMap.values.sortedByDescending { it.createdAtMillis }
    val deviceNames = devices.associate { it.id to it.name }

    var screen by remember { mutableStateOf<Screen>(Screen.Home) }

    // Hoisted so returning from an app detail screen restores filter/search/scroll.
    var appsFilter by remember { mutableStateOf(AppFilter.ALL) }
    var appsQuery by remember { mutableStateOf("") }
    val appsListState = rememberLazyListState()

    var refreshTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationAccess = remember(refreshTick) { isNotificationAccessEnabled(context) }
    val locationGranted = remember(refreshTick) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }
    val batteryIgnoring = remember(refreshTick) { BatteryExemption.isIgnoringBatteryOptimizations(context) }

    LaunchedEffect(Unit) {
        app.ssidTracker.ensureRegistered()
        app.ssidTracker.refresh()
    }

    fun showMessage(message: String) {
        scope.launch { snackbar.showSnackbar(message) }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        refreshTick++
        app.ssidTracker.refresh()
        showMessage(
            if (granted) "Location permission granted — SSID detection enabled"
            else "Location permission denied — SSID detection unavailable",
        )
    }

    fun openNotificationAccessSettings() {
        try {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: Exception) {
            showMessage("Could not open notification access settings: ${e.message}")
        }
    }

    fun requestBatteryExemption() {
        if (BatteryExemption.requestExemption(context)) {
            showMessage("Choose \"Unrestricted\" / \"Allow\" in the battery dialog")
        } else {
            showMessage("Could not open battery settings on this device")
        }
    }

    fun testDevice(device: StoredDevice) {
        scope.launch {
            val outcome = app.deviceSender.sendTest(device, settings)
            val details = buildString {
                outcome.priority?.let { append(it.name.lowercase()) }
                outcome.cycles?.let {
                    if (isNotEmpty()) append(" · ")
                    append("cycles=").append(it)
                }
                outcome.sound?.let {
                    if (isNotEmpty()) append(" · ")
                    append("sound=").append(it.id)
                }
                if (isNotEmpty()) append(" · ")
                append("LANotify Adv test notification")
            }
            val message = if (outcome.success) {
                "Test sent to ${device.name} (id=${outcome.lametricId}) — $details"
            } else {
                "Test to ${device.name} failed: ${outcome.errorMessage} — $details"
            }
            app.store.addLog(LogEntry(System.currentTimeMillis(), outcome.success, message))
            showMessage(message)
        }
    }

    /** Sends a sample notification for one app using the currently selected icon/blink/device values. */
    fun sendAppTest(
        appInfo: InstalledApp,
        iconText: String,
        blinkCount: Int,
        deviceSelection: List<String>?,
    ) {
        scope.launch {
            val currentSettings = app.store.settings()
            val allDevices = app.store.devices()
            app.ssidTracker.refresh()
            val appDevicesMap = if (deviceSelection != null) {
                currentSettings.appDevices + (appInfo.packageName to deviceSelection)
            } else {
                currentSettings.appDevices - appInfo.packageName
            }
            val targets = Routing.targetDevices(
                devices = allDevices,
                packageName = appInfo.packageName,
                appDevices = appDevicesMap,
                rawSsid = app.ssidTracker.currentSsid.value,
                ignoreSsidRouting = currentSettings.ignoreSsidRouting,
            )
            if (targets.isEmpty()) {
                showMessage("No eligible device for this app (check device selection and current Wi-Fi)")
                return@launch
            }
            val choice = iconText.trim().ifBlank { null } ?: currentSettings.defaultIcon
            val icon = if (Routing.isAppIconChoice(choice)) {
                currentSettings.appIconArt[appInfo.packageName]?.takeIf { it.isNotBlank() }
                    ?: AppIconArt.generate(context.applicationContext, appInfo.packageName)?.also { generated ->
                        app.store.updateSettings { s ->
                            s.copy(appIconArt = s.appIconArt + (appInfo.packageName to generated))
                        }
                    }
                    ?: ""
            } else {
                choice
            }
            val frames = Routing.buildFrames(
                appLabel = appInfo.label,
                title = "Test notification",
                text = "This is how ${appInfo.label} alerts will look",
                includeAppName = currentSettings.includeAppName,
                icon = icon,
            )
            val preview = Routing.framesPreview(frames)
            var anySuccess = false
            for (device in targets) {
                val outcome = app.deviceSender.sendFrames(device, frames, currentSettings)
                val details = buildString {
                    outcome.priority?.let { append(it.name.lowercase()) }
                    outcome.cycles?.let {
                        if (isNotEmpty()) append(" · ")
                        append("cycles=").append(it)
                    }
                    if (blinkCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append("blink=").append(blinkCount)
                    }
                    outcome.sound?.let {
                        if (isNotEmpty()) append(" · ")
                        append("sound=").append(it.id)
                    }
                    if (isNotEmpty()) append(" · ")
                    append(preview)
                }
                val message = if (outcome.success) {
                    "Test sent to ${device.name} (id=${outcome.lametricId}) — " +
                        "${appInfo.label} (${appInfo.packageName}) — $details"
                } else {
                    "Test to ${device.name} failed — ${appInfo.label} (${appInfo.packageName}): " +
                        "${outcome.errorMessage} — $details"
                }
                app.store.addLog(LogEntry(System.currentTimeMillis(), outcome.success, message))
                if (outcome.success) {
                    anySuccess = true
                    if (blinkCount > 0) {
                        scope.launch { app.deviceSender.blink(device, blinkCount) }
                    }
                }
            }
            showMessage(if (anySuccess) "Test sent for ${appInfo.label}" else "Test failed")
        }
    }

    /** Clears the given active notifications from the clocks and stops their loops. */
    suspend fun clearActiveItems(items: List<ActiveNotification>) {
        if (items.isEmpty()) return
        val devicesById = app.store.devices().associateBy { it.id }
        var cleared = 0
        var failed = 0
        for (item in items) {
            app.activeState.cancelJob(item.key)
            app.activeState.remove(item.key)
            for ((deviceId, lametricId) in item.lametricIds) {
                val device = devicesById[deviceId]
                if (device == null) {
                    failed++
                    app.store.addLog(
                        LogEntry(
                            System.currentTimeMillis(),
                            false,
                            "Failed to clear (id=$lametricId) — device missing — " +
                                "${item.sourceLabel} (${item.sourcePackage}) · ${item.preview}",
                        ),
                    )
                    continue
                }
                val ok = app.deviceSender.dismiss(device, lametricId)
                if (ok) cleared++ else failed++
                val message = if (ok) {
                    "Cleared ${device.name} (id=$lametricId) — " +
                        "${item.sourceLabel} (${item.sourcePackage}) · ${item.preview}"
                } else {
                    "Failed to clear ${device.name} (id=$lametricId) — " +
                        "${item.sourceLabel} (${item.sourcePackage}) · ${item.preview}"
                }
                app.store.addLog(LogEntry(System.currentTimeMillis(), ok, message))
            }
        }
        showMessage(
            buildString {
                append("$cleared cleared")
                if (failed > 0) append(", $failed failed")
            },
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (val s = screen) {
                            Screen.Home -> "LANotify Adv"
                            Screen.Devices -> "LaMetric devices"
                            Screen.Apps -> "Apps to notify for"
                            Screen.Active -> "Active notifications"
                            Screen.Settings -> "Settings"
                            is Screen.DeviceEdit -> if (s.deviceId == null) "Add device" else "Edit device"
                            is Screen.AppDetail -> "App settings"
                        },
                    )
                },
                actions = {
                    if (screen == Screen.Home) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    app.store.clearLogs()
                                    showMessage("Log cleared")
                                }
                            },
                        ) { Text("Clear log") }
                    }
                },
            )
        },
        bottomBar = {
            if (screen !is Screen.DeviceEdit && screen !is Screen.AppDetail) {
                NavigationBar {
                    val tabs = listOf(
                        Triple(Screen.Home, "H", "Home"),
                        Triple(Screen.Devices, "D", "Devices"),
                        Triple(Screen.Apps, "A", "Apps"),
                        Triple(Screen.Active, "N", "Active"),
                        Triple(Screen.Settings, "S", "Settings"),
                    )
                    for ((target, letter, label) in tabs) {
                        NavigationBarItem(
                            selected = screen == target,
                            onClick = { screen = target },
                            icon = {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(letter, style = MaterialTheme.typography.labelLarge)
                                }
                            },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val current = screen) {
                Screen.Home -> HomeScreen(
                    notificationAccess = notificationAccess,
                    locationGranted = locationGranted,
                    batteryIgnoring = batteryIgnoring,
                    currentSsid = currentSsid,
                    devices = devices,
                    settings = settings,
                    logs = logs,
                    onOpenNotificationAccess = { openNotificationAccessSettings() },
                    onRequestLocation = { locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) },
                    onRequestBatteryExemption = { requestBatteryExemption() },
                    onOpenDevices = { screen = Screen.Devices },
                    onClearLogs = { scope.launch { app.store.clearLogs() } },
                )

                Screen.Devices -> DevicesScreen(
                    devices = devices,
                    onAdd = { screen = Screen.DeviceEdit(null) },
                    onEdit = { screen = Screen.DeviceEdit(it.id) },
                    onDelete = { device ->
                        scope.launch {
                            app.store.deleteDevice(device.id)
                            showMessage("Deleted ${device.name}")
                        }
                    },
                    onToggleEnabled = { device, enabled ->
                        scope.launch { app.store.setDeviceEnabled(device.id, enabled) }
                    },
                    onTest = { testDevice(it) },
                )

                Screen.Active -> ActiveScreen(
                    active = activeList,
                    deviceNames = deviceNames,
                    onClear = { notification ->
                        scope.launch { clearActiveItems(listOf(notification)) }
                    },
                    onClearAll = {
                        scope.launch { clearActiveItems(activeList) }
                    },
                )

                Screen.Apps -> AppsScreen(
                    selectedPackages = settings.selectedPackages,
                    appIcons = settings.appIcons,
                    appRenotify = settings.appRenotify,
                    appBlink = settings.appBlink,
                    appDevices = settings.appDevices,
                    devices = devices,
                    globalBlinkCount = settings.blinkCount,
                    filter = appsFilter,
                    onFilterChange = { appsFilter = it },
                    query = appsQuery,
                    onQueryChange = { appsQuery = it },
                    listState = appsListState,
                    onOpenApp = { appInfo -> screen = Screen.AppDetail(appInfo) },
                    onToggle = { pkg, selected ->
                        scope.launch {
                            app.store.updateSettings { s ->
                                s.copy(
                                    selectedPackages = if (selected) {
                                        (s.selectedPackages + pkg).distinct()
                                    } else {
                                        s.selectedPackages - pkg
                                    },
                                )
                            }
                        }
                    },
                    onSelectPackages = { pkgs ->
                        scope.launch {
                            app.store.updateSettings { s ->
                                s.copy(selectedPackages = (s.selectedPackages + pkgs).distinct())
                            }
                        }
                    },
                    onClearSelection = {
                        scope.launch { app.store.updateSettings { it.copy(selectedPackages = emptyList()) } }
                    },
                )

                Screen.Settings -> SettingsScreen(
                    settings = settings,
                    batteryIgnoring = batteryIgnoring,
                    onRequestBatteryExemption = { requestBatteryExemption() },
                    onMessage = { showMessage(it) },
                    onExportJson = {
                        val currentDevices = app.store.devices()
                        SettingsTransfer.exportJson(
                            settings = app.store.settings(),
                            devicesWithPlainTokens = currentDevices.map { device ->
                                device to (app.tokenCipher.decrypt(device.tokenEncrypted) ?: "")
                            },
                            exportedAtMillis = System.currentTimeMillis(),
                        )
                    },
                    onImportParsed = { parsed ->
                        val storedDevices = SettingsTransfer.toStoredDevices(parsed) { plain ->
                            app.tokenCipher.encrypt(plain)
                        }
                        app.store.replaceAll(parsed.settings, storedDevices)
                    },
                    onSave = { newSettings ->
                        scope.launch {
                            app.store.updateSettings { newSettings }
                            showMessage("Settings saved")
                        }
                    },
                )

                is Screen.AppDetail -> AppDetailScreen(
                    appInfo = current.app,
                    selected = current.app.packageName in settings.selectedPackages,
                    iconOverride = settings.appIcons[current.app.packageName],
                    defaultIcon = settings.defaultIcon,
                    renotify = settings.appRenotify[current.app.packageName],
                    appIconArt = settings.appIconArt[current.app.packageName],
                    blinkOverride = settings.appBlink[current.app.packageName],
                    globalBlinkCount = settings.blinkCount,
                    devices = devices,
                    selectedDeviceIds = settings.appDevices[current.app.packageName],
                    currentSsid = currentSsid,
                    isOwnPackage = current.app.packageName == context.packageName,
                    onBack = { screen = Screen.Apps },
                    onRefreshAppIcon = { force ->
                        scope.launch {
                            val pkg = current.app.packageName
                            val existing = app.store.settings().appIconArt[pkg]
                            if (force || existing.isNullOrBlank()) {
                                val result = withContext(Dispatchers.IO) {
                                    AppIconArt.generateResult(context.applicationContext, pkg)
                                }
                                result.onSuccess { generated ->
                                    app.store.updateSettings { s ->
                                        s.copy(appIconArt = s.appIconArt + (pkg to generated))
                                    }
                                    if (force) showMessage("App icon regenerated")
                                }.onFailure { e ->
                                    showMessage(
                                        "Could not generate app icon: " +
                                            (e.message ?: e.javaClass.simpleName),
                                    )
                                }
                            }
                        }
                    },
                    onTest = { iconText, blinkCount, deviceSelection ->
                        sendAppTest(current.app, iconText, blinkCount, deviceSelection)
                    },
                    onSave = { pkg, forwarding, iconId, renotifyConfig, blinkOverrideOut, deviceSelection ->
                        scope.launch {
                            app.store.updateSettings { s ->
                                s.copy(
                                    selectedPackages = if (forwarding) {
                                        (s.selectedPackages + pkg).distinct()
                                    } else {
                                        s.selectedPackages - pkg
                                    },
                                    appIcons = if (iconId.isNullOrBlank()) {
                                        s.appIcons - pkg
                                    } else {
                                        s.appIcons + (pkg to iconId.trim())
                                    },
                                    appRenotify = if (renotifyConfig == null) {
                                        s.appRenotify - pkg
                                    } else {
                                        s.appRenotify + (pkg to renotifyConfig)
                                    },
                                    appBlink = if (blinkOverrideOut == null) {
                                        s.appBlink - pkg
                                    } else {
                                        s.appBlink + (pkg to blinkOverrideOut)
                                    },
                                    appDevices = if (deviceSelection == null) {
                                        s.appDevices - pkg
                                    } else {
                                        s.appDevices + (pkg to deviceSelection)
                                    },
                                )
                            }
                            showMessage("Saved settings for ${current.app.label}")
                            screen = Screen.Apps
                        }
                    },
                )

                is Screen.DeviceEdit -> DeviceEditScreen(
                    existing = devices.firstOrNull { it.id == current.deviceId },
                    currentSsid = currentSsid,
                    onBack = { screen = Screen.Devices },
                    onDeleteExisting = { device ->
                        scope.launch {
                            app.store.deleteDevice(device.id)
                            showMessage("Deleted ${device.name}")
                            screen = Screen.Devices
                        }
                    },
                    onSave = { name, host, port, transport, tokenPlain, ssids, enabled ->
                        scope.launch {
                            val existing = devices.firstOrNull { it.id == current.deviceId }
                            val tokenEncrypted = when {
                                !tokenPlain.isNullOrBlank() -> app.tokenCipher.encrypt(tokenPlain)
                                existing != null -> existing.tokenEncrypted
                                else -> ""
                            }
                            app.store.upsertDevice(
                                StoredDevice(
                                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                                    name = name,
                                    host = host,
                                    port = port,
                                    transport = transport.name,
                                    tokenEncrypted = tokenEncrypted,
                                    ssids = ssids,
                                    enabled = enabled,
                                ),
                            )
                            showMessage("Saved $name")
                            screen = Screen.Devices
                        }
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Home
// ---------------------------------------------------------------------------

@Composable
private fun HomeScreen(
    notificationAccess: Boolean,
    locationGranted: Boolean,
    batteryIgnoring: Boolean,
    currentSsid: String?,
    devices: List<StoredDevice>,
    settings: AppSettings,
    logs: List<LogEntry>,
    onOpenNotificationAccess: () -> Unit,
    onRequestLocation: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenDevices: () -> Unit,
    onClearLogs: () -> Unit,
) {
    val matching = Routing.matchingDevices(devices, currentSsid, settings.ignoreSsidRouting)
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard("Permissions & battery") {
                StatusRow(notificationAccess, "Notification access") {
                    if (notificationAccess) "Granted — listener is connected"
                    else "Required so the app can see other apps' notifications"
                }
                if (!notificationAccess) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onOpenNotificationAccess, modifier = Modifier.fillMaxWidth()) {
                        Text("Open notification access settings")
                    }
                }

                Spacer(Modifier.height(16.dp))
                StatusRow(locationGranted, "Location permission") {
                    if (locationGranted) "Granted — used only to read the Wi-Fi SSID"
                    else "Required on Android 10+ to read the current Wi-Fi SSID"
                }
                if (!locationGranted) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRequestLocation, modifier = Modifier.fillMaxWidth()) {
                        Text("Grant location permission")
                    }
                }

                Spacer(Modifier.height(16.dp))
                StatusRow(batteryIgnoring, "Battery optimization") {
                    if (batteryIgnoring) "Unrestricted — Android will not kill the app to save battery"
                    else "Restricted — Android may kill the app in the background"
                }
                if (!batteryIgnoring) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRequestBatteryExemption, modifier = Modifier.fillMaxWidth()) {
                        Text("Request unrestricted battery (ignore optimization)")
                    }
                    Text(
                        "In the system dialog, choose Allow/Unrestricted so notifications keep forwarding.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        item {
            SectionCard("Current network") {
                Text("Wi-Fi SSID: ${currentSsid ?: "unknown"}", fontWeight = FontWeight.SemiBold)
                Text(
                    when {
                        settings.ignoreSsidRouting ->
                            "Debug mode: SSID routing ignored — all enabled devices are eligible"
                        matching.isEmpty() -> "No enabled device is configured for this network"
                        else -> "Will forward to: ${matching.joinToString { it.name }}"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!locationGranted) {
                    Text(
                        "Grant location permission above to detect the SSID.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        item {
            SectionCard("LaMetric devices") {
                if (devices.isEmpty()) {
                    Text("No devices yet.")
                    Button(onClick = onOpenDevices, modifier = Modifier.fillMaxWidth()) {
                        Text("Add your first LaMetric device")
                    }
                } else {
                    for (device in devices) {
                        Text(
                            "${device.name} — ${device.host}:${device.port}" +
                                if (device.enabled) "" else " (disabled)",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onOpenDevices, modifier = Modifier.fillMaxWidth()) {
                        Text("Manage devices")
                    }
                }
            }
        }

        item {
            SectionCard("Recent activity") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onClearLogs, enabled = logs.isNotEmpty()) { Text("Clear log") }
                }
                if (logs.isEmpty()) {
                    Text("Nothing forwarded yet. Pick apps in the Apps tab, then trigger a notification.")
                } else {
                    for (entry in logs.take(15)) {
                        Text(
                            "${formatTime(entry.timestampMillis)}  ${if (entry.success) "OK" else "FAIL"}  ${entry.message}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Devices
// ---------------------------------------------------------------------------

@Composable
private fun DevicesScreen(
    devices: List<StoredDevice>,
    onAdd: () -> Unit,
    onEdit: (StoredDevice) -> Unit,
    onDelete: (StoredDevice) -> Unit,
    onToggleEnabled: (StoredDevice, Boolean) -> Unit,
    onTest: (StoredDevice) -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<StoredDevice?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Text("Add device")
        }
        Spacer(Modifier.height(12.dp))
        if (devices.isEmpty()) {
            Text("No LaMetric devices configured yet. Add one, then pick which apps to notify for.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(devices, key = { it.id }) { device ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(device.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${device.host}:${device.port} • ${transportLabel(device.transport)}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Text(
                                        if (device.ssids.isEmpty()) "No SSIDs — never matches a network"
                                        else "SSIDs: ${device.ssids.joinToString()}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(
                                    checked = device.enabled,
                                    onCheckedChange = { onToggleEnabled(device, it) },
                                )
                            }
                            Row {
                                TextButton(onClick = { onTest(device) }) { Text("Test") }
                                TextButton(onClick = { onEdit(device) }) { Text("Edit") }
                                TextButton(onClick = { pendingDelete = device }) { Text("Delete") }
                            }
                            Text(
                                "\"Test\" sends directly to this device, bypassing SSID routing.",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { device ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete ${device.name}?") },
            text = { Text("This removes the device and its stored token from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDelete(device)
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            },
        )
    }
}

private fun transportLabel(transport: String): String = when (transport) {
    Transport.HTTP.name -> "HTTP :8080"
    else -> "HTTPS TLS 1.2 (trust-all) :4343"
}

// ---------------------------------------------------------------------------
// Device edit
// ---------------------------------------------------------------------------

@Composable
private fun DeviceEditScreen(
    existing: StoredDevice?,
    currentSsid: String?,
    onBack: () -> Unit,
    onDeleteExisting: (StoredDevice) -> Unit,
    onSave: (String, String, Int, Transport, String?, List<String>, Boolean) -> Unit,
) {
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var host by remember(existing) { mutableStateOf(existing?.host.orEmpty()) }
    var portText by remember(existing) { mutableStateOf((existing?.port ?: 4343).toString()) }
    var transport by remember(existing) {
        mutableStateOf(
            if (existing?.transport == Transport.HTTP.name) Transport.HTTP else Transport.HTTPS_TLS12_TRUST_ALL,
        )
    }
    var token by remember(existing) { mutableStateOf("") }
    var showToken by remember(existing) { mutableStateOf(false) }
    var enabled by remember(existing) { mutableStateOf(existing?.enabled ?: true) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val ssids = remember(existing) { mutableStateListOf<String>().apply { addAll(existing?.ssids.orEmpty()) } }
    var newSsid by remember { mutableStateOf("") }

    fun addSsid(value: String) {
        val ssid = Routing.normalizeSsid(value) ?: return
        if (ssid !in ssids) ssids += ssid
        newSsid = ""
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            TextButton(onClick = onBack) { Text("← Back to devices") }
        }
        item {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Device name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                label = { Text("IP address or hostname (e.g. 192.168.10.73)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter { c -> c.isDigit() } },
                label = { Text("Port") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Text("Transport", fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = transport == Transport.HTTPS_TLS12_TRUST_ALL,
                    onClick = { transport = Transport.HTTPS_TLS12_TRUST_ALL },
                )
                Text("HTTPS 4343 — TLS 1.2 forced, certificate trust-all")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = transport == Transport.HTTP,
                    onClick = { transport = Transport.HTTP },
                )
                Text("HTTP 8080 — plain (fallback)")
            }
            if (transport == Transport.HTTPS_TLS12_TRUST_ALL) {
                Text(
                    "Warning: TLS certificate verification is disabled (trust-all) because the device ships a self-signed cert. Traffic is encrypted but the peer is not authenticated — trusted LAN only.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        item {
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = {
                    Text(
                        if (existing == null) "API token (integration key)"
                        else "API token — leave blank to keep the stored one"
                    )
                },
                singleLine = true,
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    keyboardType = KeyboardType.Ascii,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = showToken, onCheckedChange = { showToken = it })
                Text("Show token")
            }
        }
        item {
            Text("Operate on these Wi-Fi networks (SSIDs)", fontWeight = FontWeight.SemiBold)
            Text(
                "Notifications are sent to this device only while the phone is connected to one of these SSIDs.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (ssids.isEmpty()) {
                Text("No SSIDs yet — this device will never be selected by routing.", style = MaterialTheme.typography.bodySmall)
            } else {
                for (ssid in ssids) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(ssid, modifier = Modifier.weight(1f))
                        TextButton(onClick = { ssids.remove(ssid) }) { Text("Remove") }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newSsid,
                    onValueChange = { newSsid = it },
                    label = { Text("SSID") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { addSsid(newSsid) }) { Text("Add") }
            }
            Row {
                if (currentSsid != null) {
                    TextButton(onClick = { addSsid(currentSsid) }) {
                        Text("Use current SSID ($currentSsid)")
                    }
                } else {
                    Text("Current SSID is unknown (connect to Wi-Fi + grant location).", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = enabled, onCheckedChange = { enabled = it })
                Text("Enabled", modifier = Modifier.padding(start = 8.dp))
            }
        }
        if (error != null) {
            item { Text(error!!, color = MaterialTheme.colorScheme.error) }
        }
        item {
            Button(
                onClick = {
                    val port = portText.toIntOrNull()
                    error = when {
                        name.isBlank() -> "Device name is required"
                        host.isBlank() -> "Host/IP is required"
                        port == null || port !in 1..65535 -> "Port must be between 1 and 65535"
                        existing == null && token.isBlank() -> "API token is required"
                        else -> null
                    }
                    if (error == null) {
                        onSave(
                            name.trim(),
                            host.trim(),
                            port!!,
                            transport,
                            token.trim().ifBlank { null },
                            ssids.toList(),
                            enabled,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save device") }
        }
        if (existing != null) {
            item {
                TextButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Delete this device", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${existing.name}?") },
            text = { Text("This removes the device and its stored token from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDeleteExisting(existing)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------------------
// Apps picker
// ---------------------------------------------------------------------------

private data class InstalledApp(
    val label: String,
    val packageName: String,
    /** Android application enabled state (not the forwarding toggle). */
    val androidEnabled: Boolean = true,
)

/** Picker filter: enabled = selected for forwarding, not enabled = not selected. */
private enum class AppFilter { ALL, ENABLED, NOT_ENABLED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsScreen(
    selectedPackages: List<String>,
    appIcons: Map<String, String>,
    appRenotify: Map<String, AppRenotifyConfig>,
    appBlink: Map<String, Int>,
    appDevices: Map<String, List<String>>,
    devices: List<StoredDevice>,
    globalBlinkCount: Int,
    filter: AppFilter,
    onFilterChange: (AppFilter) -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    listState: LazyListState,
    onOpenApp: (InstalledApp) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onSelectPackages: (List<String>) -> Unit,
    onClearSelection: () -> Unit,
) {
    val context = LocalContext.current
    val ownPackage = context.packageName
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }


    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            try {
                val pm = context.packageManager
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
                    .map { info ->
                        InstalledApp(
                            pm.getApplicationLabel(info).toString(),
                            info.packageName,
                            info.enabled,
                        )
                    }
                    .sortedBy { it.label.lowercase(Locale.getDefault()) }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    val selectedSet = selectedPackages.toSet()
    // Counts over selectable apps (own package excluded — it can never be forwarded).
    val selectableApps = apps?.filter { it.packageName != ownPackage }.orEmpty()
    val enabledCount = selectableApps.count { it.packageName in selectedSet }
    val notEnabledCount = selectableApps.size - enabledCount

    val visible = apps?.filter { app ->
        (query.isBlank() ||
            app.label.contains(query, ignoreCase = true) ||
            app.packageName.contains(query, ignoreCase = true)) &&
            when (filter) {
                AppFilter.ALL -> true
                AppFilter.ENABLED -> app.packageName in selectedSet
                AppFilter.NOT_ENABLED -> app.packageName !in selectedSet
            }
    }.orEmpty()

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text(
            "Only notifications from selected apps are forwarded. Empty selection = nothing is forwarded. Tap an app for its icon and renotify settings.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Text("Selected: ${selectedPackages.size}", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { onQueryChange(it) },
            label = { Text("Search apps") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            FilterChip(
                selected = filter == AppFilter.ALL,
                onClick = { onFilterChange(AppFilter.ALL) },
                label = { Text("All apps (${selectableApps.size})") },
            )
            FilterChip(
                selected = filter == AppFilter.ENABLED,
                onClick = { onFilterChange(AppFilter.ENABLED) },
                label = { Text("Enabled (${enabledCount})") },
            )
            FilterChip(
                selected = filter == AppFilter.NOT_ENABLED,
                onClick = { onFilterChange(AppFilter.NOT_ENABLED) },
                label = { Text("Not enabled (${notEnabledCount})") },
            )
        }
        Row {
            TextButton(
                onClick = {
                    onSelectPackages(
                        visible
                            .filter { it.packageName != ownPackage && it.androidEnabled }
                            .map { it.packageName },
                    )
                },
            ) {
                Text("Select visible")
            }
            TextButton(onClick = onClearSelection) { Text("Clear all") }
        }
        HorizontalDivider()
        when {
            apps == null -> {
                Spacer(Modifier.height(24.dp))
                CircularProgressIndicator()
                Text("Loading installed apps…")
            }
            visible.isEmpty() -> Text(
                when (filter) {
                    AppFilter.ENABLED -> "No apps are enabled for forwarding yet. Tick apps under All or Not enabled."
                    AppFilter.NOT_ENABLED -> "Every app is enabled for forwarding."
                    AppFilter.ALL -> "No apps match your search."
                },
            )
            else -> LazyColumn(state = listState) {
                items(visible, key = { it.packageName }) { appInfo ->
                    val isOwn = appInfo.packageName == ownPackage
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onOpenApp(appInfo) }
                            .padding(vertical = 8.dp),
                    ) {
                        AppIcon(appInfo.packageName)
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(appInfo.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                appInfo.packageName +
                                    if (isOwn) {
                                        " (this app — never forwarded)"
                                    } else if (!appInfo.androidEnabled) {
                                        " (Android-disabled)"
                                    } else {
                                        ""
                                    },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (!isOwn && appInfo.androidEnabled) {
                                val overrideIcon = appIcons[appInfo.packageName]?.trim()?.ifBlank { null }
                                Text(
                                    "LaMetric icon: " + when {
                                        overrideIcon == null -> "default"
                                        Routing.isAppIconChoice(overrideIcon) -> "app icon (pixel art)"
                                        else -> overrideIcon
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Text(
                                    "Renotify: ${Routing.renotifySummary(appRenotify[appInfo.packageName])}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Text(
                                    "Blink: ${Routing.blinkSummary(appBlink[appInfo.packageName], globalBlinkCount)}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Text(
                                    "Devices: ${Routing.devicesSummary(appDevices[appInfo.packageName], devices)}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        Checkbox(
                            checked = appInfo.packageName in selectedSet,
                            enabled = !isOwn && appInfo.androidEnabled,
                            onCheckedChange = { checked -> onToggle(appInfo.packageName, checked) },
                        )
                    }
                }
            }
        }
    }

}

/**
 * Everything for one app on one screen: forwarding toggle, per-app LaMetric
 * icon override (with fetched/cached previews), and renotify policy.
 * Reached by tapping the app in the Apps list; one Save persists all three.
 */
@Composable
private fun AppDetailScreen(
    appInfo: InstalledApp,
    selected: Boolean,
    iconOverride: String?,
    defaultIcon: String,
    renotify: AppRenotifyConfig?,
    appIconArt: String?,
    blinkOverride: Int?,
    globalBlinkCount: Int,
    devices: List<StoredDevice>,
    selectedDeviceIds: List<String>?,
    currentSsid: String?,
    isOwnPackage: Boolean,
    onBack: () -> Unit,
    onRefreshAppIcon: (Boolean) -> Unit,
    onTest: (String, Int, List<String>?) -> Unit,
    onSave: (String, Boolean, String?, AppRenotifyConfig?, Int?, List<String>?) -> Unit,
) {
    val pkg = appInfo.packageName
    val canConfigure = !isOwnPackage && appInfo.androidEnabled

    var forwarding by remember(pkg, selected) { mutableStateOf(selected) }
    var useAppIcon by remember(pkg, iconOverride) { mutableStateOf(Routing.isAppIconChoice(iconOverride)) }
    var iconText by remember(pkg, iconOverride) {
        mutableStateOf(if (Routing.isAppIconChoice(iconOverride)) "" else iconOverride?.trim().orEmpty())
    }
    // Generate (and cache) the pixel art the first time "App icon" is selected.
    LaunchedEffect(pkg, useAppIcon, appIconArt) {
        if (useAppIcon && appIconArt.isNullOrBlank()) onRefreshAppIcon(false)
    }
    var mode by remember(pkg, renotify) { mutableStateOf(renotify?.modeEnum ?: RenotifyMode.OFF) }
    var countText by remember(pkg, renotify) { mutableStateOf((renotify?.count ?: 3).toString()) }
    val storedSeconds = renotify?.intervalSeconds ?: 60
    var minutesUnit by remember(pkg, renotify) { mutableStateOf(storedSeconds >= 60) }
    var intervalText by remember(pkg, renotify) {
        mutableStateOf(if (storedSeconds >= 60) (storedSeconds / 60).toString() else storedSeconds.toString())
    }
    var onlySelectedDevices by remember(pkg, selectedDeviceIds) {
        mutableStateOf(selectedDeviceIds != null)
    }
    val checkedDeviceIds = remember(pkg, selectedDeviceIds) {
        mutableStateListOf<String>().apply { addAll(selectedDeviceIds.orEmpty()) }
    }
    fun deviceSelectionForTest(): List<String>? =
        if (onlySelectedDevices) checkedDeviceIds.filter { id -> devices.any { it.id == id } } else null

    var blinkChoice by remember(pkg, blinkOverride) {
        mutableStateOf(
            when {
                blinkOverride == null -> "global"
                blinkOverride <= 0 -> "off"
                else -> "custom"
            },
        )
    }
    var blinkCountText by remember(pkg, blinkOverride) {
        mutableStateOf((blinkOverride?.takeIf { it > 0 } ?: globalBlinkCount.coerceAtLeast(1)).toString())
    }
    fun currentBlinkCount(): Int = when (blinkChoice) {
        "global" -> globalBlinkCount
        "off" -> 0
        else -> (blinkCountText.toIntOrNull() ?: 1).coerceIn(1, Routing.MAX_BLINKS)
    }
    var error by remember { mutableStateOf<String?>(null) }

    val presets = listOf("i555" to "Attention", "a13710" to "Doorbell")

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            TextButton(onClick = onBack) { Text("← Back to apps") }
        }

        item {
            SectionCard("App") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(pkg)
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text(appInfo.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(pkg, style = MaterialTheme.typography.bodySmall)
                        if (isOwnPackage) {
                            Text("This app — its own notifications are never forwarded.", style = MaterialTheme.typography.bodySmall)
                        } else if (!appInfo.androidEnabled) {
                            Text("Android has this app disabled.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = {
                    onTest(
                        if (useAppIcon) Routing.APP_ICON_SENTINEL else iconText.trim(),
                        currentBlinkCount(),
                        deviceSelectionForTest(),
                    )
                },
                enabled = canConfigure,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Send test notification") }
            Text(
                "Shows how this app's alert looks on the clock, using the icon, blink count and " +
                    "devices currently selected on this screen (even before saving).",
                style = MaterialTheme.typography.bodySmall,
            )
        }

        item {
            SectionCard("Devices") {
                Text(
                    "Send this app's notifications to:",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = canConfigure) { onlySelectedDevices = false },
                ) {
                    RadioButton(
                        selected = !onlySelectedDevices,
                        onClick = null,
                        enabled = canConfigure,
                    )
                    Text("All enabled devices")
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = canConfigure) { onlySelectedDevices = true },
                ) {
                    RadioButton(
                        selected = onlySelectedDevices,
                        onClick = null,
                        enabled = canConfigure,
                    )
                    Text("Only selected devices")
                }
                if (!onlySelectedDevices) {
                    Text(
                        "Default — new devices are included automatically. Each device still needs " +
                            "to be enabled and on one of its configured Wi-Fi networks.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Spacer(Modifier.height(4.dp))
                    if (devices.isEmpty()) {
                        Text(
                            "No devices configured yet. Add one in the Devices tab.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        Row {
                            TextButton(
                                onClick = {
                                    checkedDeviceIds.clear()
                                    checkedDeviceIds.addAll(devices.map { it.id })
                                    error = null
                                },
                                enabled = canConfigure,
                            ) { Text("Select all") }
                            TextButton(
                                onClick = {
                                    checkedDeviceIds.clear()
                                    error = null
                                },
                                enabled = canConfigure,
                            ) { Text("Clear") }
                        }
                        val normalizedSsid = Routing.normalizeSsid(currentSsid)
                        for (device in devices) {
                            val checked = device.id in checkedDeviceIds
                            val toggle = {
                                if (checked) checkedDeviceIds.remove(device.id) else checkedDeviceIds.add(device.id)
                                error = null
                            }
                            val hint = when {
                                !device.enabled -> "disabled"
                                normalizedSsid == null -> "current Wi-Fi unknown"
                                device.ssids.any { Routing.normalizeSsid(it) == normalizedSsid } -> "on this network"
                                else -> "not on current Wi-Fi"
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = canConfigure) { toggle() }
                                    .padding(vertical = 2.dp),
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = null,
                                    enabled = canConfigure,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        device.name + if (device.enabled) "" else " (disabled)",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        "${device.host}:${device.port} · $hint",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard("Forwarding") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = forwarding,
                        onCheckedChange = { forwarding = it },
                        enabled = canConfigure,
                    )
                    Column(modifier = Modifier.padding(start = 12.dp)) {
                        Text("Forward notifications from this app", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Sent only while the phone is on a Wi-Fi network configured for a device.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        item {
            SectionCard("LaMetric icon") {
                Text(
                    "Shown on the first frame of this app's clock notifications. Blank = global default.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = if (useAppIcon) "" else iconText,
                        onValueChange = {
                            useAppIcon = false
                            iconText = it
                            error = null
                        },
                        label = {
                            Text(
                                if (useAppIcon) "Using app icon" else "Icon ID (blank = use default)",
                            )
                        },
                        singleLine = true,
                        enabled = canConfigure,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.size(12.dp))
                    if (useAppIcon) {
                        AppIconPreviewMulti(
                            appIconArt = appIconArt,
                            packageName = pkg,
                            modifier = Modifier.size(52.dp),
                        )
                    } else {
                        LaMetricIconPreview(
                            code = iconText.ifBlank { defaultIcon },
                            modifier = Modifier.size(52.dp),
                        )
                    }
                }
                Text(
                    "Currently used if blank: ${defaultIcon.ifBlank { "none" }}. " +
                        "Icon IDs are listed at developer.lametric.com/icons",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIconPreviewMulti(
                        appIconArt = appIconArt,
                        packageName = pkg,
                        modifier = Modifier.size(52.dp),
                    )
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("App icon (pixel art)", fontWeight = FontWeight.SemiBold)
                        Text(
                            "${appInfo.label}'s own Android icon converted to 8×8 pixels for the clock.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (useAppIcon) {
                        Text("Selected", style = MaterialTheme.typography.labelMedium)
                    } else {
                        TextButton(
                            onClick = {
                                useAppIcon = true
                                error = null
                                onRefreshAppIcon(false)
                            },
                            enabled = canConfigure,
                        ) { Text("Use") }
                    }
                }
                if (useAppIcon) {
                    OutlinedButton(
                        onClick = { onRefreshAppIcon(true) },
                        enabled = canConfigure,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Refresh app icon") }
                }
                Spacer(Modifier.height(8.dp))
                Text("Presets", fontWeight = FontWeight.SemiBold)
                for ((id, label) in presets) {
                    TextButton(
                        onClick = {
                            useAppIcon = false
                            iconText = id
                            error = null
                        },
                        enabled = canConfigure,
                    ) {
                        LaMetricIconPreview(code = id, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.size(8.dp))
                        Text("$id — $label")
                    }
                }
            }
        }

        item {
            SectionCard("Renotify") {
                Text(
                    "Each repeat is sent as a new notification on the clock (frames are just the " +
                        "title/body pages of one notification). Repeats stop — and the clock copy is " +
                        "deleted — when you clear the notification or read/open it in its app.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = mode == RenotifyMode.OFF,
                        onClick = { mode = RenotifyMode.OFF },
                        enabled = canConfigure,
                    )
                    Text("Off — notify once")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = mode == RenotifyMode.REPEAT_COUNT,
                        onClick = { mode = RenotifyMode.REPEAT_COUNT },
                        enabled = canConfigure,
                    )
                    Text("Repeat — a fixed number of times")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = mode == RenotifyMode.UNTIL_CLEARED,
                        onClick = { mode = RenotifyMode.UNTIL_CLEARED },
                        enabled = canConfigure,
                    )
                    Text("Keep repeating until cleared/read")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = mode == RenotifyMode.PERSIST_UNTIL_CLEARED,
                        onClick = { mode = RenotifyMode.PERSIST_UNTIL_CLEARED },
                        enabled = canConfigure,
                    )
                    Text("Persist on clock until cleared/read")
                }
                if (mode == RenotifyMode.PERSIST_UNTIL_CLEARED) {
                    Text(
                        "Stays on the display without repeated sound: the clock keeps a " +
                            "cycles=0 notification and the app silently refreshes it every " +
                            "${Routing.PERSIST_REFRESH_SECONDS}s (before the device's ~2 min expiry). " +
                            "Deleted when you clear or read the phone notification.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (mode == RenotifyMode.REPEAT_COUNT) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = countText,
                        onValueChange = {
                            countText = it.filter { c -> c.isDigit() }
                            error = null
                        },
                        label = { Text("Total times to notify (including the first)") },
                        singleLine = true,
                        enabled = canConfigure,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (mode == RenotifyMode.REPEAT_COUNT || mode == RenotifyMode.UNTIL_CLEARED) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = intervalText,
                        onValueChange = {
                            intervalText = it.filter { c -> c.isDigit() }
                            error = null
                        },
                        label = { Text("Interval between repeats") },
                        singleLine = true,
                        enabled = canConfigure,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = !minutesUnit,
                            enabled = canConfigure,
                            onClick = {
                                if (minutesUnit) {
                                    intervalText = ((intervalText.toIntOrNull() ?: 0) * 60).toString()
                                    minutesUnit = false
                                }
                            },
                        )
                        Text("Seconds")
                        RadioButton(
                            selected = minutesUnit,
                            enabled = canConfigure,
                            onClick = {
                                if (!minutesUnit) {
                                    intervalText = (((intervalText.toIntOrNull() ?: 0) + 30) / 60)
                                        .coerceAtLeast(1).toString()
                                    minutesUnit = true
                                }
                            },
                        )
                        Text("Minutes")
                    }
                }
            }
        }

        item {
            SectionCard("Blink alert") {
                Text(
                    "Flashes the clock display 2% ↔ 100% brightness a few times when this app's " +
                        "notification arrives (brightness mode is switched to manual during the " +
                        "blink, then the previous brightness and mode are restored).",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = blinkChoice == "global",
                        onClick = { blinkChoice = "global" },
                        enabled = canConfigure,
                    )
                    Text(
                        if (globalBlinkCount > 0) {
                            "Use global default (${globalBlinkCount}×)"
                        } else {
                            "Use global default (currently off)"
                        },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = blinkChoice == "off",
                        onClick = { blinkChoice = "off" },
                        enabled = canConfigure,
                    )
                    Text("Off — no blink for this app")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = blinkChoice == "custom",
                        onClick = { blinkChoice = "custom" },
                        enabled = canConfigure,
                    )
                    Text("Custom number of blinks")
                }
                if (blinkChoice == "custom") {
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = blinkCountText,
                        onValueChange = {
                            blinkCountText = it.filter { c -> c.isDigit() }
                            error = null
                        },
                        label = { Text("Blinks (1–${Routing.MAX_BLINKS})") },
                        singleLine = true,
                        enabled = canConfigure,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (error != null) {
            item { Text(error!!, color = MaterialTheme.colorScheme.error) }
        }

        item {
            Button(
                onClick = {
                    val trimmedIcon = iconText.trim()
                    val intervalValue = intervalText.toIntOrNull()
                    val intervalSeconds = intervalValue?.let { if (minutesUnit) it * 60 else it }
                    val countValue = countText.toIntOrNull()
                    val selectedDevices = deviceSelectionForTest()
                    error = when {
                        !useAppIcon && trimmedIcon.isNotEmpty() &&
                            !trimmedIcon.matches(Regex("^[A-Za-z0-9]+$")) ->
                            "Icon IDs are letters/digits only (e.g. i555, a13710)"
                        mode == RenotifyMode.REPEAT_COUNT && (countValue == null || countValue !in 2..20) ->
                            "Total times must be between 2 and 20 (including the first notification)"
                        mode != RenotifyMode.OFF && mode != RenotifyMode.PERSIST_UNTIL_CLEARED &&
                            (intervalSeconds == null || intervalSeconds !in 5..86_400) ->
                            "Interval must be between 5 seconds and 24 hours"
                        blinkChoice == "custom" &&
                            (blinkCountText.toIntOrNull() == null ||
                                blinkCountText.toIntOrNull() !in 1..Routing.MAX_BLINKS) ->
                            "Blink count must be between 1 and ${Routing.MAX_BLINKS}"
                        onlySelectedDevices && selectedDevices.isNullOrEmpty() ->
                            "Select at least one device or choose All enabled devices"
                        else -> null
                    }
                    if (error == null) {
                        onSave(
                            pkg,
                            forwarding,
                            if (useAppIcon) Routing.APP_ICON_SENTINEL else trimmedIcon.ifBlank { null },
                            if (mode == RenotifyMode.OFF) {
                                null
                            } else {
                                AppRenotifyConfig(
                                    mode = mode.name,
                                    count = countValue ?: 3,
                                    intervalSeconds = intervalSeconds ?: storedSeconds,
                                )
                            },
                            when (blinkChoice) {
                                "global" -> null
                                "off" -> 0
                                else -> blinkCountText.toIntOrNull()
                            },
                            if (onlySelectedDevices) selectedDevices else null,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save app settings") }
        }
    }
}

/** Shows the cached pixel-art data URI if available, else generates a live preview (never a "?"). */
@Composable
private fun AppIconPreviewMulti(appIconArt: String?, packageName: String, modifier: Modifier) {
    if (!appIconArt.isNullOrBlank()) {
        LaMetricIconPreview(code = appIconArt, modifier = modifier)
    } else {
        AppPixelIconPreview(packageName = packageName, modifier = modifier)
    }
}

@Composable
private fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val drawable: Drawable? = remember(packageName) {
        try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (_: Exception) {
            null
        }
    }
    if (drawable != null) {
        val bitmap = remember(packageName, drawable) {
            runCatching { drawable.toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
        if (bitmap != null) {
            Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(40.dp))
            return
        }
    }
    Box(
        modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(packageName.take(1).uppercase(), style = MaterialTheme.typography.labelLarge)
    }
}

// ---------------------------------------------------------------------------
// Active notifications (state)
// ---------------------------------------------------------------------------

@Composable
private fun ActiveScreen(
    active: List<ActiveNotification>,
    deviceNames: Map<String, String>,
    onClear: (ActiveNotification) -> Unit,
    onClearAll: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard("Active on clocks") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${active.size} active notification${if (active.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Button(onClick = onClearAll, enabled = active.isNotEmpty()) {
                        Text("Clear all")
                    }
                }
                if (active.isEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "No active notifications. Forwarded notifications appear here while they are " +
                            "on a clock (including renotify/persist loops) so you can inspect and clear " +
                            "them without waiting for them to expire.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        items(active, key = { it.key }) { notification ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(notification.sourcePackage)
                        Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                notification.sourceLabel.ifBlank { notification.sourcePackage },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                notification.sourcePackage,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        TextButton(onClick = { onClear(notification) }) { Text("Clear") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(notification.preview, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Posted ${formatTime(notification.createdAtMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (notification.renotifyLabel != null) {
                        Text(
                            "Renotify: ${notification.renotifyLabel}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    for ((deviceId, lametricId) in notification.lametricIds) {
                        Text(
                            "On ${deviceNames[deviceId] ?: deviceId} (id=$lametricId)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

@Composable
private fun SettingsScreen(
    settings: AppSettings,
    batteryIgnoring: Boolean,
    onRequestBatteryExemption: () -> Unit,
    onMessage: (String) -> Unit,
    onExportJson: suspend () -> String,
    onImportParsed: suspend (ExportedSettingsFile) -> Unit,
    onSave: (AppSettings) -> Unit,
) {
    // Keyed on `settings` so an import (which replaces stored settings)
    // refreshes every field from the imported values.
    var priorityMode by remember(settings) { mutableStateOf(settings.priorityModeEnum) }
    var icon by remember(settings) { mutableStateOf(settings.defaultIcon) }
    var soundId by remember(settings) { mutableStateOf(settings.soundId) }
    var soundRepeat by remember(settings) { mutableStateOf(settings.soundRepeat.toString()) }
    var cycles by remember(settings) { mutableStateOf(settings.cycles.toString()) }
    var includeAppName by remember(settings) { mutableStateOf(settings.includeAppName) }
    var dismissOnRemoval by remember(settings) { mutableStateOf(settings.dismissOnRemoval) }
    var ignoreSsid by remember(settings) { mutableStateOf(settings.ignoreSsidRouting) }
    var blinkCountText by remember(settings) { mutableStateOf(settings.blinkCount.toString()) }
    var error by remember { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showExportWarning by remember { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<ExportedSettingsFile?>(null) }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val bytes = onExportJson().toByteArray(Charsets.UTF_8)
                    val written = context.contentResolver.openOutputStream(uri)
                        ?.use { it.write(bytes); true } ?: false
                    onMessage(
                        if (written) {
                            "Settings exported (${bytes.size} bytes)"
                        } else {
                            "Export failed: could not open file"
                        },
                    )
                } catch (e: Exception) {
                    onMessage("Export failed: ${e.message}")
                }
            }
        }
    }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)
                        ?.use { it.readBytes() }
                        ?: error("Could not open file")
                    require(bytes.size <= 2 * 1024 * 1024) { "File too large (${bytes.size} bytes)" }
                    pendingImport = SettingsTransfer.parse(String(bytes, Charsets.UTF_8))
                } catch (e: Exception) {
                    onMessage("Import failed: ${e.message}")
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionCard("Forwarding") {
                Text("Priority", fontWeight = FontWeight.SemiBold)
                PriorityOption(
                    selected = priorityMode == PriorityMode.AUTO,
                    label = "Auto — info first, retry as critical if the screensaver blocks it",
                    onClick = { priorityMode = PriorityMode.AUTO },
                )
                PriorityOption(
                    selected = priorityMode == PriorityMode.INFO_ONLY,
                    label = "Always info",
                    onClick = { priorityMode = PriorityMode.INFO_ONLY },
                )
                PriorityOption(
                    selected = priorityMode == PriorityMode.CRITICAL_ONLY,
                    label = "Always critical (wakes the screensaver)",
                    onClick = { priorityMode = PriorityMode.CRITICAL_ONLY },
                )

                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = icon,
                    onValueChange = { icon = it },
                    label = { Text("Default icon ID (blank = none)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Gallery IDs like i555 (Attention) — see developer.lametric.com/icons",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = soundId,
                    onValueChange = { soundId = it },
                    label = { Text("Sound ID (blank = silent)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = soundRepeat,
                        onValueChange = { soundRepeat = it.filter { c -> c.isDigit() } },
                        label = { Text("Sound repeat") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = cycles,
                        onValueChange = { cycles = it.filter { c -> c.isDigit() } },
                        label = { Text("Cycles (0 = until dismissed)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }
                SettingSwitch("Include app name in the message", includeAppName) { includeAppName = it }
                SettingSwitch("Dismiss on the clock when the phone notification is removed", dismissOnRemoval) {
                    dismissOnRemoval = it
                }
                SettingSwitch("Ignore SSID routing (emulator/debug testing)", ignoreSsid) { ignoreSsid = it }
                if (ignoreSsid) {
                    Text(
                        "Warning: with this on, eligible devices receive notifications on ANY network.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        item {
            SectionCard("Blink alert") {
                Text(
                    "Global number of times the clock display flashes 2% ↔ 100% brightness when a " +
                        "notification arrives (0 = off). Brightness is switched to manual during the " +
                        "blink and the clock's previous brightness and mode are restored afterwards. " +
                        "Each app can override this in its own settings.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = blinkCountText,
                    onValueChange = { blinkCountText = it.filter { c -> c.isDigit() } },
                    label = { Text("Blinks per alert (0 = off, max ${Routing.MAX_BLINKS})") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        item {
            SectionCard("Backup & restore") {
                Text(
                    "Exports all settings and devices (SSID lists, per-app icons/renotify/blink, app selections) " +
                        "to one JSON file. Delivery history is not included.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Warning: the export file contains device tokens in plain text. " +
                        "Keep it private — anyone with the file can control your clocks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { showExportWarning = true },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Export settings to JSON file") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        openDocumentLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Import settings from JSON file") }
            }
        }

        item {
            SectionCard("Battery") {
                StatusRow(batteryIgnoring, "Battery optimization") {
                    if (batteryIgnoring) "Unrestricted — exempt from battery optimization"
                    else "Restricted — Android may kill the app in the background"
                }
                if (!batteryIgnoring) {
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = onRequestBatteryExemption, modifier = Modifier.fillMaxWidth()) {
                        Text("Request unrestricted battery")
                    }
                }
            }
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error!!, color = MaterialTheme.colorScheme.error)
            }
        }

        item {
            Button(
                onClick = {
                    val repeat = soundRepeat.toIntOrNull()
                    val cyclesValue = cycles.toIntOrNull()
                    val blinkValue = blinkCountText.toIntOrNull()
                    error = when {
                        repeat == null || repeat < 1 -> "Sound repeat must be a number ≥ 1"
                        cyclesValue == null || cyclesValue !in 0..99 -> "Cycles must be between 0 and 99"
                        blinkValue == null || blinkValue !in 0..Routing.MAX_BLINKS ->
                            "Blinks per alert must be between 0 and ${Routing.MAX_BLINKS}"
                        else -> null
                    }
                    if (error == null) {
                        onSave(
                            settings.copy(
                                priorityMode = priorityMode.name,
                                defaultIcon = icon.trim(),
                                soundId = soundId.trim(),
                                soundRepeat = repeat!!,
                                cycles = cyclesValue!!,
                                includeAppName = includeAppName,
                                dismissOnRemoval = dismissOnRemoval,
                                ignoreSsidRouting = ignoreSsid,
                                blinkCount = blinkValue!!,
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save settings") }
        }
    }

    if (showExportWarning) {
        AlertDialog(
            onDismissRequest = { showExportWarning = false },
            title = { Text("Export with plain-text tokens?") },
            text = {
                Text(
                    "The JSON file will contain your LaMetric device tokens in plain text so the " +
                        "backup can be restored on any phone. Store the file somewhere private and " +
                        "delete it when you no longer need it.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showExportWarning = false
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                        .format(Date(System.currentTimeMillis()))
                    createDocumentLauncher.launch("lanotify-adv-settings-$stamp.json")
                }) { Text("Export file") }
            },
            dismissButton = {
                TextButton(onClick = { showExportWarning = false }) { Text("Cancel") }
            },
        )
    }

    pendingImport?.let { parsed ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Replace all settings?") },
            text = {
                Text(
                    "Import ${parsed.devices.size} device(s)" +
                        if (parsed.devices.isNotEmpty()) {
                            " (${parsed.devices.joinToString { it.name }})"
                        } else {
                            ""
                        } +
                        " and the settings from this file, replacing everything currently stored. " +
                        "Imported tokens are re-encrypted on this device.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            onImportParsed(parsed)
                            onMessage("Imported ${parsed.devices.size} device(s) and settings")
                        } catch (e: Exception) {
                            onMessage("Import failed: ${e.message}")
                        }
                        pendingImport = null
                    }
                }) { Text("Replace all") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun PriorityOption(selected: Boolean, label: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun SettingSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        Switch(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

// ---------------------------------------------------------------------------
// Shared bits
// ---------------------------------------------------------------------------

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun StatusRow(granted: Boolean, label: String, detail: () -> String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(if (granted) Color(0xFF0B6E4F) else MaterialTheme.colorScheme.error),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (granted) "✓" else "!", color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(label, fontWeight = FontWeight.SemiBold)
            Text(detail(), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun isNotificationAccessEnabled(context: Context): Boolean {
    val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        ?: return false
    return enabled.split(":").any { it.startsWith(context.packageName) }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(millis))
