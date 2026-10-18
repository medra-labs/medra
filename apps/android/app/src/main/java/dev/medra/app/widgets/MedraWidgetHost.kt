package dev.medra.app.widgets

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.settings.WidgetSpan
import dev.medra.app.ui.home.HomeItem
import dev.medra.app.ui.home.HostedWidgets
import kotlin.math.ceil
import kotlinx.coroutines.launch

/**
 * Medra's home as a host of widgets, its own and other apps'. The host draws them only while Medra is in front
 * ([start], [stop]). Ids it allocates and no longer needs are given back with [release].
 */
object MedraWidgetHost : HostedWidgets {
  const val HOST_ID = 0x4D45
  const val CONFIGURE_REQUEST = 0x4D46

  private var host: AppWidgetHost? = null
  private var appContext: Context? = null
  /** Called with the result of another app's configuration screen, which comes back through the activity. */
  internal var onConfigured: ((Boolean) -> Unit)? = null

  fun init(context: Context) {
    if (host != null) return
    appContext = context.applicationContext
    host = AppWidgetHost(context.applicationContext, HOST_ID)
  }

  fun host(context: Context): AppWidgetHost { init(context); return host!! }

  fun manager(context: Context): AppWidgetManager = AppWidgetManager.getInstance(context.applicationContext)

  fun start(context: Context) { runCatching { host(context).startListening() } }

  fun stop() { runCatching { host?.stopListening() } }

  override fun alive(): Set<Int>? {
    val h = host ?: return null
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    val m = appContext?.let(::manager) ?: return null
    // An id the host allocated whose widget the system no longer has (its app was uninstalled) is not alive.
    return runCatching { h.appWidgetIds.filterTo(HashSet()) { m.getAppWidgetInfo(it) != null } }.getOrNull()
  }

  override fun release(widgetId: Int) {
    runCatching { host?.deleteAppWidgetId(widgetId) }
    appContext?.let { WidgetData.forget(it, widgetId) }
  }

  fun createView(context: Context, widgetId: Int): AppWidgetHostView? {
    val info = manager(context).getAppWidgetInfo(widgetId) ?: return null
    return runCatching { host(context).createView(context.applicationContext, widgetId, info) }.getOrNull()
  }

  /** Tells the widget the room it has on the home, in dp, so Glance (SizeMode.Exact) lays it out for that size. */
  fun size(view: AppWidgetHostView, widthDp: Float, heightDp: Float) {
    runCatching {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) view.updateAppWidgetSize(Bundle(), listOf(SizeF(widthDp, heightDp)))
      else @Suppress("DEPRECATION") view.updateAppWidgetSize(null, widthDp.toInt(), heightDp.toInt(), widthDp.toInt(), heightDp.toInt())
    }
  }

  /** The other apps' widgets this phone has, by app name then label. Medra's own are left out: they are offered first, by name. */
  fun othersInstalled(context: Context): List<AppWidgetProviderInfo> =
    runCatching { manager(context).installedProviders }.getOrDefault(emptyList())
      .filter { it.provider.packageName != context.packageName }
      .sortedWith(compareBy({ it.provider.packageName }, { it.loadLabel(context.packageManager) }))
}

/** Medra's own widgets, as components. */
object MedraWidgets {
  fun ask(context: Context) = ComponentName(context, AskWidgetReceiver::class.java)

  fun day(context: Context) = ComponentName(context, DayWidgetReceiver::class.java)

  fun app(context: Context) = ComponentName(context, MedraAppWidgetReceiver::class.java)
}

/** How many places of the home another app's widget asks for: its target cells when it says them, or its minimum size in places. */
fun spanFor(targetColumns: Int, targetRows: Int, minWidthDp: Float, minHeightDp: Float, settings: WidgetSettings, columns: Int, rows: Int): WidgetSpan {
  val w = if (targetColumns > 0) targetColumns else ceil(minWidthDp / settings.cellDp.coerceAtLeast(1)).toInt()
  val h = if (targetRows > 0) targetRows else ceil(minHeightDp / settings.cellDp.coerceAtLeast(1)).toInt()
  return WidgetSpan(w.coerceIn(1, columns.coerceAtLeast(1)), h.coerceIn(1, rows.coerceAtLeast(1)))
}

/** A widget to put on Medra's home: which provider, the Medra app it shows (for an app widget) and the places it takes. */
data class WidgetAsk(val provider: ComponentName, val span: WidgetSpan, val app: String? = null)

/**
 * Puts widgets on Medra's home. The first time, the system asks the person to let Medra place widgets (bind); after that a
 * widget is placed at once. Another app's widget that has a configuration screen opens it, and is placed only if the person
 * finishes it. [onPlaced] gets the item to put on the home; [onFailed] says it did not happen.
 */
class WidgetPlacer internal constructor(private val start: (WidgetAsk) -> Unit) {
  fun place(ask: WidgetAsk) = start(ask)
}

@Composable
fun rememberWidgetPlacer(onPlaced: (HomeItem.Widget) -> Unit, onFailed: () -> Unit): WidgetPlacer {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val placed by rememberUpdatedState(onPlaced)
  val failed by rememberUpdatedState(onFailed)
  val pending = remember { arrayOfNulls<Pair<Int, WidgetAsk>>(1) }

  fun finish(id: Int, ask: WidgetAsk) {
    pending[0] = null
    val item = HomeItem.Widget(id, ask.provider.flattenToString(), ask.span.columns, ask.span.rows, ask.app)
    if (ask.app != null) scope.launch { WidgetAttach.attach(context.applicationContext, id, ask.app) }
    else WidgetRefresh.reconsider(context.applicationContext, now = true)
    placed(item)
  }

  fun cancel(id: Int) {
    pending[0] = null
    MedraWidgetHost.release(id)
    failed()
  }

  fun configure(id: Int, ask: WidgetAsk) {
    val info = MedraWidgetHost.manager(context).getAppWidgetInfo(id)
    // Medra's own app widget needs no screen here: the app it shows is already known.
    if (info?.configure == null || ask.provider.packageName == context.packageName) { finish(id, ask); return }
    val activity = context as? Activity
    if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) { finish(id, ask); return }
    MedraWidgetHost.onConfigured = { ok -> MedraWidgetHost.onConfigured = null; if (ok) finish(id, ask) else cancel(id) }
    runCatching { MedraWidgetHost.host(context).startAppWidgetConfigureActivityForResult(activity, id, 0, MedraWidgetHost.CONFIGURE_REQUEST, null) }
      .onFailure { MedraWidgetHost.onConfigured = null; finish(id, ask) }
  }

  val bind = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
    val (id, ask) = pending[0] ?: return@rememberLauncherForActivityResult
    if (result.resultCode == Activity.RESULT_OK) configure(id, ask) else cancel(id)
  }

  return remember {
    WidgetPlacer { ask ->
      val host = MedraWidgetHost.host(context)
      val id = runCatching { host.allocateAppWidgetId() }.getOrNull()
      if (id == null) { failed(); return@WidgetPlacer }
      pending[0] = id to ask
      val bound = runCatching { MedraWidgetHost.manager(context).bindAppWidgetIdIfAllowed(id, ask.provider) }.getOrDefault(false)
      if (bound) configure(id, ask)
      else {
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, ask.provider)
        runCatching { bind.launch(intent) }.onFailure { cancel(id) }
      }
    }
  }
}
