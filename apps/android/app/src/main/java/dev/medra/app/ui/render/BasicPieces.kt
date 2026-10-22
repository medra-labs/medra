package dev.medra.app.ui.render

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.lerp
import dev.medra.app.contract.ButtonKind
import dev.medra.app.contract.CalloutVariant
import dev.medra.app.contract.Emphasis
import dev.medra.app.contract.Piece
import dev.medra.app.contract.PieceSize
import dev.medra.app.contract.RowLead
import dev.medra.app.contract.Tone
import dev.medra.app.R
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.goFrom
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.wipe
import dev.medra.app.ui.render.basic.CheckBox
import dev.medra.app.ui.render.basic.LocalBasicLook
import dev.medra.app.ui.render.basic.SegmentStyle
import dev.medra.app.ui.render.basic.Segments
import dev.medra.app.ui.render.rich.Picture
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
  val motion = LocalMotion.current
  val group = LocalChoiceGroup.current
  val choice = rememberChoice(group, p.label)
  val press = rememberPress()
  val does = tapOf(TapKind.Button, p.to, action = actionOf(p.id), chat = say != null)
  // A button the person chose takes the fill tone, as a chosen thing does; the others of its group step back.
  val solid = p.kind != ButtonKind.Soft || choice == ChoiceLook.Chosen
  val ground by animateColorAsState(if (solid) colors.primary else colors.surfaceContainer, motion.press(), label = "button tone")
  val ink by animateColorAsState(if (solid) colors.onPrimary else colors.onSurface, motion.press(), label = "button ink")
  val live = does != Tap.None
  Row(
    Modifier.alpha(if (live) 1f else LocalBasicLook.current.inertAlpha).stepsBack(choice, LocalBasicLook.current.steppedBackAlpha).background(ground, CircleShape)
      .chosenSemantics(choice)
      .opensFrom("button:${p.id ?: p.label}", 24.dp)
      .then(
        if (!live) Modifier
        else Modifier.pressTone(CircleShape) {
          when {
            p.to != null -> from("button:${p.id ?: p.label}", p.to)
            does == Tap.Asks -> p.id?.let { id -> press(group, p.label) { tap(id) } } ?: say?.let { s -> press(group, p.label) { s(p.label) } }
            else -> p.id?.let(tap)
          }
        },
      )
      .padding(start = 18.dp, end = if (does == Tap.Asks || does == Tap.Opens) 14.dp else 18.dp, top = 11.dp, bottom = 11.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // The words give way first, so the arrow stays when a long label fills the line.
    Text(p.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = ink)
    AsksGlyph(does, ink)
    OpensGlyph(does, ink)
  }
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

/**
 * A row. What leads it is its picture (falling back to its app and its icon), its icon, or its meta set large as a figure
 * (`lead`). A tone shows on its meta and, with an icon, on a round mark behind the icon. Emphasis puts it on a tile, size
 * scales its picture and words.
 */
@Composable
fun PieceRow(p: Piece.Row) {
  val go = LocalGo.current
  val tap = LocalTap.current
  val say = LocalSay.current
  val from = goFrom(go)
  val colors = MaterialTheme.colorScheme
  val group = LocalChoiceGroup.current
  val choice = rememberChoice(group, p.title)
  val press = rememberPress()
  val look = pieceLook(p)
  val v = LocalVariantLook.current
  val ink = inks(look.emphasis)
  val scale = look.size
  val boxed = look.emphasis != Emphasis.Ghost
  val figure = look.lead == RowLead.Figure && p.meta != null
  val does = tapOf(TapKind.Row, p.to, action = actionOf(p.id), chat = say != null)
  // A row the person chose sits on a calm tone; the others of its group step back.
  val ground by animateColorAsState(if (choice == ChoiceLook.Chosen) colors.surfaceContainer else colors.surfaceContainer.copy(alpha = 0f), LocalMotion.current.press(), label = "row tone")
  Row(
    Modifier.fillMaxWidth().stepsBack(choice, LocalBasicLook.current.steppedBackAlpha)
      // The tone reaches a little past the row's sides, so its words stay where they were.
      .drawBehind { val out = if (boxed) 0f else 8.dp.toPx(); drawRoundRect(ground, Offset(-out, 0f), Size(size.width + 2 * out, size.height), CornerRadius(12.dp.toPx())) }
      .then(if (boxed) Modifier.background(ink.ground, RoundedCornerShape(16.dp)) else Modifier)
      .chosenSemantics(choice).opensFrom("row:${p.id ?: p.title}", 12.dp)
      .then(
        // A row that is only there to read takes no press, so it does not look like something to tap.
        if (does == Tap.None) Modifier
        else Modifier.pressTone(RoundedCornerShape(12.dp)) {
          when {
            p.to != null -> from("row:${p.id ?: p.title}", p.to)
            does == Tap.Asks -> p.id?.let { id -> press(group, p.title) { tap(id) } }
            else -> p.id?.let(tap)
          }
        },
      )
      .then(if (boxed) Modifier.padding(horizontal = 12.dp, vertical = 10.dp) else Modifier.padding(vertical = v.rowPadY[scale])),
    verticalAlignment = if (figure) Alignment.Top else Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(if (scale == PieceSize.Sm) 10.dp else 12.dp),
  ) {
    val photo = p.photo?.let { rememberAsset("photos", it) }
    val icon = lucide(leadIcon(p.icon) ?: appIcon(p.app))
    val toned = look.tone != null && look.tone != Tone.Neutral
    when {
      figure -> Text(p.meta!!, Modifier.widthIn(min = v.rowFigureMin[scale]), style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum", fontSize = v.rowFigure[scale]), fontWeight = FontWeight.SemiBold, color = ink.fg)
      look.lead == RowLead.Picture && hasPicture(p.image, photo, p.find) ->
        Picture(p.image, photo, null, Modifier.size(v.rowPhoto[scale]).clip(RoundedCornerShape(v.rowPhotoRadius[scale])).background(colors.surfaceContainer), find = p.find)
      icon != null && toned -> Box(Modifier.size(v.markSize.md).background(toneColor(look.tone).copy(alpha = v.markTint), CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(16.dp), tint = toneColor(look.tone))
      }
      icon != null -> Icon(icon, null, Modifier.size(20.dp), tint = ink.muted)
    }
    Column(Modifier.weight(1f)) {
      Text(p.title, style = MaterialTheme.typography.bodyLarge.copy(fontSize = v.rowTitle[scale]), fontWeight = FontWeight.Medium, color = ink.fg)
      if (p.text != null) Meta(p.text, color = ink.muted)
    }
    if (p.meta != null && !figure) Meta(p.meta, color = if (ink.solid) ink.fg else if (toned) toneColor(look.tone) else ink.muted)
    TapMark(does, ground = if (boxed) ink.raised else MaterialTheme.colorScheme.surfaceContainer, tint = ink.fg)
  }
}

/** The sign a callout carries for its tone. */
private fun toneSign(tone: Tone?): String =
  when (tone) {
    Tone.Ok -> "check"
    Tone.Warn -> "triangle-alert"
    Tone.Danger -> "octagon-alert"
    Tone.Local -> "smartphone"
    Tone.Remote -> "cloud"
    else -> "info"
  }

/**
 * Something that needs attention. Its tone shows on the title (`title`, the default), only in a round mark with the tone's
 * sign (`quiet`), or in the mark and a tinted ground for what is at stake (`tinted`). Size sm fits it in one line with its
 * mark. A call from before the variants keeps its old look: warn and danger take a soft tint of their colour.
 */
@Composable
fun PieceCallout(p: Piece.Callout) {
  val icon = lucide(appIcon(p.app))
  val colors = MaterialTheme.colorScheme
  val look = pieceLook(p)
  val v = LocalVariantLook.current
  val ink = inks(look.emphasis)
  val scale = look.size
  val tone = look.tone
  val named = tone != null && tone != Tone.Neutral
  val tint = toneColor(tone)
  val old = p.variant == null && p.emphasis == null && p.size == null
  val tinted = look.variant == CalloutVariant.Tinted && named && !ink.solid
  val ground = when {
    old && (tone == Tone.Warn || tone == Tone.Danger) -> tint.copy(alpha = LocalBasicLook.current.calloutTint)
    tinted -> lerp(colors.background, tint, v.calloutTinted)
    else -> ink.ground
  }
  val sm = scale == PieceSize.Sm
  val pad = when {
    look.emphasis == Emphasis.Ghost && !tinted -> Modifier.padding(vertical = 4.dp)
    sm -> Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
    else -> Modifier.padding(v.calloutPad[scale])
  }
  val titleColor = if (look.variant == CalloutVariant.Title && named && !ink.solid) tint else ink.fg
  val title = MaterialTheme.typography.bodyMedium.copy(fontSize = v.calloutTitle[scale])
  val body = MaterialTheme.typography.bodyMedium.copy(fontSize = v.calloutText[scale])
  Row(
    Modifier.fillMaxWidth().background(ground, RoundedCornerShape(18.dp)).then(pad),
    horizontalArrangement = Arrangement.spacedBy(if (sm) 10.dp else 12.dp),
    verticalAlignment = if (sm) Alignment.CenterVertically else Alignment.Top,
  ) {
    if (look.variant != CalloutVariant.Title || sm) {
      Box(Modifier.size(v.markSize[scale]).background(if (named) tint.copy(alpha = v.markTint) else ink.raised, CircleShape), contentAlignment = Alignment.Center) {
        lucide(toneSign(tone))?.let { Icon(it, null, Modifier.size(14.dp), tint = if (named) tint else ink.fg2) }
      }
    }
    // The app it comes from leads, after its sign: the end of a card is kept for the marks of what a tap does (Taps.kt).
    if (icon != null) Icon(icon, null, Modifier.size(20.dp).then(if (sm) Modifier else Modifier.padding(top = 1.dp)), tint = ink.muted)
    if (sm) FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(p.title, style = title, fontWeight = FontWeight.SemiBold, color = titleColor)
      if (p.text != null) Text(p.text, style = body, color = ink.fg2)
    }
    else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(p.title, style = title, fontWeight = FontWeight.SemiBold, color = titleColor)
      if (p.text != null) Text(p.text, style = body, color = if (old) colors.onSurfaceVariant else ink.fg2)
    }
  }
}

/**
 * A row of pills where one is picked. A tap picks it here and writes the pick to the piece's variable when it has one;
 * without one it jumps if the option names a step, or tells the assistant. The chosen one is a tone, and the tone changes over the press time.
 */
@Composable
fun Pills(options: List<Pair<String, Int?>>, selected: Int?, id: String? = null, bound: Int? = null) {
  val go = LocalGo.current
  val say = LocalSay.current
  val pick = rememberPicked(id, bound, selected ?: -1)
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val labels = options.map { it.first }
  val group = remember(labels) { optionsGroup(labels) }
  val chosen = chosenIndex(group, labels)
  val press = rememberPress()
  val back = LocalBasicLook.current.steppedBackAlpha
  val bound = isBound(id, "selected")
  val chat = say != null
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    options.forEachIndexed { i, (label, to) ->
      val does = tapOf(TapKind.Chip, to, bound, chat = chat)
      val on = i == (chosen ?: pick.index)
      val ground by animateColorAsState(if (on) colors.primary else colors.surfaceContainer, motion.press(), label = "chip tone")
      val ink by animateColorAsState(if (on) colors.onPrimary else colors.onSurface, motion.press(), label = "chip ink")
      val look = choiceLook(LocalChoices.current?.chosen.orEmpty(), group, label)
      Row(
        Modifier.stepsBack(look, back).background(ground, CircleShape).chosenSemantics(look)
          .pressTone(CircleShape, role = if (does == Tap.Local) Role.RadioButton else Role.Button) {
            if (!pick.bind(i)) { pick.set(i); to?.let(go) ?: say?.let { s -> press(group, label) { s(label) } } }
          }
          .padding(start = 16.dp, end = if (does == Tap.Asks) 12.dp else 16.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = ink)
        AsksGlyph(does, ink)
      }
    }
  }
}

/** Tabs: a line under the chosen one that slides to the new one. */
@Composable
fun PieceTabs(p: Piece.Tabs) {
  val go = LocalGo.current
  val say = LocalSay.current
  val pick = rememberPicked(p.id, p.selected, p.options.indexOfFirst { it.selected == true }.coerceAtLeast(0))
  val labels = p.options.map { it.label }
  val group = remember(labels) { optionsGroup(labels) }
  val chosen = chosenIndex(group, labels)
  val press = rememberPress()
  val bound = isBound(p.id, "selected")
  val asks = { i: Int -> tapOf(TapKind.Tab, p.options[i].to, bound, chat = say != null) == Tap.Asks }
  Segments(labels, chosen ?: pick.index, SegmentStyle.Underline, steppedBack = { chosen != null && it != chosen }, asks = asks) { i ->
    if (!pick.bind(i)) {
      pick.set(i)
      p.options[i].to?.let(go) ?: say?.let { s -> press(group, labels[i]) { s(labels[i]) } }
    }
  }
}

@Composable
fun PieceChips(p: Piece.Chips) = Pills(p.options.map { it.label to it.to }, p.options.indexOfFirst { it.selected == true }, p.id, p.selected)

/** A choice between a few: a tray with one fill that slides to the option picked. */
@Composable
fun PieceChoice(p: Piece.Choice) {
  val say = LocalSay.current
  val pick = rememberPicked(p.id, p.selected, p.selected)
  val group = remember(p.options) { optionsGroup(p.options) }
  val chosen = chosenIndex(group, p.options)
  val press = rememberPress()
  val asks = tapOf(TapKind.Choice, bound = isBound(p.id, "selected"), chat = say != null) == Tap.Asks
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Meta(p.label)
    Segments(p.options, chosen ?: pick.index, SegmentStyle.Pill, steppedBack = { chosen != null && it != chosen }, asks = { asks }) { i ->
      if (!pick.bind(i)) {
        pick.set(i)
        say?.let { s -> press(group, p.options[i]) { s(p.options[i]) } }
      }
    }
  }
}

/** A chosen element says so to TalkBack; one that stepped back is still there to choose. */
internal fun Modifier.chosenSemantics(look: ChoiceLook): Modifier =
  if (look == ChoiceLook.Plain) this else semantics { selected = look == ChoiceLook.Chosen }

/**
 * Items the person ticks. On a screen a model wrote, a tap ticks or unticks and the ticked texts go to the variable the
 * list is bound to, so they stay in the answer and travel with a button that sends them. In a scenario nothing answers
 * back, so a tap does nothing and only what the scenario marked as done shows ticked.
 */
@Composable
fun PieceChecklist(p: Piece.Checklist) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val live = LocalLive.current
  // Ticks that are kept on the screen take a box to tick; a list that keeps nothing is read, so it has no boxes.
  val interactive = live != null && tapOf(TapKind.Checklist, bound = isBound(p.id, "ticked")) == Tap.Local
  var ticked by remember(p.ticked, p.items) { mutableStateOf(p.ticked?.toSet() ?: p.items.filter { it.done == true }.map { it.text }.toSet()) }
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    p.items.forEach { item ->
      val done = item.text in ticked
      val ink by animateColorAsState(if (done) colors.onSurfaceVariant else colors.onSurface, motion.press(), label = "check ink")
      Row(
        Modifier.fillMaxWidth().then(
          if (!interactive) Modifier
          else Modifier.pressTone(RoundedCornerShape(12.dp), role = Role.Checkbox) {
            ticked = if (done) ticked - item.text else ticked + item.text
            live?.write(p.id!!, "ticked", p.items.map { it.text }.filter { it in ticked })
          },
        ).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (interactive) CheckBox(done) else ReadMark(done)
        Text(item.text, style = MaterialTheme.typography.bodyMedium, color = ink)
      }
    }
  }
}

/** A line of a list that is only read: a check when it is done, a dot when it is not. Neither looks like a box to tick. */
@Composable
private fun ReadMark(done: Boolean) {
  val colors = MaterialTheme.colorScheme
  Box(Modifier.size(LocalBasicLook.current.checkSize), contentAlignment = Alignment.Center) {
    if (done) lucide("check")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant) }
    else Box(Modifier.size(6.dp).background(colors.onSurfaceVariant, CircleShape))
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

/** The question as it sits in the bar: a tray with the words, a caret that blinks while they are being written, and a send button that takes the fill tone once they are ready. */
@Composable
fun PieceAsk(p: Piece.Ask) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val ready = p.typing != true
  val ground by animateColorAsState(if (ready) colors.primary else colors.surfaceContainer, motion.wipe(), label = "send tone")
  val ink by animateColorAsState(if (ready) colors.onPrimary else colors.onSurfaceVariant, motion.wipe(), label = "send ink")
  val blink = if (p.typing == true && !motion.reduced && motion.shimmerMillis > 0) {
    val turn = rememberInfiniteTransition(label = "caret")
    turn.animateFloat(1f, 0f, infiniteRepeatable(keyframes { durationMillis = motion.shimmerMillis; 1f at 0; 1f at motion.shimmerMillis / 2; 0f at motion.shimmerMillis / 2 + 1 }, RepeatMode.Restart), label = "blink").value
  } else 1f
  Row(
    Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(26.dp)).padding(start = 20.dp, top = 6.dp, end = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Text(p.text, Modifier.weight(1f).padding(vertical = 8.dp), style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
    if (p.typing == true) Box(Modifier.width(1.5.dp).height(18.dp).alpha(blink).background(colors.onSurface))
    Box(Modifier.size(40.dp).background(ground, CircleShape), contentAlignment = Alignment.Center) {
      lucide("arrow-up")?.let { Icon(it, stringResource(R.string.send), Modifier.size(18.dp), tint = ink) }
    }
  }
}
