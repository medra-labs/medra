package dev.medra.app.ui.render

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import dev.medra.app.R
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.CarouselItem
import dev.medra.app.contract.CarouselVariant
import dev.medra.app.contract.Field
import dev.medra.app.contract.Layout
import dev.medra.app.contract.Piece
import dev.medra.app.contract.Ratio
import dev.medra.app.contract.Sender
import dev.medra.app.contract.Status
import dev.medra.app.contract.Thread
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import dev.medra.app.theme.Violet
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.render.rich.CarouselDots
import dev.medra.app.ui.render.rich.LocalRichLook
import dev.medra.app.ui.render.rich.MedraAvatar
import dev.medra.app.ui.render.rich.RevealImage
import dev.medra.app.ui.render.rich.activeDot
import dev.medra.app.ui.render.rich.cardAlpha
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.motion.goFrom
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone

/** A title and a line over a photo or a map, on glass: a light veil the picture shows through, with no dark scrim, and the text reads on it. */
@Composable
private fun GlassCaption(title: String, sub: String?, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Column(modifier.padding(10.dp).background(colors.surface.copy(alpha = LocalRichLook.current.glassVeil), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface, fontWeight = FontWeight.SemiBold)
    if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
  }
}

@Composable
fun PiecePhoto(p: Piece.Photo) {
  val image = rememberAsset("photos", p.name)
  val ratio = when (p.ratio) { Ratio.Square -> 1f; Ratio.Cover -> 4f / 3f; else -> 16f / 9f }
  Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
    if (image != null) RevealImage(image, p.alt ?: p.name, Modifier.matchParentSize())
    if (p.title != null) GlassCaption(p.title, p.sub, Modifier.align(Alignment.BottomStart))
  }
}

@Composable
fun PieceMap(p: Piece.Map) {
  val image = rememberAsset("maps", p.image)
  val go = LocalGo.current
  val say = LocalSay.current
  val from = goFrom(go)
  var picked by remember { mutableIntStateOf(p.selected ?: -1) }
  val colors = MaterialTheme.colorScheme
  BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(640f / 460f).clip(RoundedCornerShape(20.dp)).background(colors.surfaceContainer)) {
    if (image != null) RevealImage(image, "Map", Modifier.matchParentSize())
    p.pins.forEachIndexed { i, pin ->
      val on = i == picked
      val d: Dp = if (on) 44.dp else 36.dp
      Box(
        Modifier.offset(x = maxWidth * (pin.x / 100.0).toFloat() - d / 2, y = maxHeight * (pin.y / 100.0).toFloat() - d / 2)
          .size(d).background(if (on) colors.primary else colors.surfaceContainer, CircleShape).opensFrom("pin:${p.id ?: p.image}:$i", 22.dp)
          .pressTone(CircleShape) { picked = i; pin.to?.let { from("pin:${p.id ?: p.image}:$i", it) } ?: say?.invoke(pin.label) },
        contentAlignment = Alignment.Center,
      ) { lucide("map-pin")?.let { Icon(it, pin.label, Modifier.size(16.dp), tint = if (on) colors.onPrimary else colors.onSurface) } }
    }
    if (p.title != null) GlassCaption(p.title, p.sub, Modifier.align(Alignment.TopStart))
    Text("© OpenStreetMap contributors", Modifier.align(Alignment.BottomStart).padding(8.dp).background(Color.White.copy(alpha = 0.75f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall, color = Color(0xFF333333))
  }
}

@Composable
private fun Mark(text: String, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  Text(text, modifier.padding(8.dp).background(colors.surfaceContainer.copy(alpha = 0.86f), CircleShape).padding(horizontal = 9.dp, vertical = 5.dp), style = MaterialTheme.typography.labelMedium, color = colors.onSurface)
}

@Composable
fun PieceCarousel(p: Piece.Carousel) {
  val go = LocalGo.current
  val say = LocalSay.current
  val from = goFrom(go)
  val base = p.id ?: "carousel"
  var chosen by remember { mutableIntStateOf(p.items.indexOfFirst { it.selected == true }) }
  val pick: (Int, CarouselItem) -> Unit = { i, item -> if (item.to != null) from("$base:$i", item.to) else if (say != null) { chosen = i; say(item.title) } else if (item.photo != null) chosen = i }
  when (p.variant) {
    CarouselVariant.Poster -> Cards(base, p.items, chosen, 150.dp, 214.dp, 22.dp, true, pick)
    CarouselVariant.Tiles -> Cards(base, p.items, chosen, 128.dp, 118.dp, 20.dp, true, pick)
    CarouselVariant.Versus ->
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        p.items.chunked(2).forEachIndexed { r, row ->
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEachIndexed { j, item -> Box(Modifier.weight(1f)) { PhotoCard("$base:${r * 2 + j}", item, chosen == r * 2 + j, null, 150.dp, 22.dp, true) { pick(r * 2 + j, item) } } }
            if (row.size == 1) Box(Modifier.weight(1f)) {}
          }
        }
      }
    CarouselVariant.List -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { p.items.forEachIndexed { i, item -> ListCard("$base:$i", item, chosen == i) { pick(i, item) } } }
    null -> Cards(base, p.items, chosen, 128.dp, 118.dp, 20.dp, false, pick)
  }
}

@Composable
private fun Cards(base: String, items: List<CarouselItem>, chosen: Int, width: Dp, photoHeight: Dp, radius: Dp, chips: Boolean, pick: (Int, CarouselItem) -> Unit) {
  val look = LocalRichLook.current
  val state = rememberLazyListState()
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // The row settles on a card when let go, and the cards that were not chosen dim once one was.
    LazyRow(state = state, flingBehavior = rememberSnapFlingBehavior(state), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      itemsIndexed(items) { i, item ->
        val alpha by animateFloatAsState(cardAlpha(i, chosen, look.dimmedAlpha), LocalMotion.current.press(), label = "chosen")
        Box(Modifier.alpha(alpha)) {
          if (item.photo != null) PhotoCard("$base:$i", item, chosen == i, width, photoHeight, radius, chips) { pick(i, item) } else TextCard("$base:$i", item, width) { pick(i, item) }
        }
      }
    }
    if (state.canScrollForward || state.canScrollBackward) CarouselDots(items.size, activeDot(state.firstVisibleItemIndex, state.canScrollForward, items.size))
  }
}

@Composable
private fun PhotoCard(key: String, item: CarouselItem, on: Boolean, width: Dp?, photoHeight: Dp, radius: Dp, chip: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val image = rememberAsset("photos", item.photo!!)
  Column((if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()).opensFrom(key, radius).pressTone(RoundedCornerShape(radius), onClick = onClick), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Box(Modifier.fillMaxWidth().height(photoHeight).clip(RoundedCornerShape(radius)).background(colors.surfaceContainer)) {
      if (image != null) RevealImage(image, item.title, Modifier.matchParentSize())
      if (on) lucide("check")?.let { Icon(it, null, Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).background(colors.primary, CircleShape).padding(6.dp), tint = colors.onPrimary) }
      if (chip && item.meta != null) Mark(item.meta, Modifier.align(Alignment.BottomStart))
    }
    Text(item.title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
    if (item.text != null) Meta(item.text)
    if (!chip && item.meta != null) Meta(item.meta)
  }
}

@Composable
private fun TextCard(key: String, item: CarouselItem, width: Dp, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.width(width).background(colors.surfaceVariant, RoundedCornerShape(18.dp)).opensFrom(key, 18.dp).pressTone(RoundedCornerShape(18.dp), onClick = onClick).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    lucide(item.icon)?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
    Text(item.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    if (item.text != null) Meta(item.text)
    if (item.meta != null) Text(item.meta, style = MaterialTheme.typography.labelSmall, modifier = Modifier.background(colors.surfaceContainer, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp))
  }
}

@Composable
private fun ListCard(key: String, item: CarouselItem, on: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val image = item.photo?.let { rememberAsset("photos", it) }
  Row(
    Modifier.fillMaxWidth().background(if (on) colors.surfaceContainer else colors.surfaceVariant, RoundedCornerShape(22.dp)).then(if (on) Modifier.border(1.5.dp, colors.primary, RoundedCornerShape(22.dp)) else Modifier).opensFrom(key, 22.dp).pressTone(RoundedCornerShape(22.dp), onClick = onClick).padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (image != null) RevealImage(image, item.title, Modifier.size(68.dp).clip(RoundedCornerShape(16.dp)))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
      Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      if (item.text != null) Meta(item.text)
    }
    if (item.meta != null) Text(item.meta, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
  }
}

@Composable
fun PieceHero(p: Piece.Hero) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(20.dp)).padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    Box(Modifier.size(56.dp).background(colors.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) { lucide(p.icon)?.let { Icon(it, null, Modifier.size(26.dp)) } }
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(p.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
      if (p.text != null) Text(p.text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
  }
}

@Composable
fun PieceProfile(p: Piece.Profile) {
  val go = LocalGo.current
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().alpha(if (p.status == Status.Paused) 0.55f else 1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      if (p.back != null) lucide("arrow-left")?.let { Icon(it, stringResource(R.string.back), Modifier.size(48.dp).clip(CircleShape).pressTone(CircleShape) { go(p.back) }.padding(12.dp)) }
      val size = if (p.small == true) 32.dp else 40.dp
      MedraAvatar(p.icon ?: "bot", p.name, size, working = p.status == Status.Working)
      Column(Modifier.weight(1f)) {
        Text(p.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
        if (p.role.isNotBlank()) Meta(p.role)
      }
      p.actions?.forEach { a ->
        val primary = a.primary == true
        Row(
          Modifier.height(34.dp).background(if (primary) colors.primary else colors.surfaceContainer, CircleShape).pressTone(CircleShape, enabled = a.to != null) { a.to?.let(go) }.padding(horizontal = if (primary) 14.dp else 9.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          lucide(a.icon)?.let { Icon(it, a.label, Modifier.size(16.dp), tint = if (primary) colors.onPrimary else colors.onSurfaceVariant) }
          if (primary) Text(a.label, style = MaterialTheme.typography.labelLarge, color = colors.onPrimary)
        }
      }
    }
    if (p.voice != null) Text("“${p.voice}”", style = MaterialTheme.typography.bodyMedium)
    if (p.text != null) Text(p.text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    p.tags?.let { tags -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { tags.forEach { Text(it, Modifier.background(colors.surfaceContainer, CircleShape).padding(horizontal = 10.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall) } } }
    p.facts?.let { facts ->
      FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        facts.forEach { f -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) { lucide(f.icon)?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }; Meta(f.text) } }
      }
    }
  }
}

@Composable
fun PieceThreads(p: Piece.Threads) {
  val go = LocalGo.current
  val say = LocalSay.current
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    p.items.forEach { t -> ThreadRow(t, enabled = t.to != null || say != null, onClick = { t.to?.let(go) ?: say?.invoke(t.title) }) }
  }
}

/** One row of a list of conversations. The agent's name is left out of the preview when [Thread.agent] is blank. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ThreadRow(t: Thread, enabled: Boolean = true, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(Modifier.fillMaxWidth().combinedClickable(enabled = enabled, onLongClick = onLongClick, onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    MedraAvatar(t.icon, t.agent, 48.dp, working = t.working == true, tone = colors.surface)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FadingText(AnnotatedString(t.title), MaterialTheme.typography.bodyLarge.copy(fontWeight = if (t.unread != null) FontWeight.SemiBold else FontWeight.Medium), Modifier.weight(1f))
        Meta(t.time)
      }
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FadingText(
          buildAnnotatedString {
            if (t.agent.isNotBlank()) { withStyle(SpanStyle(color = colors.onSurface)) { append(t.agent) }; append("  ") }
            withStyle(SpanStyle(color = if (t.working == true) Violet else colors.onSurfaceVariant)) { append(t.text) }
          },
          MaterialTheme.typography.bodyMedium,
          Modifier.weight(1f),
        )
        if (t.unread != null) Text(t.unread.toString(), Modifier.background(colors.primary, CircleShape).padding(horizontal = 7.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = colors.onPrimary)
      }
    }
  }
}

@Composable
fun PieceChat(p: Piece.Chat) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    p.messages.forEach { m ->
      val mine = m.from == Sender.You
      Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!mine && (m.name != null || m.icon != null)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MedraAvatar(m.icon, m.name ?: "", 24.dp)
            if (m.name != null) Meta(m.name, color = colors.onSurface)
          }
        }
        if (mine) {
          Text(m.text, style = MaterialTheme.typography.bodyMedium, color = colors.onPrimary, modifier = Modifier.background(colors.primary, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 9.dp))
        } else if (m.agent == true) {
          Text(m.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.fillMaxWidth())
        } else {
          Column(Modifier.then(if (m.draft == true) Modifier.border(1.5.dp, colors.onSurfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(18.dp)) else Modifier.background(colors.surfaceContainer, RoundedCornerShape(18.dp))).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text(m.text, style = MaterialTheme.typography.bodyMedium)
            if (m.time != null || m.draft == true) Meta(listOfNotNull(m.time, if (m.draft == true) "Draft, not sent" else null).joinToString(" · "))
          }
        }
      }
    }
  }
}

@Composable
fun PieceForm(p: Piece.Form) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    p.fields.forEach { f ->
      when (f) {
        is Field.Select -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Meta(f.label)
          Row(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(f.value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            lucide("chevron-down")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
          }
        }
        is Field.Text -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Meta(f.label)
          Text(f.value, Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium)
        }
        is Field.Slider -> {
          var v by remember { mutableFloatStateOf(f.value.toFloat()) }
          Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Meta(f.label); Meta(trimNum(v.toDouble()) + (f.unit ?: "")) }
            Slider(v, { v = it }, valueRange = f.min.toFloat()..f.max.toFloat())
          }
        }
        is Field.Switch -> {
          var on by remember { mutableStateOf(f.on) }
          Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(f.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(on, { on = it })
          }
        }
      }
    }
  }
}

private fun trimNum(v: Double) = if (v == Math.rint(v)) v.toLong().toString() else "%.1f".format(v)

@Composable
fun PieceCard(p: Piece.Card) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(20.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (p.title != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      lucide(appIcon(p.app))?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
      Text(p.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant)
    }
    p.children.forEach { PieceView(it) }
  }
}

@Composable
fun PieceGroup(p: Piece.Group) {
  // A row wraps onto the next line when its pieces do not fit, instead of squeezing the last one.
  if (p.layout == Layout.Row) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) { p.children.forEach { PieceView(it) } }
  else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { p.children.forEach { PieceView(it) } }
}
