package dev.medra.app.widgets

import dev.medra.app.ui.fields.micShown
import android.appwidget.AppWidgetManager
import android.content.Context
import dev.medra.app.ui.render.Lucide
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.background
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.medra.app.MainActivity
import dev.medra.app.R
import dev.medra.app.data.EntryOutcome
import dev.medra.app.data.MedraAppsClient
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.theme.DataDark
import dev.medra.app.theme.DataLight
import dev.medra.app.theme.GroundLight
import dev.medra.app.theme.InkDark
import dev.medra.app.theme.InkLight
import dev.medra.app.theme.InkSecondaryDark
import dev.medra.app.theme.InkSecondaryLight
import dev.medra.app.theme.RaisedDark
import dev.medra.app.theme.SurfaceDark
import dev.medra.app.theme.SurfaceLight
import dev.medra.app.ui.apps.AppChange
import dev.medra.app.ui.apps.AppChanges
import dev.medra.app.ui.render.scaleColor

/** The Medra tokens a widget draws with, light and dark: depth from tones, no shadows, no violet (no agent is at work here). */
internal object Tones {
  val surfaceDay = SurfaceLight
  val surfaceNight = SurfaceDark
  val trayDay = GroundLight
  val trayNight = RaisedDark
  val ink: ColorProvider = androidx.glance.color.ColorProvider(day = InkLight, night = InkDark)
  val inkSecondary: ColorProvider = androidx.glance.color.ColorProvider(day = InkSecondaryLight, night = InkSecondaryDark)
  val track: ColorProvider = androidx.glance.color.ColorProvider(day = GroundLight, night = RaisedDark)
  /** One data hue, for an amount such as the water in the glass: the `--data` of a free-form part. */
  val data: ColorProvider = androidx.glance.color.ColorProvider(day = DataLight, night = DataDark)
}

/** Where a tap on a widget takes the person in Medra. Each target is its own `medra://` link, so their pending intents differ. */
object WidgetLinks {
  const val SCHEME = LINK_SCHEME

  fun chat(context: Context) = open(context, "$SCHEME://chat")

  fun today(context: Context) = open(context, "$SCHEME://today")

  /** An app opens in its own task, the same one any other way in opens. */
  fun app(context: Context, id: String) = dev.medra.app.ui.apps.AppLaunch.intent(context, id)

  private fun open(context: Context, uri: String) =
    Intent(Intent.ACTION_VIEW, Uri.parse(uri), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
}

internal val settings = WidgetSettings()

@Composable
private fun Frame(onClick: Intent?, content: @Composable () -> Unit) {
  // The system's own widget corner where it has one (Android 12 and later), so the widget matches the others on the home.
  val rounded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) GlanceModifier.cornerRadius(android.R.dimen.system_app_widget_background_radius) else GlanceModifier.cornerRadius(settings.cornerDp.dp)
  val base = GlanceModifier.fillMaxSize().appWidgetBackground().background(Tones.surfaceDay, Tones.surfaceNight).then(rounded)
  Box(if (onClick != null) base.clickable(actionStartActivity(onClick)) else base, contentAlignment = Alignment.TopStart) { content() }
}

@Composable
internal fun Glyph(name: String, size: Int, tint: ColorProvider = Tones.ink) {
  val context = LocalContext.current
  // Drawn white from the whole Lucide set and tinted by the widget, so it follows the day and the night tone.
  val px = (size * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
  val bitmap = Lucide.bitmap(context, name, px, android.graphics.Color.WHITE, fallback = "layout-grid") ?: return
  Image(ImageProvider(bitmap), contentDescription = null, modifier = GlanceModifier.size(size.dp), colorFilter = ColorFilter.tint(tint))
}

@Composable
private fun UpdatedAt(updatedAt: Long, stale: Boolean) {
  val context = LocalContext.current
  if (!showsUpdatedAt(updatedAt, stale, System.currentTimeMillis(), settings)) return
  // A try to read it again failed: the snapshot stays, and the line says why it is old.
  Text(context.getString(if (stale) R.string.widget_offline_updated_at else R.string.widget_updated_at, DateFormat.getTimeFormat(context).format(updatedAt)), style = TextStyle(color = Tones.inkSecondary, fontSize = 12.sp), maxLines = 1)
}

/** The Ask bar: the same tray as the home's, a tap opens a new conversation. */
class AskWidget : GlanceAppWidget() {
  override val sizeMode: SizeMode = SizeMode.Exact

  override suspend fun provideGlance(context: Context, id: GlanceId) {
    provideContent {
      // One tray and nothing round it, like the home's own Ask bar: the widget's room around it stays clear.
      Box(GlanceModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
          GlanceModifier.fillMaxWidth().height(settings.askBarDp.dp).appWidgetBackground().background(Tones.surfaceDay, Tones.surfaceNight)
            .cornerRadius((settings.askBarDp / 2).dp).padding(start = 20.dp, end = 16.dp).clickable(actionStartActivity(WidgetLinks.chat(context))),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(context.getString(R.string.widget_ask_hint), GlanceModifier.defaultWeight(), style = TextStyle(color = Tones.inkSecondary, fontSize = 16.sp), maxLines = 1)
          if (micShown(true, context)) Glyph("mic", 20, Tones.inkSecondary)
        }
      }
    }
  }
}

/** Today's card, small: its icon, its title and one line. A tap opens the home's Today page. */
class DayWidget : GlanceAppWidget() {
  override val sizeMode: SizeMode = SizeMode.Exact

  override suspend fun provideGlance(context: Context, id: GlanceId) {
    provideContent {
      val version by WidgetData.version.collectAsState()
      val face = version.let { WidgetData.day(context) }
      Frame(WidgetLinks.today(context)) {
        Row(GlanceModifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
          Box(GlanceModifier.size(40.dp).background(Tones.trayDay, Tones.trayNight).cornerRadius(20.dp), contentAlignment = Alignment.Center) { Glyph(face?.icon ?: "sun", 20) }
          Spacer(GlanceModifier.width(12.dp))
          Column(GlanceModifier.defaultWeight()) {
            Text(face?.title ?: context.getString(R.string.widget_day_empty), style = TextStyle(color = Tones.ink, fontSize = 16.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            face?.text?.let { Text(it, style = TextStyle(color = Tones.inkSecondary, fontSize = 14.sp), maxLines = if (LocalSize.current.height > 100.dp) 3 else 1) }
            if (face != null) UpdatedAt(face.updatedAt, face.stale)
          }
        }
      }
    }
  }
}

/** One of the person's Medra apps: its icon and name, its main figure, and its button when it has one. */
class MedraAppWidget : GlanceAppWidget() {
  override val sizeMode: SizeMode = SizeMode.Exact

  override suspend fun provideGlance(context: Context, id: GlanceId) {
    val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
    provideContent {
      val version by WidgetData.version.collectAsState()
      val app = version.let { WidgetData.appFor(context, widgetId) }
      val face = app?.let { WidgetData.face(context, it) }
      when {
        app == null -> Frame(WidgetConfigActivity.intent(context, widgetId)) { Hint(context.getString(R.string.widget_choose_app), "layout-grid") }
        face == null -> Frame(WidgetLinks.app(context, app)) { Hint(context.getString(R.string.widget_app_waiting), "notebook-text") }
        else -> Frame(WidgetLinks.app(context, app)) { AppBody(face) }
      }
    }
  }
}

@Composable
private fun Hint(text: String, icon: String) {
  Column(GlanceModifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
    Glyph(icon, 24, Tones.inkSecondary)
    Spacer(GlanceModifier.height(8.dp))
    Text(text, style = TextStyle(color = Tones.inkSecondary, fontSize = 14.sp, textAlign = TextAlign.Center), maxLines = 3)
  }
}

/** The widget's button: logs the entry its program names, through the backend, and draws the answer. */
class LogFromWidget : ActionCallback {
  override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
    val app = parameters[App] ?: return
    val statement = parameters[Statement] ?: return
    val program = WidgetData.face(context, app)?.program ?: return
    val call = WidgetPrograms.press(context, program, statement) ?: return
    when (val outcome = MedraAppsClient().entry(call.copy(app = app))) {
      is EntryOutcome.Logged -> {
        WidgetData.putFace(context, WidgetSync.faceOf(context, outcome.detail))
        WidgetSync.updateApps(context)
        AppChanges.tell(AppChange.changed(app, outcome.detail))
      }
      // Offline or refused: the snapshot stays as it is, marked as old. No error on the home screen.
      else -> { WidgetData.markStale(context, app = app); WidgetSync.updateApps(context) }
    }
  }

  companion object {
    val App = ActionParameters.Key<String>("app")
    val Statement = ActionParameters.Key<String>("statement")
  }
}

class AskWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = AskWidget()
}

class DayWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = DayWidget()

  override fun onEnabled(context: Context) {
    super.onEnabled(context)
    WidgetRefresh.reconsider(context, now = true)
  }

  override fun onDisabled(context: Context) {
    super.onDisabled(context)
    WidgetRefresh.reconsider(context)
  }
}

class MedraAppWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = MedraAppWidget()

  override fun onEnabled(context: Context) {
    super.onEnabled(context)
    WidgetRefresh.reconsider(context)
  }

  override fun onDeleted(context: Context, appWidgetIds: IntArray) {
    super.onDeleted(context, appWidgetIds)
    appWidgetIds.forEach { WidgetData.forget(context, it) }
  }

  override fun onDisabled(context: Context) {
    super.onDisabled(context)
    WidgetRefresh.reconsider(context)
  }
}

/** How many widgets of a provider exist, on any launcher. */
internal fun widgetCount(context: Context, receiver: Class<*>): Int =
  runCatching { AppWidgetManager.getInstance(context).getAppWidgetIds(android.content.ComponentName(context, receiver)).size }.getOrDefault(0)
