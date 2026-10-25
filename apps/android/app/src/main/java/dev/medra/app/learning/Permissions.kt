package dev.medra.app.learning

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * How Android grants each [PhonePermission], read and asked for in one place. Usage and notification access are special
 * access, given in the system's settings; the calendar is a runtime question; location in the background is two questions,
 * where it is asked first and then "all the time" (on Android 11 and later the second opens the system's page for it).
 */
object Permissions {
  fun granted(context: Context): Set<PhonePermission> = PhonePermission.entries.filter { granted(context, it) }.toSet()

  fun granted(context: Context, permission: PhonePermission): Boolean = when (permission) {
    PhonePermission.UsageAccess -> usageAccess(context)
    PhonePermission.NotificationAccess -> NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    PhonePermission.ReadCalendar -> has(context, Manifest.permission.READ_CALENDAR)
    PhonePermission.BackgroundLocation ->
      has(context, Manifest.permission.ACCESS_FINE_LOCATION) && (Build.VERSION.SDK_INT < 29 || has(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    // Before Android 12 a device's name needs only the install-time Bluetooth permission.
    PhonePermission.NearbyDevices -> Build.VERSION.SDK_INT < 31 || has(context, Manifest.permission.BLUETOOTH_CONNECT)
    PhonePermission.None -> true
  }

  /** The next thing to ask for [permission], or null when it is granted. */
  fun next(context: Context, permission: PhonePermission): Ask? {
    if (granted(context, permission)) return null
    return when (permission) {
      PhonePermission.UsageAccess -> Ask.Screen(
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply { if (Build.VERSION.SDK_INT >= 29) data = Uri.parse("package:${context.packageName}") },
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
      )
      PhonePermission.NotificationAccess -> Ask.Screen(
        if (Build.VERSION.SDK_INT >= 30) {
          Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(context, MedraNotificationListener::class.java).flattenToString())
        } else Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
      )
      PhonePermission.ReadCalendar -> Ask.Runtime(listOf(Manifest.permission.READ_CALENDAR))
      PhonePermission.BackgroundLocation ->
        if (!has(context, Manifest.permission.ACCESS_FINE_LOCATION)) Ask.Runtime(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        else Ask.Runtime(listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
      PhonePermission.NearbyDevices -> if (Build.VERSION.SDK_INT >= 31) Ask.Runtime(listOf(Manifest.permission.BLUETOOTH_CONNECT)) else null
      PhonePermission.None -> null
    }
  }

  private fun has(context: Context, name: String) = ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED

  private fun usageAccess(context: Context): Boolean {
    val ops = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    @Suppress("DEPRECATION")
    val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
      else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
    return mode == AppOpsManager.MODE_ALLOWED
  }
}

/** One step of asking for a permission: a system question with these names, or a page of the system's settings ([fallback] when [intent] has no page on this phone). */
sealed interface Ask {
  data class Runtime(val names: List<String>) : Ask
  data class Screen(val intent: Intent, val fallback: Intent) : Ask
}
