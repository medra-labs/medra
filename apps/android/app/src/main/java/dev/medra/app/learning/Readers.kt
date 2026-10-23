package dev.medra.app.learning

import android.annotation.SuppressLint
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** What Android gives the collectors. Each read is guarded: a permission taken away between two reads gives nothing, not a crash. */
object Readers {
  /** The screen's changes in the usage history between [from] and [to] (Android 9 and later; nothing before). */
  fun screenHistory(context: Context, from: Long, to: Long): List<ScreenChange> {
    if (Build.VERSION.SDK_INT < 28) return emptyList()
    val out = mutableListOf<ScreenChange>()
    events(context, from, to) { e ->
      when (e.eventType) {
        UsageEvents.Event.SCREEN_INTERACTIVE -> out += ScreenChange(e.timeStamp, true)
        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> out += ScreenChange(e.timeStamp, false)
      }
    }
    return out
  }

  /** Apps coming to the foreground and leaving it between [from] and [to]. */
  fun appMoves(context: Context, from: Long, to: Long): List<AppMove> {
    val out = mutableListOf<AppMove>()
    @Suppress("DEPRECATION")
    events(context, from, to) { e ->
      when (e.eventType) {
        UsageEvents.Event.MOVE_TO_FOREGROUND -> out += AppMove(e.packageName, e.timeStamp, true)
        UsageEvents.Event.MOVE_TO_BACKGROUND -> out += AppMove(e.packageName, e.timeStamp, false)
      }
    }
    return out
  }

  private inline fun events(context: Context, from: Long, to: Long, each: (UsageEvents.Event) -> Unit) {
    val usage = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return
    val found = runCatching { usage.queryEvents(from, to) }.getOrNull() ?: return
    val event = UsageEvents.Event()
    while (found.hasNextEvent()) {
      found.getNextEvent(event)
      each(event)
    }
  }

  /** The phone's home screens (launchers): time on the home is not an app habit. */
  fun homes(context: Context): Set<String> =
    runCatching {
      val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
      context.packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())

  /** An app's name as the phone shows it, or null. */
  fun label(context: Context, app: String): String? =
    runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(app, 0)).toString() }.getOrNull()

  /** The calendar's events that overlap [from] to [to], one per occurrence (a repeating event's id carries its start). */
  fun calendar(context: Context, from: Long, to: Long): List<CalendarEvent> {
    if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return emptyList()
    val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, from); ContentUris.appendId(it, to) }.build()
    val columns = arrayOf(
      CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
      CalendarContract.Instances.TITLE, CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
    )
    val out = mutableListOf<CalendarEvent>()
    runCatching {
      context.contentResolver.query(uri, columns, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
        while (c.moveToNext()) {
          val begin = c.getLong(1)
          out += CalendarEvent("${c.getLong(0)}-$begin", begin, c.getLong(2), c.getInt(3) == 1, c.getString(4), c.getString(5))
        }
      }
    }
    return out
  }

  /**
   * One location fix: from Google's fused provider at balanced power when Play services is there, or else from the
   * platform's own provider (Android 11 and later ask it for a fresh one, older ones give the last known).
   */
  @SuppressLint("MissingPermission")
  suspend fun fix(context: Context, timeoutMillis: Long = 30_000, maxAgeMillis: Long = 30 * 60_000L): Fix? {
    if (!Permissions.granted(context, PhonePermission.BackgroundLocation)) return null
    val play = runCatching { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS }.getOrDefault(false)
    // A fresh fix when one comes in time; otherwise the last one known, if it is recent enough to say where the phone is.
    val found: Location? = withTimeoutOrNull(timeoutMillis) { if (play) fused(context) else platform(context) }
      ?: last(context, play)?.takeIf { System.currentTimeMillis() - it.time <= maxAgeMillis }
    return found?.let { Fix(it.time.takeIf { t -> t > 0 } ?: System.currentTimeMillis(), it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else 0f) }
  }

  @SuppressLint("MissingPermission")
  private suspend fun last(context: Context, play: Boolean): Location? =
    if (play) withTimeoutOrNull(5_000) {
      suspendCancellableCoroutine { done ->
        runCatching {
          LocationServices.getFusedLocationProviderClient(context).lastLocation
            .addOnSuccessListener { if (done.isActive) done.resume(it) }
            .addOnFailureListener { if (done.isActive) done.resume(null) }
        }.onFailure { if (done.isActive) done.resume(null) }
      }
    } else (context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.let { m ->
      listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).mapNotNull { runCatching { m.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    }

  @SuppressLint("MissingPermission")
  private suspend fun fused(context: Context): Location? = suspendCancellableCoroutine { done ->
    val token = CancellationTokenSource()
    done.invokeOnCancellation { token.cancel() }
    runCatching {
      LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, token.token)
        .addOnSuccessListener { if (done.isActive) done.resume(it) }
        .addOnFailureListener { if (done.isActive) done.resume(null) }
    }.onFailure { if (done.isActive) done.resume(null) }
  }

  @SuppressLint("MissingPermission")
  private suspend fun platform(context: Context): Location? {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) } ?: return null
    if (Build.VERSION.SDK_INT >= 30) {
      return suspendCancellableCoroutine { done ->
        val signal = android.os.CancellationSignal()
        done.invokeOnCancellation { signal.cancel() }
        runCatching { manager.getCurrentLocation(provider, signal, ContextCompat.getMainExecutor(context)) { if (done.isActive) done.resume(it) } }
          .onFailure { if (done.isActive) done.resume(null) }
      }
    }
    return runCatching { manager.getLastKnownLocation(provider) }.getOrNull()
  }
}
