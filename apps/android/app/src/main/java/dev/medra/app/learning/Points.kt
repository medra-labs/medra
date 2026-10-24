package dev.medra.app.learning

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.os.Build
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Location points (`points`): while [mayCollect] lets them run, the phone keeps one location request, at balanced power
 * every `pointsIntervalMinutes`, which Android answers through [PointsReceiver] even with Medra closed. The points wait in
 * [SignalKeep] until the batch takes them. Google's fused provider is used when Play services is there, the platform's own
 * otherwise. [follow] is called by every sync, so a restart or an update asks again.
 */
object PointsRequest {
  private const val CODE = 0x9017

  @SuppressLint("MissingPermission")
  fun follow(context: Context, on: Boolean) {
    val app = context.applicationContext
    val intent = pending(app)
    val play = runCatching { GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) == ConnectionResult.SUCCESS }.getOrDefault(false)
    val fused = if (play) runCatching { LocationServices.getFusedLocationProviderClient(app) }.getOrNull() else null
    val platform = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    if (!on || !Permissions.granted(app, PhonePermission.BackgroundLocation)) {
      runCatching { fused?.removeLocationUpdates(intent) }
      runCatching { platform?.removeUpdates(intent) }
      return
    }
    val s = Collectors.settings
    val every = s.pointsIntervalMinutes.coerceAtLeast(1) * 60_000L
    if (fused != null) {
      val request = LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, every)
        .setMinUpdateIntervalMillis(every / 2)
        .setMaxUpdateDelayMillis(maxOf(every, s.pointsMaxDelayMinutes * 60_000L))
        .build()
      runCatching { fused.requestLocationUpdates(request, intent) }
    } else if (platform != null) {
      val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { runCatching { platform.isProviderEnabled(it) }.getOrDefault(false) } ?: return
      runCatching { platform.requestLocationUpdates(provider, every, 0f, intent) }
    }
  }

  // Explicit, to Medra's own receiver; mutable because the location system fills in the result.
  private fun pending(context: Context): PendingIntent =
    PendingIntent.getBroadcast(
      context, CODE, Intent(context, PointsReceiver::class.java).setAction(ACTION),
      PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )

  const val ACTION = "dev.medra.app.learning.POINTS"
}

/** Hears the points Android hands over and keeps them for the next batch, asking [mayCollect] again for each delivery. */
class PointsReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != PointsRequest.ACTION) return
    val keep = SignalKeep(context)
    if (!mayCollect(SignalKind.Points, keep.server, Permissions.granted(context))) {
      PointsRequest.follow(context, false)
      return
    }
    val found: List<Location> = LocationResult.extractResult(intent)?.locations
      ?: listOfNotNull(
        @Suppress("DEPRECATION")
        intent.getParcelableExtra<Location>(LocationManager.KEY_LOCATION_CHANGED),
      )
    val points = keptPoints(found.map { Point(it.time.takeIf { t -> t > 0 } ?: System.currentTimeMillis(), it.latitude, it.longitude, if (it.hasAccuracy()) it.accuracy else null) }, Collectors.settings.pointsMaxAccuracyMeters)
    if (points.isNotEmpty()) keep.heardPoints(points, Collectors.settings.pointsKept)
  }
}

/** The points worth keeping: a point less accurate than [maxAccuracy] metres says too little of where the phone was. */
fun keptPoints(points: List<Point>, maxAccuracy: Float): List<Point> = points.filter { (it.accuracy ?: 0f) <= maxAccuracy }
