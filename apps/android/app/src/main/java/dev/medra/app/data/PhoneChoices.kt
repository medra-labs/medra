package dev.medra.app.data

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dev.medra.app.routines.ssidOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What a template's slot is picked from on the phone, by name (docs/PLATFORM.md, "Setting up without a terminal"): the
 * calendars on it, the Bluetooth devices paired with it, the Wi-Fi it is on, and a contact's name from the system's own
 * picker. Each answers an empty list when Android does not allow reading it; the slot then takes the name as it is written.
 */
object PhoneChoices {
  /** The names of the calendars on the phone, each once. */
  suspend fun calendars(context: Context): List<String> =
    withContext(Dispatchers.IO) {
      if (!granted(context, Manifest.permission.READ_CALENDAR)) return@withContext emptyList()
      val out = linkedSetOf<String>()
      runCatching {
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, arrayOf(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME), null, null, null)?.use { c ->
          while (c.moveToNext()) c.getString(0)?.takeIf { it.isNotBlank() }?.let(out::add)
        }
      }
      out.toList()
    }

  /** The names of the Bluetooth devices paired with the phone (Android 12 and later ask for nearby devices first). */
  @Suppress("MissingPermission")
  fun bluetooth(context: Context): List<String> {
    if (Build.VERSION.SDK_INT >= 31 && !granted(context, Manifest.permission.BLUETOOTH_CONNECT)) return emptyList()
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
    return runCatching { adapter.bondedDevices.mapNotNull { it.name?.takeIf(String::isNotBlank) }.distinct().sorted() }.getOrDefault(emptyList())
  }

  /** The name of the Wi-Fi the phone is on, when Android lets Medra read it (it needs the location permission). */
  @Suppress("DEPRECATION")
  fun wifi(context: Context): List<String> {
    if (!granted(context, Manifest.permission.ACCESS_FINE_LOCATION)) return emptyList()
    val raw = if (Build.VERSION.SDK_INT >= 31) {
      val manager = context.getSystemService(ConnectivityManager::class.java)
      val caps = manager?.activeNetwork?.let { manager.getNetworkCapabilities(it) }
      (caps?.takeIf { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }?.transportInfo as? WifiInfo)?.ssid
    } else context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
    return listOfNotNull(ssidOf(raw))
  }

  /** The name of the contact the system's picker answered with, or null. */
  fun contactName(context: Context, uri: Uri?): String? =
    uri?.let {
      runCatching {
        context.contentResolver.query(it, arrayOf(ContactsContract.Contacts.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
      }.getOrNull()?.takeIf(String::isNotBlank)
    }

  private fun granted(context: Context, permission: String): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
