package dev.medra.app.routines

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import dev.medra.app.data.Connection
import dev.medra.app.learning.Permissions
import dev.medra.app.learning.iso
import dev.medra.app.settings.RoutineWatchSettings
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * The phone's side of the routines' `place`, `phone` and `notification` triggers (docs/PLATFORM.md, "The phone watches
 * only what is asked"). It reads what to watch from the server (`GET /routines/watch`), registers that and nothing else
 * ([registrationsOf]: the geofences, the charging, unlock and Bluetooth receiver, the Wi-Fi callback, the notification
 * listener sending at once), and sends each change it hears at once (`POST /routines/fired`), outside the signals' batch.
 * A change that cannot go now waits on the phone and goes when the network is back ([RoutineFiredWorker]).
 *
 * The list is read again when the app starts or the server is reached again, on a push ("check now", which the server
 * sends when the list changes), every [RoutineWatchSettings.refreshMinutes] and after a restart, which also sets the
 * geofences again (Android drops them on a restart). Each read also tells the server the Android permissions the phone
 * has (`POST /routines/grants`), which `admit` reads.
 */
object RoutineWatch {
  private const val PREFS = "medra_routine_watch"
  private const val KEY_LIST = "list"
  private const val KEY_PENDING = "pending"
  private const val KEY_WIFI = "wifi_now"
  private const val KEY_UNLOCK_DAY = "unlock_day"
  private const val PERIODIC = "medra-routine-watch"
  private const val FLUSH = "medra-routine-fired"
  private const val GEOFENCES = 0x9018

  val settings = RoutineWatchSettings()
  private val json = Json { ignoreUnknownKeys = true }
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val sending = Mutex()
  @Volatile private var registered: Registrations? = null

  private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  /** The list last read from the server, or an empty one before the first read. */
  fun kept(context: Context): WatchList =
    prefs(context).getString(KEY_LIST, null)?.let { runCatching { json.decodeFromString(WatchList.serializer(), it) }.getOrNull() } ?: WatchList()

  /** Follows the list kept and reads it again, in the background: the app's start, the server reached again, a push. */
  fun start(context: Context) {
    val app = context.applicationContext
    follow(app, kept(app))
    scope.launch { refresh(app) }
    val work = runCatching { WorkManager.getInstance(app) }.getOrNull() ?: return
    val request = PeriodicWorkRequestBuilder<RoutineWatchWorker>(settings.refreshMinutes.toLong().coerceAtLeast(15), TimeUnit.MINUTES)
      .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
      .build()
    work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
  }

  fun refreshSoon(context: Context) {
    val app = context.applicationContext
    scope.launch { refresh(app) }
  }

  /** Tells the server the permissions the phone has, reads what to watch and follows it. False when the server could not be reached. */
  suspend fun refresh(context: Context): Boolean {
    val app = context.applicationContext
    val connection = runCatching { Connection.shared() }.getOrNull() ?: return false
    // The signals' permissions and what a phone step needs (PhoneStepRunner.grants), by the server's names.
    val granted = (Permissions.granted(app).map { it.id } + PhoneStepRunner.grants(app)).map { JsonPrimitive(it) }
    connection.request("POST", "/routines/grants", JsonObject(mapOf("granted" to JsonArray(granted))).toString())
    val reply = connection.request("GET", "/routines/watch") ?: return false
    if (reply.code !in 200..299) return false
    val list = runCatching { json.decodeFromString(WatchList.serializer(), reply.body) }.getOrNull() ?: return false
    prefs(app).edit().putString(KEY_LIST, json.encodeToString(WatchList.serializer(), list)).apply()
    follow(app, list)
    flushSoon(app)
    return true
  }

  /** Registers what [list] asks and Android allows, and lets go of the rest. Geofences are set again only when they changed, or [force]. */
  @Synchronized fun follow(context: Context, list: WatchList, force: Boolean = false) {
    val app = context.applicationContext
    val wanted = registrationsOf(list, Permissions.granted(app))
    val before = registered
    if (force || before == null || before.geofences != wanted.geofences) geofences(app, wanted.geofences)
    PhoneStateReceiver.follow(app, wanted)
    WifiWatch.follow(app, wanted.wifi)
    registered = wanted
  }

  // --- hearing ---------------------------------------------------------------------------------------------------------

  /** A change heard: sent at once when the list asks for it, kept to send again otherwise. */
  fun heard(context: Context, heard: Heard, atMillis: Long = System.currentTimeMillis()) {
    val app = context.applicationContext
    // A routine the phone runs by itself starts here, with no network (PhonePlanRunner.kt); the server takes the rest.
    runCatching { PhonePlanRunner.heard(app, heard, atMillis) }
    val body = firedOf(heard, kept(app), UUID.randomUUID().toString(), iso(atMillis), settings.titleMaxChars, settings.textMaxChars) ?: return
    enqueue(app, body)
    flushSoon(app)
  }

  /** Whether the notification listener should read a notification for the routines: an app the list names. */
  fun watchesApp(context: Context, app: String, label: String): Boolean = kept(context).let { list -> firedOf(Heard.Notice(app, label), list, "", "") != null }

  /** The unlock was the first of the day: remembered, and sent when it is. */
  fun unlocked(context: Context) {
    val today = LocalDate.now().toString()
    val prefs = prefs(context)
    if (!firstUnlockToday(prefs.getString(KEY_UNLOCK_DAY, null), today)) return
    prefs.edit().putString(KEY_UNLOCK_DAY, today).apply()
    heard(context, Heard.Unlock)
  }

  /** The Wi-Fi network the phone is on now ([name], null when none): leaving the last one and joining this one are each a change. */
  fun onWifi(context: Context, name: String?) {
    val prefs = prefs(context)
    val before = prefs.getString(KEY_WIFI, null)
    val changes = wifiChanges(before, name)
    if (changes.isEmpty()) return
    prefs.edit().apply { if (name == null) remove(KEY_WIFI) else putString(KEY_WIFI, name) }.apply()
    changes.forEach { heard(context, it) }
  }

  // --- sending ---------------------------------------------------------------------------------------------------------

  private fun pending(context: Context): List<JsonObject> =
    prefs(context).getString(KEY_PENDING, null)?.let { text -> runCatching { Json.parseToJsonElement(text).jsonArray.map { it.jsonObject } }.getOrNull() } ?: emptyList()

  private fun keepPending(context: Context, waiting: List<JsonObject>) {
    prefs(context).edit().putString(KEY_PENDING, JsonArray(waiting).toString()).apply()
  }

  @Synchronized private fun enqueue(context: Context, body: JsonObject) = keepPending(context, queued(pending(context), body, settings.pendingMax))

  @Synchronized private fun drop(context: Context, id: String) = keepPending(context, pending(context).filterNot { (it["id"] as? JsonPrimitive)?.content == id })

  private fun flushSoon(context: Context) {
    scope.launch { if (!flush(context)) later(context) }
  }

  /** Sends every change waiting, oldest first. A change the server refused is not sent again. False when one could not go. */
  suspend fun flush(context: Context): Boolean = sending.withLock {
    val connection = runCatching { Connection.shared() }.getOrNull() ?: return@withLock false
    for (body in pending(context)) {
      val id = (body["id"] as? JsonPrimitive)?.content ?: continue
      val millis = settings.sendTimeoutSeconds * 1000
      val reply = connection.request("POST", "/routines/fired", body.toString(), millis, millis)
      if (reply == null || reply.code >= 500 || reply.code == 429) return@withLock false
      drop(context, id)
    }
    true
  }

  private fun later(context: Context) {
    val work = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
    val request = OneTimeWorkRequestBuilder<RoutineFiredWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
    work.enqueueUniqueWork(FLUSH, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
  }

  // --- geofences -------------------------------------------------------------------------------------------------------

  // Explicit, to Medra's own receiver; mutable because the location system fills in the event.
  private fun geofenceIntent(context: Context): PendingIntent =
    PendingIntent.getBroadcast(
      context, GEOFENCES, Intent(context, GeofenceReceiver::class.java).setAction(GeofenceReceiver.ACTION),
      PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )

  @SuppressLint("MissingPermission")
  private fun geofences(context: Context, places: List<WatchedPlace>) {
    val play = runCatching { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS }.getOrDefault(false)
    if (!play) return
    val client = runCatching { LocationServices.getGeofencingClient(context) }.getOrNull() ?: return
    val intent = geofenceIntent(context)
    runCatching { client.removeGeofences(intent) }
    if (places.isEmpty()) return
    val fences = places.map {
      Geofence.Builder()
        .setRequestId(it.id)
        .setCircularRegion(it.lat, it.lon, it.radiusM.toFloat())
        .setExpirationDuration(Geofence.NEVER_EXPIRE)
        .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
        .setNotificationResponsiveness(settings.geofenceResponsivenessSeconds * 1000)
        .build()
    }
    // No initial trigger: being there already when the list is read is not arriving.
    val request = GeofencingRequest.Builder().setInitialTrigger(0).addGeofences(fences).build()
    runCatching { client.addGeofences(request, intent) }
  }
}

/** Arriving at or leaving a watched place, as the location system tells it. Only Medra's own pending intent reaches it. */
class GeofenceReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != ACTION) return
    val event = GeofencingEvent.fromIntent(intent) ?: return
    if (event.hasError()) return
    val arrived = when (event.geofenceTransition) {
      Geofence.GEOFENCE_TRANSITION_ENTER -> true
      Geofence.GEOFENCE_TRANSITION_EXIT -> false
      else -> return
    }
    val at = event.triggeringLocation?.time?.takeIf { it > 0 } ?: System.currentTimeMillis()
    event.triggeringGeofences?.forEach { RoutineWatch.heard(context, Heard.Place(it.requestId, arrived), at) }
  }

  companion object {
    const val ACTION = "dev.medra.app.routines.GEOFENCE"
  }
}

/**
 * Charging, the unlock and Bluetooth, heard while Medra's process lives, which for a launcher is most of the time. Android
 * delivers charging and the unlock only to a receiver registered at run time. Registered only for what the list asks.
 */
object PhoneStateReceiver : BroadcastReceiver() {
  private var actions: Set<String> = emptySet()

  @Synchronized fun follow(context: Context, wanted: Registrations) {
    val next = buildSet {
      if (wanted.charging) { add(Intent.ACTION_POWER_CONNECTED); add(Intent.ACTION_POWER_DISCONNECTED) }
      if (wanted.unlock) add(Intent.ACTION_USER_PRESENT)
      if (wanted.bluetooth) { add(BluetoothDevice.ACTION_ACL_CONNECTED); add(BluetoothDevice.ACTION_ACL_DISCONNECTED) }
    }
    if (next == actions) return
    if (actions.isNotEmpty()) runCatching { context.applicationContext.unregisterReceiver(this) }
    if (next.isNotEmpty()) {
      ContextCompat.registerReceiver(context.applicationContext, this, IntentFilter().apply { next.forEach { addAction(it) } }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }
    actions = next
  }

  @SuppressLint("MissingPermission")
  override fun onReceive(context: Context, intent: Intent) {
    when (intent.action) {
      Intent.ACTION_POWER_CONNECTED -> RoutineWatch.heard(context, Heard.Charging(true))
      Intent.ACTION_POWER_DISCONNECTED -> RoutineWatch.heard(context, Heard.Charging(false))
      Intent.ACTION_USER_PRESENT -> RoutineWatch.unlocked(context)
      BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
        val device = deviceOf(intent)
        // The name needs nearby devices on Android 12 and later; taken away meanwhile, nothing is sent.
        val name = runCatching { device?.name }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        RoutineWatch.heard(context, Heard.Bluetooth(name, intent.action == BluetoothDevice.ACTION_ACL_CONNECTED))
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun deviceOf(intent: Intent): BluetoothDevice? =
    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) else intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
}

/** The Wi-Fi network the phone is on, followed while the list names one. Its name needs location on Android. */
object WifiWatch {
  private var callback: ConnectivityManager.NetworkCallback? = null

  @Synchronized fun follow(context: Context, on: Boolean) {
    val app = context.applicationContext
    val manager = app.getSystemService(ConnectivityManager::class.java) ?: return
    if (on == (callback != null)) return
    if (!on) {
      callback?.let { runCatching { manager.unregisterNetworkCallback(it) } }
      callback = null
      return
    }
    var current: Network? = null
    fun named(network: Network, caps: NetworkCapabilities) {
      val raw = if (Build.VERSION.SDK_INT >= 31) (caps.transportInfo as? WifiInfo)?.ssid else olderSsid(app)
      val name = ssidOf(raw) ?: return
      current = network
      RoutineWatch.onWifi(app, name)
    }
    val made = if (Build.VERSION.SDK_INT >= 31) {
      object : ConnectivityManager.NetworkCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO) {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = named(network, caps)
        override fun onLost(network: Network) { if (network == current) { current = null; RoutineWatch.onWifi(app, null) } }
      }
    } else {
      object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = named(network, caps)
        override fun onLost(network: Network) { if (network == current) { current = null; RoutineWatch.onWifi(app, null) } }
      }
    }
    val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
    if (runCatching { manager.registerNetworkCallback(request, made) }.isSuccess) callback = made
  }

  // Before Android 12 the network's own capabilities do not carry its name; the Wi-Fi manager's connection does.
  @Suppress("DEPRECATION")
  private fun olderSsid(context: Context): String? = context.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
}

/** Reads what to watch again, in the background. */
class RoutineWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    runCatching { RoutineWatch.refresh(applicationContext) }
    // The plan of the routines the phone runs by itself is read with the same pass, so its days ahead keep coming.
    runCatching { PhonePlanRunner.refresh(applicationContext) }
    return Result.success()
  }
}

/** Sends the changes that waited for the network. */
class RoutineFiredWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result = if (runCatching { RoutineWatch.flush(applicationContext) }.getOrDefault(false)) Result.success() else Result.retry()
}

/** After a restart or an update: Android dropped the geofences, so they are set again, and the list is read again. */
class RoutineWatchBootReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
    RoutineWatch.follow(context, RoutineWatch.kept(context), force = true)
    RoutineWatch.refreshSoon(context)
  }
}
