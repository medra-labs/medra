package dev.medra.app.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import dev.medra.app.contract.ButtonKind
import dev.medra.app.contract.Piece
import dev.medra.app.contract.Tone
import dev.medra.app.ui.motion.goFrom
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone

/** A surface a tone off the page, the way depth is made: no line, no shadow. */
@Composable
fun Tray(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(20.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
fun Meta(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
  Text(text, style = MaterialTheme.typography.labelSmall, color = color, modifier = modifier)

@Composable
fun PieceText(p: Piece.Text) {
  Text(
    p.text,
    style = MaterialTheme.typography.bodyLarge,
    color = if (p.muted == true) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
    textAlign = if (p.center == true) TextAlign.Center else null,
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
fun PieceHeading(p: Piece.Heading) {
  Text(
    p.text,
    style = if ((p.level ?: 1) == 1) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge,
    textAlign = if (p.center == true) TextAlign.Center else null,
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
fun PieceStat(p: Piece.Stat) {
  Column {
    Meta(p.label)
    Text(p.value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    if (p.delta != null || p.note != null) Meta(listOfNotNull(p.delta, p.note).joinToString(" · "))
  }
}

@Composable
fun PieceBadge(p: Piece.Badge) {
  val c = toneColor(p.tone)
  Text(
    p.text,
    style = MaterialTheme.typography.labelMedium,
    color = c,
    modifier = Modifier.background(c.copy(alpha = 0.14f), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
  )
}

@Composable
fun PieceButton(p: Piece.Button) {
  val go = LocalGo.current
  val tap = LocalTap.current
  val say = LocalSay.current
  val from = goFrom(go)
  val colors = MaterialTheme.colorScheme
  val solid = p.kind != ButtonKind.Soft
  Text(
    p.label,
    style = MaterialTheme.typography.labelLarge,
    color = if (solid) colors.onPrimary else colors.onSurface,
    modifier =
      Modifier.background(if (solid) colors.primary else colors.surfaceContainer, CircleShape)
        .opensFrom("button:${p.id ?: p.label}", 24.dp)
        .pressTone(CircleShape, enabled = p.to != null || p.id != null || say != null) { p.to?.let { from("button:${p.id ?: p.label}", it) } ?: p.id?.let(tap) ?: say?.invoke(p.label) }
        .padding(horizontal = 18.dp, vertical = 11.dp),
  )
}

@Composable
fun PieceProgress(p: Piece.Progress) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(p.label)
    Box(Modifier.fillMaxWidth().height(6.dp).background(colors.surfaceContainer, CircleShape)) {
      Box(Modifier.fillMaxWidth(p.value.toFloat().coerceIn(0f, 1f)).height(6.dp).background(colors.primary, CircleShape))
    }
  }
}

@Composable
fun PieceRow(p: Piece.Row) {
  val go = LocalGo.current
  val tap = LocalTap.current
  val say = LocalSay.current
  val from = goFrom(go)
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().opensFrom("row:${p.id ?: p.title}", 12.dp)
      .pressTone(RoundedCornerShape(12.dp), enabled = p.to != null || p.id != null || say != null) { p.to?.let { from("row:${p.id ?: p.title}", it) } ?: p.id?.let(tap) ?: say?.invoke(p.title) }
      .padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    val photo = p.photo?.let { rememberAsset("photos", it) }
    val icon = lucide(p.icon ?: appIcon(p.app))
    when {
      photo != null -> Image(photo, null, Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
      icon != null -> Icon(icon, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
    }
    Column(Modifier.weight(1f)) {
      Text(p.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
      if (p.text != null) Meta(p.text)
    }
    if (p.meta != null) Meta(p.meta, color = if (p.tone != null && p.tone != Tone.Neutral) toneColor(p.tone) else colors.onSurfaceVariant)
  }
}

@Composable
fun PieceCallout(p: Piece.Callout) {
  val icon = lucide(appIcon(p.app))
  Row(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp)).padding(14.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(p.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (p.tone != null && p.tone != Tone.Neutral) toneColor(p.tone) else MaterialTheme.colorScheme.onSurface)
      if (p.text != null) Text(p.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** A row of pills where one is picked. A tap picks it here, and jumps if the option names a step. */
@Composable
fun Pills(options: List<Pair<String, Int?>>, selected: Int?) {
  val go = LocalGo.current
  val say = LocalSay.current
  var picked by remember { mutableIntStateOf(selected ?: -1) }
  val colors = MaterialTheme.colorScheme
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    options.forEachIndexed { i, (label, to) ->
      val on = i == picked
      Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (on) colors.onPrimary else colors.onSurface,
        modifier = Modifier.background(if (on) colors.primary else colors.surfaceContainer, CircleShape).pressTone(CircleShape) { picked = i; to?.let(go) ?: say?.invoke(label) }.padding(horizontal = 16.dp, vertical = 9.dp),
      )
    }
  }
}

@Composable
fun PieceChoice(p: Piece.Choice) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Meta(p.label)
    Pills(p.options.map { it to null }, p.selected)
  }
}

@Composable
fun PieceChecklist(p: Piece.Checklist) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    p.items.forEach { item ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
          Modifier.size(20.dp).background(if (item.done == true) colors.primary else colors.surfaceContainer, RoundedCornerShape(6.dp)),
          contentAlignment = Alignment.Center,
        ) {
          if (item.done == true) lucide("check")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onPrimary) }
        }
        Text(item.text, style = MaterialTheme.typography.bodyMedium, color = if (item.done == true) colors.onSurfaceVariant else colors.onSurface)
      }
    }
  }
}

@Composable
fun PieceNote(p: Piece.Note) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Meta(p.title, Modifier.padding(bottom = 4.dp))
    p.lines.forEach {
      Text(
        it.text,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        color = if (it.changed == true) colors.onSurface else colors.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().then(if (it.changed == true) Modifier.background(colors.secondary.copy(alpha = 0.18f), RoundedCornerShape(4.dp)) else Modifier).padding(horizontal = 4.dp),
      )
    }
  }
}

@Composable
fun PieceTable(p: Piece.Table) {
  Tray {
    if (p.caption != null) Meta(p.caption)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { p.columns.forEach { Meta(it, Modifier.weight(1f)) } }
    p.rows.forEach { r ->
      Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        r.forEachIndexed { j, c -> Text(c, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = if (j == 0) FontWeight.Medium else FontWeight.Normal) }
      }
    }
  }
}

@Composable
fun PieceCompare(p: Piece.Compare) {
  val colors = MaterialTheme.colorScheme
  Tray {
    Row(Modifier.fillMaxWidth()) {
      Box(Modifier.width(72.dp))
      p.columns.forEach { Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
    }
    p.rows.forEach { r ->
      Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Meta(r.label, Modifier.width(72.dp))
        r.values.forEachIndexed { i, v ->
          Text(v, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = if (r.best == i) FontWeight.SemiBold else FontWeight.Normal, color = if (r.best == i) toneColor(Tone.Ok) else colors.onSurface)
        }
      }
    }
  }
}

@Composable
fun PieceSearch(p: Piece.Search) {
  Row(
    Modifier.fillMaxWidth().height(48.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    lucide("search")?.let { Icon(it, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    Text(p.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
fun PieceAsk(p: Piece.Ask) {
  Box(Modifier.fillMaxWidth().height(52.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape).padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
    Text(p.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
  }
}
