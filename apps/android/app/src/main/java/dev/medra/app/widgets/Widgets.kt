package dev.medra.app.widgets

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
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
private object Tones {
  val surfaceDay = SurfaceLight
  val surfaceNight = SurfaceDark
  val trayDay = GroundLight
  val trayNight = RaisedDark
  val ink: ColorProvider = androidx.glance.color.ColorProvider(day = InkLight, night = InkDark)
  val inkSecondary: ColorProvider = androidx.glance.color.ColorProvider(day = InkSecondaryLight, night = InkSecondaryDark)
  val track: ColorProvider = androidx.glance.color.ColorProvider(day = GroundLight, night = RaisedDark)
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

private val settings = WidgetSettings()

@Composable
private fun Frame(onClick: Intent?, content: @Composable () -> Unit) {
  val base = GlanceModifier.fillMaxSize().appWidgetBackground().background(Tones.surfaceDay, Tones.surfaceNight).cornerRadius(settings.cornerDp.dp)
  Box(if (onClick != null) base.clickable(actionStartActivity(onClick)) else base, contentAlignment = Alignment.CenterStart) { content() }
}

@Composable
private fun Glyph(name: String, size: Int, tint: ColorProvider = Tones.ink) {
  val context = LocalContext.current
  val id = lucideId(context, name).takeIf { it != 0 } ?: lucideId(context, "layout-grid")
  if (id != 0) Image(ImageProvider(id), contentDescription = null, modifier = GlanceModifier.size(size.dp), colorFilter = ColorFilter.tint(tint))
}

private val renamed = mapOf("sliders" to "sliders-horizontal", "circle-help" to "circle-question-mark")

internal fun lucideId(context: Context, name: String): Int =
  context.resources.getIdentifier("lucide_ic_" + (renamed[name] ?: name).replace('-', '_'), "drawable", context.packageName)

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
          Glyph("mic", 20, Tones.inkSecondary)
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

@Composable
private fun AppBody(face: AppFace) {
  val size = LocalSize.current
  val wide = size.width >= 220.dp
  val figureInk = if (face.paused) Tones.inkSecondary else Tones.ink
  val ring = ringSizeDp(size.height.value, face, settings, wide, updatedLine = showsBottomLine(face, System.currentTimeMillis(), settings))
  Column(GlanceModifier.fillMaxSize().padding(12.dp)) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Glyph(face.icon, 16, Tones.inkSecondary)
      Spacer(GlanceModifier.width(6.dp))
      Text(face.name, GlanceModifier.defaultWeight(), style = TextStyle(color = Tones.inkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
    Spacer(GlanceModifier.defaultWeight())
    val figure = face.figure
    if (wide) {
      Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FigureView(figure, face, figureInk, ring)
        Spacer(GlanceModifier.width(12.dp))
        Column(GlanceModifier.defaultWeight()) { Lines(face) }
      }
    } else {
      Box(GlanceModifier.fillMaxWidth(), contentAlignment = Alignment.Center) { FigureView(figure, face, figureInk, ring) }
      Lines(face, center = true)
    }
    Spacer(GlanceModifier.defaultWeight())
    val live = face.liveLine
    if (live != null) Text(live, style = TextStyle(color = Tones.inkSecondary, fontSize = 12.sp), maxLines = 1)
    else UpdatedAt(face.updatedAt, face.stale)
  }
}

@Composable
private fun Lines(face: AppFace, center: Boolean = false) {
  val align = if (center) TextAlign.Center else TextAlign.Start
  val mod = if (center) GlanceModifier.fillMaxWidth() else GlanceModifier
  // A ring's words go beside it: what it counts to ("1 L / 2 L").
  (face.figure as? Figure.Ring)?.sub?.let { Text(it, mod, style = TextStyle(color = if (face.paused) Tones.inkSecondary else Tones.ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, textAlign = align), maxLines = 1) }
  face.extra?.let { Text(it, mod, style = TextStyle(color = Tones.inkSecondary, fontSize = 12.sp, textAlign = align), maxLines = 1) }
  if (face.figure == null && face.line != null) Text(face.line, mod, style = TextStyle(color = Tones.ink, fontSize = 16.sp, textAlign = align), maxLines = 2)
  val button = face.button
  if (button != null && !face.paused) {
    Spacer(GlanceModifier.height(6.dp))
    Box(mod, contentAlignment = if (center) Alignment.Center else Alignment.CenterStart) {
      Box(
        GlanceModifier.background(Tones.trayDay, Tones.trayNight).cornerRadius(16.dp).padding(horizontal = 16.dp, vertical = 6.dp)
          .clickable(actionRunCallback<LogFromWidget>(actionParametersOf(LogFromWidget.App to face.app, LogFromWidget.Statement to button.statement))),
      ) { Text(button.label, style = TextStyle(color = Tones.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1) }
    }
  }
}

@Composable
private fun FigureView(figure: Figure?, face: AppFace, ink: ColorProvider, ring: Int = settings.ringDp) {
  when (figure) {
    is Figure.Ring -> {
      Box(GlanceModifier.size(ring.dp), contentAlignment = Alignment.Center) {
        Image(ImageProvider(ringBitmap(figure.value, figure.score ?: figure.value, ring)), contentDescription = figure.sub ?: figure.label, modifier = GlanceModifier.size(ring.dp))
        ringLabel(figure, face.name)?.let { Text(it, style = TextStyle(color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center), maxLines = 1) }
      }
    }
    is Figure.Stat -> Column {
      Text(figure.value, style = TextStyle(color = ink, fontSize = 28.sp, fontWeight = FontWeight.Medium), maxLines = 1)
      Text(listOfNotNull(figure.label, figure.note).joinToString(" · "), style = TextStyle(color = Tones.inkSecondary, fontSize = 12.sp), maxLines = 1)
    }
    is Figure.Progress -> Column(GlanceModifier.fillMaxWidth()) {
      Text(figure.label, style = TextStyle(color = ink, fontSize = 14.sp), maxLines = 1)
      Spacer(GlanceModifier.height(6.dp))
      LinearProgressIndicator(figure.value.toFloat(), GlanceModifier.fillMaxWidth().height(8.dp), color = ColorProvider(scaleColor(figure.value)), backgroundColor = Tones.track)
    }
    is Figure.Words -> Text(figure.text, style = TextStyle(color = ink, fontSize = 16.sp), maxLines = 3)
    null -> if (face.line == null) Glyph(face.icon, 28, Tones.inkSecondary)
  }
}

/**
 * A ring as a picture, since Glance has no determinate ring: the arc in the colour of the scale for [score] (worse to
 * better), on a faint track of the same colour, so it reads the same on a light or a dark widget.
 */
internal fun ringBitmap(value: Double, score: Double, sizeDp: Int): Bitmap {
  val px = (sizeDp * 3).coerceAtLeast(24)
  val stroke = settings.ringStrokeDp * 3f
  val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
  val canvas = Canvas(bitmap)
  val color = scaleColor(score)
  val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND }
  val box = RectF(stroke / 2, stroke / 2, px - stroke / 2, px - stroke / 2)
  paint.color = color.copy(alpha = settings.ringTrackAlpha).toArgb()
  canvas.drawArc(box, 0f, 360f, false, paint)
  paint.color = color.toArgb()
  val sweep = 360f * value.toFloat().coerceIn(0f, 1f)
  if (sweep > 0f) canvas.drawArc(box, -90f, sweep, false, paint)
  return bitmap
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
