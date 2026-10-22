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
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.Shape
import dev.medra.app.data.itemKey
import dev.medra.app.ui.render.basic.LocalBasicLook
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
import dev.medra.app.contract.PieceSize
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
import dev.medra.app.ui.render.rich.PieceAvatar
import dev.medra.app.ui.agents.LocalAvatarSettings
import dev.medra.app.ui.agents.profileIsAgent
import dev.medra.app.ui.render.rich.Picture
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
  val image = p.name?.let { rememberAsset("photos", it) }
  val ratio = when (p.ratio) { Ratio.Square -> 1f; Ratio.Cover -> 4f / 3f; else -> 16f / 9f }
  // A photo that carries an action (`@Open`) opens its page, and carries the mark for it in its corner.
  val does = tapOf(TapKind.Photo, action = actionOf(p.id), chat = LocalSay.current != null)
  val tap = LocalTap.current
  Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).tapped(does, RoundedCornerShape(20.dp)) { p.id?.let(tap) }) {
    Picture(p.image, image, p.alt ?: p.name ?: p.title, Modifier.matchParentSize(), find = p.find, ratio = p.ratio?.name?.lowercase())
    if (p.title != null) GlassCaption(p.title, p.sub, Modifier.align(Alignment.BottomStart))
    PickMark(does.takeIf { it == Tap.Opens } ?: Tap.None, false, Modifier.align(Alignment.TopEnd).padding(8.dp), overPhoto = true)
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

/** A step's number: on its photo at the corner, or in the place of an icon on a card with no photo. */
@Composable
private fun StepNumber(n: Int, modifier: Modifier = Modifier, size: Dp = 26.dp) {
  val colors = MaterialTheme.colorScheme
  Box(modifier.size(size).background(colors.surfaceContainer.copy(alpha = 0.86f), CircleShape), contentAlignment = Alignment.Center) {
    Text("$n", style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold, color = colors.onSurface)
  }
}

/**
 * A carousel. Its variant says how the items stand: posters, tiles, a list, two side by side, the first one in front with
 * the rest small below it (`lead`), or numbered in order (`steps`); with none it keeps its plain drawing. Size scales the
 * cards (VariantLook), and md is the size each variant had before the axis.
 */
@Composable
fun PieceCarousel(p: Piece.Carousel) {
  val go = LocalGo.current
  val say = LocalSay.current
  val from = goFrom(go)
  val base = p.id ?: "carousel"
  val picked = rememberPicked(p.id, p.selected, p.items.indexOfFirst { it.selected == true })
  val titles = p.items.map { it.title }
  val group = remember(titles) { optionsGroup(titles) }
  val press = rememberPress()
  val v = LocalVariantLook.current
  val size = pieceLook(p).size
  // What the person chose and the model was told stays chosen when the conversation opens again.
  val chosen = chosenIndex(group, titles) ?: picked.index
  val bound = isBound(p.id, "selected")
  val steps = p.variant == CarouselVariant.Steps
  // A card can carry an action of its own (`@Open`), read by its place in the list.
  val live = LocalLive.current
  val tap = LocalTap.current
  val acts = p.items.indices.map { i -> p.id?.let { live?.action(itemKey(it, "items", i)) } }
  val does: (CarouselItem) -> Tap = { item ->
    val thing = !steps && hasPicture(item.image, item.photo, item.find)
    tapOf(if (thing) TapKind.CarouselItem else TapKind.CarouselText, item.to, bound, acts.getOrNull(p.items.indexOfFirst { it === item }), chat = say != null)
  }
  val pick: (Int, CarouselItem) -> Unit = { i, item ->
    when {
      item.to != null -> from("$base:$i", item.to)
      acts.getOrNull(i) != null -> if (does(item) != Tap.None) p.id?.let { tap(itemKey(it, "items", i)) }
      picked.bind(i) -> Unit
      does(item) == Tap.None -> Unit
      say != null -> { picked.set(i); press(group, item.title) { say(item.title) } }
      else -> picked.set(i)
    }
  }
  // A text card is as wide as a photo card at the size each variant had, and follows the web's widths at the others.
  fun text(width: Dp) = if (size == null || size == PieceSize.Md) width else v.carouselText[size]
  when (p.variant) {
    CarouselVariant.Poster -> v.carouselPoster[size].let { (w, h) -> Cards(base, p.items, chosen, w, h, 22.dp, true, pick, text(w), does = does) }
    CarouselVariant.Tiles -> v.carouselPhoto[size].let { (w, h) -> Cards(base, p.items, chosen, w, h, 20.dp, true, pick, text(w), does = does) }
    CarouselVariant.Steps -> v.carouselStep[size].let { (w, h) -> Cards(base, p.items, chosen, w, h, 20.dp, true, pick, text(w), numbered = true, does = does) }
    CarouselVariant.Versus ->
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        p.items.chunked(2).forEachIndexed { r, row ->
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEachIndexed { j, item -> Box(Modifier.weight(1f)) { PhotoCard("$base:${r * 2 + j}", item, chosen == r * 2 + j, null, v.carouselVersus[size], 22.dp, true, tap = does(item)) { pick(r * 2 + j, item) } } }
            if (row.size == 1) Box(Modifier.weight(1f)) {}
          }
        }
      }
    CarouselVariant.List -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      p.items.forEachIndexed { i, item ->
        val alpha by animateFloatAsState(cardAlpha(i, chosen, LocalRichLook.current.dimmedAlpha), LocalMotion.current.press(), label = "chosen")
        Box(Modifier.alpha(alpha)) { ListCard("$base:$i", item, chosen == i, v.carouselList[size], does(item)) { pick(i, item) } }
      }
    }
    CarouselVariant.Lead -> LeadCards(base, p.items, chosen, v.carouselLead[size], pick, does)
    null -> v.carouselPhoto[size].let { (w, h) -> Cards(base, p.items, chosen, w, h, 20.dp, false, pick, text(w), does = does) }
  }
}

@Composable
private fun Cards(base: String, items: List<CarouselItem>, chosen: Int, width: Dp, photoHeight: Dp, radius: Dp, chips: Boolean, pick: (Int, CarouselItem) -> Unit, textWidth: Dp = width, numbered: Boolean = false, does: (CarouselItem) -> Tap = { Tap.None }) {
  val look = LocalRichLook.current
  val state = rememberLazyListState()
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // The row settles on a card when let go, and the cards that were not chosen dim once one was.
    LazyRow(state = state, flingBehavior = rememberSnapFlingBehavior(state), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      itemsIndexed(items) { i, item ->
        val alpha by animateFloatAsState(cardAlpha(i, chosen, look.dimmedAlpha), LocalMotion.current.press(), label = "chosen")
        Box(Modifier.alpha(alpha)) {
          val step = if (numbered) i + 1 else null
          if (hasPicture(item.image, item.photo, item.find)) PhotoCard("$base:$i", item, chosen == i, width, photoHeight, radius, chips, step, does(item)) { pick(i, item) } else TextCard("$base:$i", item, textWidth, step, chosen == i, does(item)) { pick(i, item) }
        }
      }
    }
    if (state.canScrollForward || state.canScrollBackward) CarouselDots(items.size, activeDot(state.firstVisibleItemIndex, state.canScrollForward, items.size))
  }
}

@Composable
private fun PhotoCard(key: String, item: CarouselItem, on: Boolean, width: Dp?, photoHeight: Dp, radius: Dp, chip: Boolean, step: Int? = null, tap: Tap = Tap.Local, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val image = item.photo?.let { rememberAsset("photos", it) }
  Column((if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()).opensFrom(key, radius).tapped(tap, RoundedCornerShape(radius), onClick), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Box(Modifier.fillMaxWidth().height(photoHeight).clip(RoundedCornerShape(radius)).background(colors.surfaceContainer)) {
      Picture(item.image, image, item.title, Modifier.matchParentSize(), find = item.find)
      PickMark(tap, on, Modifier.align(Alignment.TopEnd).padding(8.dp), overPhoto = true)
      // A step's number sits at the foot of its photo, so its meta moves to the top.
      if (chip && item.meta != null) Mark(item.meta, Modifier.align(if (step != null) Alignment.TopStart else Alignment.BottomStart))
      if (step != null) StepNumber(step, Modifier.align(Alignment.BottomEnd).padding(8.dp))
    }
    Text(item.title, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
    if (item.text != null) Meta(item.text)
    if (!chip && item.meta != null) Meta(item.meta)
  }
}

@Composable
private fun TextCard(key: String, item: CarouselItem, width: Dp?, step: Int? = null, on: Boolean = false, tap: Tap = Tap.Local, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column((if (width != null) Modifier.width(width) else Modifier.fillMaxWidth()).background(if (on) colors.surfaceContainer else colors.surfaceVariant, RoundedCornerShape(18.dp)).opensFrom(key, 18.dp).tapped(tap, RoundedCornerShape(18.dp), onClick).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
      Box(Modifier.weight(1f)) {
        if (step != null) StepNumber(step, size = 36.dp)
        else lucide(leadIcon(item.icon))?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
      }
      PickMark(tap, on, Modifier, overPhoto = false)
    }
    Text(item.title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    if (item.text != null) Meta(item.text)
    if (item.meta != null) Text(item.meta, style = MaterialTheme.typography.labelSmall, modifier = Modifier.background(colors.surfaceContainer, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp))
  }
}

/** The first one in front, with its photo across the width, and the others waiting below it as small rows. Nothing dims. */
@Composable
private fun LeadCards(base: String, items: List<CarouselItem>, chosen: Int, photoHeight: Dp, pick: (Int, CarouselItem) -> Unit, does: (CarouselItem) -> Tap) {
  val colors = MaterialTheme.colorScheme
  val small = LocalVariantLook.current.carouselLeadSmall
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    items.forEachIndexed { i, item ->
      val key = "$base:$i"
      if (i == 0) {
        if (hasPicture(item.image, item.photo, item.find)) PhotoCard(key, item, chosen == i, null, photoHeight, 20.dp, true, tap = does(item)) { pick(i, item) }
        else TextCard(key, item, null, on = chosen == i, tap = does(item)) { pick(i, item) }
      } else {
        val image = item.photo?.let { rememberAsset("photos", it) }
        Row(
          Modifier.fillMaxWidth().opensFrom(key, 14.dp).tapped(does(item), RoundedCornerShape(14.dp)) { pick(i, item) },
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (hasPicture(item.image, item.photo, item.find)) Box(Modifier.size(small).clip(RoundedCornerShape(14.dp)).background(colors.surfaceContainer)) {
            Picture(item.image, image, item.title, Modifier.matchParentSize(), find = item.find)
            if (chosen == i) lucide("check")?.let { Icon(it, null, Modifier.align(Alignment.Center).size(22.dp).background(colors.primary, CircleShape).padding(5.dp), tint = colors.onPrimary) }
          }
          else Box(Modifier.size(small).background(colors.surfaceContainer, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            lucide(leadIcon(item.icon))?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant) }
          }
          Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (item.text != null) Meta(item.text)
          }
          TapMark(does(item))
        }
      }
    }
  }
}

@Composable
private fun ListCard(key: String, item: CarouselItem, on: Boolean, picture: Dp, tap: Tap = Tap.Local, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val image = item.photo?.let { rememberAsset("photos", it) }
  Row(
    // Chosen is a tone, not an outline (docs/DESIGN.md).
    Modifier.fillMaxWidth().background(if (on) colors.surfaceContainerHighest else colors.surfaceVariant, RoundedCornerShape(22.dp)).opensFrom(key, 22.dp).tapped(tap, RoundedCornerShape(22.dp), onClick).padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 14.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (hasPicture(item.image, item.photo, item.find)) Picture(item.image, image, item.title, Modifier.size(picture).clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainer), find = item.find)
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
      Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
      if (item.text != null) Meta(item.text)
    }
    if (item.meta != null) Text(item.meta, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    TapMark(tap)
  }
}

/** A press on what can be tapped, and none on what cannot (ui/render/Taps.kt). */
@Composable
internal fun Modifier.tapped(tap: Tap, shape: Shape, onClick: () -> Unit): Modifier =
  if (tap == Tap.None) this else pressTone(shape, onClick = onClick)

/**
 * The corner of a card that can be picked: the chosen one carries a check on the fill tone; one that can be picked here
 * carries a plain disc, the place the check will take; one that asks the agent carries the send arrow. Over a photo the
 * disc is glass. One that opens a page carries the chevron. A card that does nothing has no mark.
 */
@Composable
private fun PickMark(tap: Tap, on: Boolean, modifier: Modifier, overPhoto: Boolean) {
  val colors = MaterialTheme.colorScheme
  val look = LocalBasicLook.current
  val disc = Modifier.size(look.markDisc)
  // Over a photo the disc takes the page's own tone, so it reads on a white product shot as on a dark one.
  val ground = if (overPhoto) disc.background(colors.background.copy(alpha = look.markOverPhoto), CircleShape) else disc.background(colors.surfaceContainer, CircleShape)
  when {
    on -> lucide("check")?.let { Icon(it, null, modifier.then(disc).background(colors.primary, CircleShape).padding(6.dp), tint = colors.onPrimary) }
    tap == Tap.Asks -> Box(modifier.then(ground), contentAlignment = Alignment.Center) { lucide(look.asksIcon)?.let { Icon(it, null, Modifier.size(look.markGlyph), tint = colors.onSurface) } }
    tap == Tap.Local -> Box(modifier.then(ground))
    tap == Tap.Opens -> Box(modifier.then(ground), contentAlignment = Alignment.Center) { lucide(look.opensIcon)?.let { Icon(it, null, Modifier.size(look.markGlyph + 2.dp), tint = colors.onSurface) } }
    else -> Unit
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
      PieceAvatar(p.icon ?: "bot", p.name, size, agent = profileIsAgent(p.icon, LocalAvatarSettings.current), working = p.status == Status.Working, paused = p.status == Status.Paused)
      Column(Modifier.weight(1f)) {
        Text(p.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
        if (p.role.isNotBlank()) Meta(p.role)
      }
      p.actions?.forEach { a ->
        val primary = a.primary == true
        Row(
          Modifier.height(34.dp).alpha(if (tapOf(TapKind.ProfileAction, a.to) == Tap.None) dev.medra.app.ui.render.basic.LocalBasicLook.current.inertAlpha else 1f)
            .background(if (primary) colors.primary else colors.surfaceContainer, CircleShape).pressTone(CircleShape, enabled = a.to != null) { a.to?.let(go) }.padding(horizontal = if (primary) 14.dp else 9.dp),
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
    // Tags are read, not tapped, so they are words in a line and not pills that look like options.
    p.tags?.takeIf { it.isNotEmpty() }?.let { tags -> Meta(tags.joinToString(" · ")) }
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
    PieceAvatar(t.icon, t.agent, LocalAvatarSettings.current.rowDp.dp, agent = true, working = t.working == true)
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
            PieceAvatar(m.icon, m.name ?: "", LocalAvatarSettings.current.tagDp.dp, agent = m.agent == true)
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

private fun trimNum(v: Double) = if (v == Math.rint(v)) v.toLong().toString() else "%.1f".format(v)

@Composable
fun PieceCard(p: Piece.Card) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(20.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (p.title != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      lucide(appIcon(p.app))?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
      Text(p.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.onSurfaceVariant)
    }
    ChoiceGroup(p.id, p.children) { p.children.forEach { PieceView(it) } }
  }
}

@Composable
fun PieceGroup(p: Piece.Group) {
  // A row wraps onto the next line when its pieces do not fit, instead of squeezing the last one.
  // Stats drawn together take one look and one scale (statGroup), and a row of stats shares its height so their bars line up.
  val shared = remember(p.children) { statGroup(p.children) }
  val child: @Composable (Piece) -> Unit = { c -> if (c is Piece.Stat) CompositionLocalProvider(LocalStatShared provides shared) { PieceView(c) } else PieceView(c) }
  ChoiceGroup(p.id, p.children) {
    if (p.layout == Layout.Row && p.children.size > 1 && p.children.all { it is Piece.Stat }) StatRow(p.children, child)
    else if (p.layout == Layout.Row) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
      p.children.forEach { c -> if (c is Piece.Stat) Box(Modifier.widthIn(min = StatRowMin).weight(1f)) { child(c) } else child(c) }
    }
    else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { p.children.forEach { child(it) } }
  }
}

/** The least room a stat takes beside others before the row wraps, as the web's `flex: 1 1 96px`. */
private val StatRowMin = 96.dp

/** Stats side by side in equal widths, as many to a line as fit, each line as tall as its tallest so the bars sit level. */
@Composable
private fun StatRow(stats: List<Piece>, child: @Composable (Piece) -> Unit) {
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val gap = 8.dp
    val perLine = ((maxWidth + gap) / (StatRowMin + gap)).toInt().coerceIn(1, stats.size)
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
      stats.chunked(perLine).forEach { line ->
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
          line.forEach { s -> Box(Modifier.weight(1f).fillMaxHeight()) { CompositionLocalProvider(LocalStatInRow provides true) { child(s) } } }
          repeat(perLine - line.size) { Spacer(Modifier.weight(1f)) }
        }
      }
    }
  }
}
