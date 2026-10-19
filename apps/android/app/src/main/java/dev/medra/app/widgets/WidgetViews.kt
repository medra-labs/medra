package dev.medra.app.widgets

import android.content.Context
import android.os.Build
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.background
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
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.medra.app.R

/** The system's widget corner in dp (Android 12 and later), or Medra's own before that. */
internal fun widgetRadiusDp(context: Context): Float =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    runCatching { context.resources.getDimension(android.R.dimen.system_app_widget_background_radius) / context.resources.displayMetrics.density }.getOrDefault(settings.cornerDp.toFloat())
  } else settings.cornerDp.toFloat()

/**
 * The quiet line at the bottom, longest form first: a live app's own line ("Actualizado a las 14:05"), or "Updated at"
 * once the snapshot is old; then the time alone, for a widget too narrow for the words.
 */
internal fun footerForms(context: Context, face: AppFace, now: Long): List<String> {
  if (!showsBottomLine(face, now, settings)) return emptyList()
  val long = face.liveLine ?: run {
    context.getString(if (face.stale) R.string.widget_offline_updated_at else R.string.widget_updated_at, DateFormat.getTimeFormat(context).format(face.updatedAt))
  }
  // "Actualizado a las 14:05", then "a las 14:05", then "14:05".
  val shorter = long.trim().split(Regex("\\s+"), limit = 2).getOrNull(1)
  val time = Regex("\\d{1,2}[:.]\\d{2}").find(long)?.value
  return listOfNotNull(long, shorter, time).distinct()
}

/** One app's widget: the plan for its room, drawn as it is. Everything starts at the left edge. */
@Composable
internal fun AppBody(face: AppFace) {
  val context = LocalContext.current
  val size = LocalSize.current
  val plan = planWidget(face, size.width.value, size.height.value, PaintMeasure(context.resources), settings, widgetRadiusDp(context), footerForms(context, face, System.currentTimeMillis()))
  val pictures = Pictures(context.resources.displayMetrics.density, context.resources.configuration.fontScale, settings)
  Column(GlanceModifier.fillMaxSize().padding(plan.paddingDp.dp)) {
    plan.header?.let { header ->
      Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Glyph(header.icon, header.iconDp.toInt(), Tones.inkSecondary)
        Spacer(GlanceModifier.width(settings.headerGapDp.dp))
        TextOf(header.name, face.paused, GlanceModifier.width(header.name.widthDp.dp))
      }
      Spacer(GlanceModifier.height(plan.gapDp.dp))
    }
    Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.Top) {
      plan.columns.forEachIndexed { i, column ->
        if (i > 0) Spacer(GlanceModifier.width(settings.columnGapDp.dp))
        Column(GlanceModifier.width(column.widthDp.dp)) {
          column.parts.forEachIndexed { k, part ->
            if (k > 0) Spacer(GlanceModifier.height(plan.gapDp.dp))
            PartView(part, face, pictures)
          }
        }
      }
    }
    plan.footer?.let { footer ->
      Spacer(GlanceModifier.height(plan.gapDp.dp))
      TextOf(footer, face.paused, GlanceModifier.width(footer.widthDp.dp))
    }
  }
}

@Composable
private fun TextOf(text: Fitted, paused: Boolean, modifier: GlanceModifier = GlanceModifier) {
  val ink = if (text.ink == Ink.SECONDARY || paused) Tones.inkSecondary else Tones.ink
  Text(text.text, modifier, style = TextStyle(color = ink, fontSize = text.sp.sp, fontWeight = if (text.medium) FontWeight.Medium else FontWeight.Normal), maxLines = text.lines)
}

@Composable
private fun PartView(part: Part, face: AppFace, pictures: Pictures) {
  when (part) {
    is Part.Figure -> Row(verticalAlignment = Alignment.CenterVertically) {
      part.visual?.let { visual ->
        VisualView(visual, part.visualWidthDp, part.visualHeightDp, pictures)
        Spacer(GlanceModifier.width(settings.figureGapDp.dp))
      }
      Column(GlanceModifier.width(part.value.widthDp.dp)) {
        TextOf(part.value, face.paused, GlanceModifier.fillMaxWidth())
        part.caption?.let { TextOf(it, face.paused, GlanceModifier.fillMaxWidth()) }
        part.note?.let { TextOf(it, face.paused, GlanceModifier.fillMaxWidth()) }
      }
    }
    is Part.Line -> TextOf(part.text, face.paused, GlanceModifier.width(part.text.widthDp.dp))
    is Part.Item -> Row(verticalAlignment = Alignment.CenterVertically) {
      Glyph("circle", part.markDp.toInt(), Tones.inkSecondary)
      Spacer(GlanceModifier.width(settings.figureGapDp.dp))
      TextOf(part.text, face.paused, GlanceModifier.width(part.text.widthDp.dp))
    }
    is Part.Picture -> LayersView(pictures.chart(part.chart, part.widthDp, part.heightDp), part.widthDp, part.heightDp)
    is Part.Bar -> LinearProgressIndicator(part.share.toFloat().coerceIn(0f, 1f), GlanceModifier.fillMaxWidth().height(part.heightDp.dp).cornerRadius((part.heightDp / 2).dp), color = Tones.ink, backgroundColor = Tones.track)
    is Part.Button -> Box(
      GlanceModifier.background(Tones.trayDay, Tones.trayNight).cornerRadius(((part.heightDp) / 2).dp)
        .padding(horizontal = settings.buttonPadHorizontalDp.dp, vertical = part.padVerticalDp.dp)
        .clickable(actionRunCallback<LogFromWidget>(actionParametersOf(LogFromWidget.App to face.app, LogFromWidget.Statement to part.statement))),
    ) { TextOf(part.label, face.paused) }
  }
}

@Composable
private fun VisualView(visual: Visual, wDp: Float, hDp: Float, pictures: Pictures) {
  when (visual) {
    is Visual.Glass -> LayersView(pictures.glass(wDp, hDp, visual.share), wDp, hDp)
    is Visual.Ring -> LayersView(pictures.ring(wDp, visual.share, visual.score), wDp, hDp)
    is Visual.Face -> LayersView(pictures.face(wDp, visual.score), wDp, hDp)
    is Visual.Icon -> Glyph(visual.name, wDp.toInt(), Tones.ink)
  }
}

/** A picture's layers one over another, each mask tinted with its day and night tone. */
@Composable
private fun LayersView(layers: Layers, wDp: Float, hDp: Float) {
  Box(GlanceModifier.size(wDp.dp, hDp.dp)) {
    layers.track?.let { Layer(it, Tones.track, wDp, hDp) }
    layers.data?.let { Layer(it, Tones.data, wDp, hDp) }
    layers.strong?.let { Layer(it, Tones.ink, wDp, hDp) }
    layers.ink?.let { Layer(it, Tones.inkSecondary, wDp, hDp) }
    layers.fixed?.let { Image(ImageProvider(it), contentDescription = null, modifier = GlanceModifier.size(wDp.dp, hDp.dp)) }
  }
}

@Composable
private fun Layer(bitmap: android.graphics.Bitmap, tint: ColorProvider, wDp: Float, hDp: Float) {
  Image(ImageProvider(bitmap), contentDescription = null, modifier = GlanceModifier.size(wDp.dp, hDp.dp), colorFilter = ColorFilter.tint(tint))
}
