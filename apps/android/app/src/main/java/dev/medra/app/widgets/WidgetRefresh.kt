package dev.medra.app.widgets

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.medra.app.settings.WidgetSettings
import java.util.concurrent.TimeUnit

/** Reads again what the day card and app widgets show. It never fails: a miss keeps the snapshot. */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    runCatching { WidgetSync.refreshAll(applicationContext) }
    return Result.success()
  }
}

/** Starts, keeps or stops the periodic refresh, from how many widgets there are now. */
object WidgetRefresh {
  private const val PERIODIC = "medra-widgets"
  private const val ONCE = "medra-widgets-now"

  fun reconsider(context: Context, settings: WidgetSettings = WidgetSettings(), now: Boolean = false) {
    val work = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
    val plan = refreshPlan(widgetCount(context, DayWidgetReceiver::class.java), widgetCount(context, MedraAppWidgetReceiver::class.java), settings)
    val constraints = Constraints.Builder().setRequiredNetworkType(if (settings.refreshNeedsNetwork) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED).build()
    when (plan) {
      RefreshPlan.None -> work.cancelUniqueWork(PERIODIC)
      is RefreshPlan.Periodic -> {
        val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(plan.minutes.toLong(), TimeUnit.MINUTES).setConstraints(constraints).build()
        work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
        if (now) once(context)
      }
    }
  }

  /** One refresh as soon as it can run, such as for a widget just put on a home screen. */
  fun once(context: Context) {
    val request = OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build()
    runCatching { WorkManager.getInstance(context).enqueueUniqueWork(ONCE, ExistingWorkPolicy.REPLACE, request) }
  }
}
