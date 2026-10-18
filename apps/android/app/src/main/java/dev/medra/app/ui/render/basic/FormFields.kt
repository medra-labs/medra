package dev.medra.app.ui.render.basic

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Field
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.close
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.LocalLive
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide

/**
 * The fields of a form, drawn as elastic-ui draws its own: a field is a tray a tone off the page with no line, and it
 * lifts one tone on focus. A select unfolds in place, a slider is a tray with a fill and one plain thumb, and a switch
 * is a track a knob slides along. [options] names the choices of a select; the contract carries none today, so a select
 * without any only shows its value. On a screen a model wrote, [id] names the form and a change goes to the `$variable` the
 * field was written with (`fields/2/value`, or `fields/2/on` for a switch); a field with no variable keeps its value here.
 */
@Composable
fun BasicForm(fields: List<Field>, options: (Field.Select) -> List<String> = { emptyList() }, id: String? = null) {
  val live = LocalLive.current
  fun write(i: Int, key: String, value: Any?) { if (id != null) live?.write(id, "fields/$i/$key", value) }
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    fields.forEachIndexed { i, f ->
      when (f) {
        is Field.Select -> FormSelect(f.label, f.value, options(f))
        is Field.Text -> FormText(f.label, f.value) { write(i, "value", it) }
        is Field.Slider -> FormSlider(f) { write(i, "value", it) }
        is Field.Switch -> FormSwitch(f.label, f.on) { write(i, "on", it) }
      }
    }
  }
}

/** The text of a field's tray. */
@Composable
private fun fieldStyle() = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface)

@Composable
fun FormText(label: String, initial: String, onChange: (String) -> Unit = {}) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val look = LocalBasicLook.current
  // A variable that something else changed puts its new text here.
  var text by remember(initial) { mutableStateOf(initial) }
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainer else colors.surfaceVariant, motion.press(), label = "tray")
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label)
    BasicTextField(
      text,
      { text = it; onChange(it) },
      Modifier.fillMaxWidth().background(tray, RoundedCornerShape(look.trayRadius)).padding(horizontal = 14.dp, vertical = 12.dp),
      textStyle = fieldStyle(),
      cursorBrush = SolidColor(colors.onSurface),
      singleLine = true,
      interactionSource = source,
    )
  }
}

/** A select that unfolds in place: the tray grows to hold its choices and folds back, faster, once one is picked. */
@Composable
fun FormSelect(label: String, initial: String, options: List<String>) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val look = LocalBasicLook.current
  var value by remember { mutableStateOf(initial) }
  var open by remember { mutableStateOf(false) }
  val turn by animateFloatAsState(if (open) 180f else 0f, if (open) motion.open() else motion.close(), label = "chevron")
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Meta(label)
    Column(
      Modifier.fillMaxWidth().animateContentSize(if (open) motion.open() else motion.close()).clip(RoundedCornerShape(look.trayRadius)).background(colors.surfaceVariant),
    ) {
      Row(
        Modifier.fillMaxWidth().pressTone(enabled = options.isNotEmpty(), role = Role.DropdownList) { open = !open }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        lucide("chevron-down")?.let { Icon(it, null, Modifier.size(16.dp).graphicsLayer { rotationZ = turn }, tint = colors.onSurfaceVariant) }
      }
      if (open) options.forEach { option ->
        val chosen = option == value
        // The chosen choice is a tone above the tray, not an outline.
        Text(
          option,
          Modifier.fillMaxWidth().then(if (chosen) Modifier.background(colors.surfaceContainer) else Modifier)
            .pressTone(role = Role.RadioButton) { value = option; open = false }
            .padding(horizontal = 14.dp, vertical = 11.dp),
          style = MaterialTheme.typography.bodyMedium,
          color = if (chosen) colors.onSurface else colors.onSurfaceVariant,
        )
      }
    }
  }
}

/** A tray with a fill that reaches the thumb, and one plain thumb: no halo, no outline. */
@Composable
fun FormSlider(f: Field.Slider, onChange: (Double) -> Unit = {}) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val look = LocalBasicLook.current
  val density = androidx.compose.ui.platform.LocalDensity.current
  val step = look.sliderStep(f.min, f.max)
  var value by remember { mutableDoubleStateOf(f.value) }
  // What was last sent to the variable. A value that arrives and is not it came from somewhere else, and moves the thumb;
  // the thumb itself is not moved by its own echo, which can be a frame behind the finger.
  var sent by remember { mutableDoubleStateOf(f.value) }
  LaunchedEffect(f.value) { if (f.value != sent) { value = f.value; sent = f.value } }
  fun move(v: Double) { value = v; if (v != sent) { sent = v; onChange(v) } }
  var width by remember { mutableIntStateOf(0) }
  var dragging by remember { mutableStateOf(false) }
  val thumb = with(density) { look.sliderThumb.toPx() }
  val shown by animateFloatAsState(sliderFraction(value, f.min, f.max), if (dragging) snap() else motion.press(), label = "slider")
  val text = trim(value) + (f.unit ?: "")
  val tray = colors.surfaceVariant
  val fill = colors.primary
  val knob = colors.onPrimary
  fun at(x: Float) = sliderValue(sliderFractionAt(x, width.toFloat(), thumb), f.min, f.max, step)
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Meta(f.label); Meta(text) }
    Box(
      Modifier.fillMaxWidth().height(look.sliderHeight).clip(CircleShape).background(tray)
        .onSizeChanged { width = it.width }
        .semantics { contentDescription = f.label; stateDescription = text }
        .pointerInput(f.min, f.max) { detectTapGestures { move(at(it.x)) } }
        .pointerInput(f.min, f.max) {
          detectHorizontalDragGestures(onDragStart = { dragging = true; move(at(it.x)) }, onDragEnd = { dragging = false }, onDragCancel = { dragging = false }) { change, _ ->
            move(at(change.position.x))
            change.consume()
          }
        }
        .drawBehind {
          val h = size.height
          drawRoundRect(fill, Offset.Zero, Size(sliderFillWidth(shown, size.width, thumb), h), CornerRadius(h / 2f))
          val x = thumb / 2f + shown * (size.width - thumb).coerceAtLeast(0f)
          drawCircle(knob, thumb / 2f, Offset(x, h / 2f))
        },
    )
  }
}

/** A track a knob slides along, over the closing time: faster than opening, on the one ease. */
@Composable
fun FormSwitch(label: String, initial: Boolean, onChange: (Boolean) -> Unit = {}) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val look = LocalBasicLook.current
  var on by remember(initial) { mutableStateOf(initial) }
  val track by animateColorAsState(if (on) colors.primary else colors.surfaceVariant, motion.press(), label = "track")
  val knob by animateColorAsState(if (on) colors.onPrimary else colors.onSurfaceVariant, motion.press(), label = "knob")
  val inset = (look.switchHeight - look.switchThumb) / 2
  val x by animateDpAsState(if (on) look.switchWidth - look.switchThumb - inset else inset, motion.close(), label = "knob x")
  Row(
    Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, interactionSource = null, indication = null) { on = it; onChange(it) },
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Box(Modifier.size(look.switchWidth, look.switchHeight).background(track, CircleShape)) {
      Box(Modifier.offset(x, inset).size(look.switchThumb).background(knob, CircleShape))
    }
  }
}

private fun trim(v: Double) = if (v == Math.rint(v)) v.toLong().toString() else "%.1f".format(v)
