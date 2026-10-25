package dev.medra.app.ui.actions

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.medra.app.contract.Tone
import dev.medra.app.settings.ActionSettings
import dev.medra.app.ui.components.IconSwap
import dev.medra.app.ui.motion.ElasticEase
import dev.medra.app.ui.motion.blurLeft
import dev.medra.app.ui.motion.canBlur
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.toneColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** `Ghost` has no fill at rest, for a row of quiet actions or a card. */
enum class ActionVariant { Solid, Ghost }

/**
 * `Icon` keeps only the icon, in the square of the other icon buttons. `Compact` is an icon alone at rest, round, that
 * gathers while it works and widens into what happened, for a header with no room for a word.
 */
enum class ActionSize { Md, Icon, Compact }

/**
 * An action that tells how it went, kept inside its own button (elastic-ui's ActionButton). Pressed, it gathers into a
 * round button around a turning arc, its word going out of focus; done, it widens again into what happened, its icon
 * turned into a check and its word into the next; a moment later it is itself again. If it fails it widens into that,
 * tinted with the danger colour. Its width changes for real, on the library's curve; nothing leaves the button and the
 * page around it never moves.
 *
 * [action] says whether it worked. The outcome labels are kept as they were when it was pressed, so an action that changes
 * what the button is (pause becoming resume) still reports itself in its own words. [onBusy] tells when it leaves rest and
 * comes back, for a screen that holds back a change of its own until the outcome has been read.
 */
@Composable
fun ActionButton(
  label: String,
  doneLabel: String,
  errorLabel: String,
  modifier: Modifier = Modifier,
  workingLabel: String = label,
  icon: String = "arrow-right",
  variant: ActionVariant = ActionVariant.Solid,
  size: ActionSize = ActionSize.Md,
  enabled: Boolean = true,
  onBusy: (Boolean) -> Unit = {},
  action: suspend () -> Boolean,
) {
  val look = actionSettings()
  val scope = rememberCoroutineScope()
  var phase by remember { mutableStateOf(ActionPhase.Rest) }
  var kept by remember { mutableStateOf<ActionLabels?>(null) }
  val live = ActionLabels(label, workingLabel, doneLabel, errorLabel)
  LaunchedEffect(phase) {
    onBusy(phase != ActionPhase.Rest)
    if (phase == ActionPhase.Done || phase == ActionPhase.Failed) {
      delay(look.resultMillis.toLong())
      phase = ActionPhase.Rest
    }
  }
  ActionButtonFace(
    phase,
    if (phase == ActionPhase.Rest) live else kept ?: live,
    icon,
    onClick = {
      if (phase.pressable() && enabled) {
        kept = live
        phase = ActionPhase.Working
        scope.launch {
          val worked = try { action() } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
          phase = if (worked) ActionPhase.Done else ActionPhase.Failed
        }
      }
    },
    modifier,
    variant,
    size,
    enabled,
  )
}

/**
 * The button of an [ActionButton] for a phase somebody else keeps, such as a retry whose work is the conversation's.
 * Going back to rest after a result is the caller's to do.
 */
@Composable
fun ActionButtonFace(
  phase: ActionPhase,
  labels: ActionLabels,
  icon: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  variant: ActionVariant = ActionVariant.Solid,
  size: ActionSize = ActionSize.Md,
  enabled: Boolean = true,
) {
  val look = actionSettings()
  val colors = MaterialTheme.colorScheme
  val iconOnly = size == ActionSize.Icon
  val working = phase == ActionPhase.Working
  // A compact button has no word at rest or while it works; only what happened widens it.
  val wordless = working || (size == ActionSize.Compact && phase == ActionPhase.Rest)
  val failed = phase == ActionPhase.Failed
  val danger = toneColor(Tone.Danger)
  val toneSpec = tween<androidx.compose.ui.graphics.Color>(look.widthMillis, easing = ElasticEase.Emphasized)
  val fill by animateColorAsState(
    when {
      failed -> lerp(colors.surface, danger, look.dangerTint)
      variant == ActionVariant.Ghost -> colors.surface.copy(alpha = 0f)
      else -> colors.primary
    },
    toneSpec,
    label = "action fill",
  )
  val ink by animateColorAsState(
    when {
      failed -> danger
      variant == ActionVariant.Ghost -> colors.onSurfaceVariant
      else -> colors.onPrimary
    },
    toneSpec,
    label = "action ink",
  )
  val height = look.size
  // A pill with a word, a square with an icon alone; the square turns round while it works.
  val corner by animateDpAsState(if (!iconOnly || working) height / 2 else SquareCorner, tween(look.widthMillis, easing = ElasticEase.Emphasized), label = "action corner")
  val shape = RoundedCornerShape(corner)
  val side = (height - look.glyph) / 2
  val word by animateFloatAsState(if (wordless) 0f else 1f, tween(look.widthMillis, easing = ElasticEase.Emphasized), label = "action word")
  val blur = with(LocalDensity.current) { look.blur.toPx() }
  val name = labels.name(phase)
  val body = Modifier
    // What cannot be tapped says so before it is tapped: dimmed, and disabled for TalkBack.
    .alpha(actionAlpha(enabled, look))
    .clip(shape)
    .background(fill)
    .pressTone(shape, enabled = phase.pressable() && enabled, role = Role.Button, onClick = onClick)
    .let { if (iconOnly) it.size(height) else it.animateContentSize(tween(look.widthMillis, easing = ElasticEase.Emphasized)).height(height) }
    .semantics(mergeDescendants = true) {
      if (iconOnly || size == ActionSize.Compact) contentDescription = name
      if (working) stateDescription = name
      if (!enabled) disabled()
    }
  val face = @Composable {
    Row(
      if (iconOnly) Modifier.size(height) else Modifier.padding(start = side, end = if (wordless) side else side + 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = if (iconOnly) Arrangement.Center else Arrangement.Start,
    ) {
      // The icon, or the check once done; the turning arc takes its place while it works.
      Box(Modifier.size(look.glyph), contentAlignment = Alignment.Center) {
        Box(Modifier.glyphLayer(!working)) { IconSwap(phase == ActionPhase.Done) { done -> Glyph(if (done) "check" else icon, ink) } }
        ArcSpinner(working, ink, Modifier.size(look.glyph).glyphLayer(working, look.spinnerDelayMillis))
      }
      // Its word: out of focus and folded while it works, turning into the next once it is back. Its room folds at once
      // and the button's width follows it over the animation, so the word is cut by the button's edge as it goes.
      if (!iconOnly) {
        Box(
          Modifier
            .layout { measurable, _ ->
              val placed = measurable.measure(Constraints())
              val gap = 8.dp.roundToPx()
              layout(if (wordless) 0 else gap + placed.width, placed.height) { placed.place(gap, 0) }
            }
            .graphicsLayer {
              alpha = word
              val r = blurLeft(word, blur)
              if (canBlur() && r > 0.5f) renderEffect = BlurEffect(r, r, TileMode.Decal)
            }
            .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
          MorphText(labels.word(phase)) { Text(it, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, softWrap = false) }
        }
      }
    }
  }
  if (iconOnly) Hint(name, modifier, forceShown = phase != ActionPhase.Rest) { Box(body, contentAlignment = Alignment.CenterStart) { face() } }
  else Box(modifier.then(body), contentAlignment = Alignment.CenterStart) { face() }
}

/** How visible an action button is: whole while it can be tapped, [ActionSettings.disabledAlpha] while it cannot. */
internal fun actionAlpha(enabled: Boolean, look: ActionSettings): Float = if (enabled) 1f else look.disabledAlpha
