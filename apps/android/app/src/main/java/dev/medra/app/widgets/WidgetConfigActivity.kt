package dev.medra.app.widgets

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.Connection
import dev.medra.app.data.MedraApp
import dev.medra.app.data.Reach
import dev.medra.app.ui.connection.ConnectionLine
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.theme.MedraTheme
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.apps.MiniAppIcon
import dev.medra.app.ui.motion.ProvideMotion
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.rich.EmptyState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Ties a widget to one of the person's apps and draws it: the backend turns the app's widget on, and its snapshot is read. */
object WidgetAttach {
  suspend fun attach(context: Context, widgetId: Int, app: String, client: MedraAppsClient = MedraAppsClient()) {
    WidgetData.setAppFor(context, widgetId, app)
    // Turning the widget on gives the app its widget program; offline, the widget waits and the next refresh tries again.
    client.state(app, widget = true)
    client.get(app)?.let { WidgetData.putFace(context, WidgetSync.faceOf(context, it)) }
    WidgetSync.updateApps(context)
    WidgetRefresh.reconsider(context)
  }
}

/**
 * Asks the launcher to pin a Medra widget, when Medra is not the home screen. The launcher asks the person; once the widget
 * is placed, [PinnedReceiver] hears its id and ties it to [app].
 */
object WidgetPin {
  const val EXTRA_APP = "dev.medra.app.widget.APP"

  fun supported(context: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported

  fun request(context: Context, provider: Class<*>, app: String? = null): Boolean {
    if (!supported(context)) return false
    val callback = Intent(context, PinnedReceiver::class.java).apply { app?.let { putExtra(EXTRA_APP, it) } }
    val pending = PendingIntent.getBroadcast(context, app?.hashCode() ?: provider.name.hashCode(), callback, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    return runCatching { AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context, provider), null, pending) }.getOrDefault(false)
  }

  /** Whether Medra is the home screen the system opens now. */
  fun medraIsHome(context: Context): Boolean {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName
  }
}

/** Hears that a pinned widget was placed, and ties it to the app it was asked for. */
class PinnedReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
    val app = intent.getStringExtra(WidgetPin.EXTRA_APP)?.takeIf { validAppId(it) }
    val pending = goAsync()
    CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
      try {
        if (app != null) WidgetAttach.attach(context.applicationContext, id, app) else WidgetRefresh.reconsider(context.applicationContext, now = true)
      } finally {
        pending.finish()
      }
    }
  }
}


/**
 * Picks which of the person's apps a widget shows: opened by a launcher when the widget is placed, or from the widget
 * itself when it has none yet. Cancelling leaves the widget out (the launcher removes it).
 */
class WidgetConfigActivity : ComponentActivity() {
  private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    setResult(Activity.RESULT_CANCELED, result())
    if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
    enableEdgeToEdge()
    setContent {
      MedraTheme {
        ProvideMotion {
          Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val client = remember { MedraAppsClient() }
            var apps by remember { mutableStateOf<List<MedraApp>?>(null) }
            var failed by remember { mutableStateOf(false) }
            var attempt by remember { mutableIntStateOf(0) }
            var saving by remember { mutableStateOf(false) }
            val reach by remember { Connection.shared().state }.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()
            // The server came back: the list is read again with no tap.
            LaunchedEffect(Unit) { Connection.shared().recovered.collect { attempt++ } }
            LaunchedEffect(attempt) {
              failed = false
              val list = client.list()
              if (list == null) failed = true else apps = list.filter { !it.paused } + list.filter { it.paused }
            }
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
              Text(stringResource(R.string.widget_pick_title), style = MaterialTheme.typography.titleLarge)
              ConnectionLine(onConnectAgain = { startActivity(android.content.Intent(this@WidgetConfigActivity, dev.medra.app.MainActivity::class.java)) })
              val list = apps
              when {
                failed -> if (reach !is Reach.Unreachable) EmptyState(stringResource(R.string.app_unreachable), Modifier.pressTone { attempt++ }, icon = "cloud-off", description = stringResource(R.string.agents_unreachable_hint))
                list == null -> StatusText(stringResource(R.string.widget_pick_loading), working = true)
                list.isEmpty() -> EmptyState(stringResource(R.string.widget_pick_none), icon = "layout-grid", description = stringResource(R.string.widget_pick_none_hint))
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  items(list, key = { it.id }) { app ->
                    Row(
                      Modifier.fillMaxWidth().pressTone(RoundedCornerShape(16.dp)) {
                        if (saving) return@pressTone
                        saving = true
                        scope.launch {
                          WidgetAttach.attach(applicationContext, widgetId, app.id, client)
                          setResult(Activity.RESULT_OK, result())
                          finish()
                        }
                      }.padding(12.dp),
                      verticalAlignment = Alignment.CenterVertically,
                      horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                      MiniAppIcon(app.icon, 40.dp, paused = app.paused, hue = app.hue)
                      Column(Modifier.weight(1f)) {
                        Text(app.name, style = MaterialTheme.typography.bodyLarge)
                        Text(app.templateName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                      }
                    }
                  }
                }
              }
              if (saving) StatusText(stringResource(R.string.widget_pick_saving), working = true)
            }
          }
        }
      }
    }
  }

  private fun result() = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

  companion object {
    /** Opens the picker for a widget that has no app yet, from the widget itself. */
    fun intent(context: Context, widgetId: Int): Intent =
      Intent(context, WidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        .setData(android.net.Uri.parse("medra-widget://pick/$widgetId")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  }
}
