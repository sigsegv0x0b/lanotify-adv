package app.lanotify.adv.battery

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Battery-optimization exemption helpers.
 *
 * The notification listener service is system-bound and normally survives,
 * but aggressive OEM/app-standby killing can still stop the process before it
 * forwards a notification. Asking the user for an exemption via the system
 * dialog (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`) is the stock fix.
 */
object BatteryExemption {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val manager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return manager.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * Shows the system "allow app to run in background / ignore battery
     * optimization" dialog for this app. Returns true if a dialog/activity was
     * launched (dialog intent first, optimization-settings list as fallback).
     */
    fun requestExemption(context: Context): Boolean {
        val dialogIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(dialogIntent)
            return true
        } catch (_: ActivityNotFoundException) {
            // fall through
        } catch (_: Exception) {
            // fall through
        }
        val settingsIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        return try {
            context.startActivity(settingsIntent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
