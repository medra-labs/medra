package dev.medra.app.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.medra.app.data.ActionReach
import dev.medra.app.ui.render.basic.LocalBasicLook

/**
 * What a tap on a piece does (docs/DECISIONS.md, "Acting on a screen is never destructive"). The piece reads it before it
 * is tapped, and looks like it: what asks the agent carries the send arrow, what opens carries a chevron, what stays on
 * the screen reads as an option or a tick, and what does nothing has no press and no mark.
 */
enum class Tap {
  /** Nothing: the piece is there to look at, and does not look tappable. */
  None,

  /** It changes this screen only, where it is: a tick, a pick that shows its details, a slider. */
  Local,

  /** The agent answers it in a new message, with its own words and screen. The screen it was on stays as it was. */
  Asks,

  /** It opens something: a step of a scenario, a page, an app, a link. */
  Opens,
}

/** Every kind of thing in a screen that can be acted on. */
enum class TapKind {
  Button,
  Row,
  Chip,
  Tab,
  Choice,
  /** A carousel card that stands for a thing (it has a picture): a glove, a place, a film. */
  CarouselItem,
  /** A carousel card of words or a numbered step: something to read, not an option. */
  CarouselText,
  Day,
  Slot,
  Pin,
  Checklist,
  Tags,
  Field,
  Thread,
  ProfileAction,
  Shortcut,
  More,
}

/**
 * The one rule for what a tap on [kind] does. [to] is a scenario's step it names, [bound] whether its value is a
 * `$variable` of the screen, [action] where the action the model gave it reaches, and [chat] whether the screen is in a
 * conversation, where a pick that is not kept on the screen is said to the agent.
 *
 * - A step to go to opens it, whatever the piece.
 * - A button or a row does what its action does; outside a conversation (an app's page) an action that would ask logs to
 *   the app instead, on the page. With none, a button says its words in a conversation (as OpenUI's
 *   button without an action does); a row with none is only there to read.
 * - An option (a chip, a tab, a choice, a carousel item, a day, a time, a pin) bound to a variable picks it on the screen.
 *   Unbound, in a conversation it is said to the agent; elsewhere it is picked where it is. A carousel card of words or
 *   a step is read unless it is bound: it is not an option.
 * - Ticks, tags, form fields and "show more" stay on the screen. A ticklist that keeps nothing is only to read.
 * - A conversation row, a profile's action and a shortcut open, or a conversation row says its title in a conversation.
 */
fun tapOf(kind: TapKind, to: Int? = null, bound: Boolean = false, action: ActionReach? = null, chat: Boolean = false): Tap {
  if (to != null) return Tap.Opens
  return when (kind) {
    TapKind.Button -> when (action) {
      ActionReach.Asks -> if (chat) Tap.Asks else Tap.Local
      ActionReach.Opens -> Tap.Opens
      ActionReach.Local -> Tap.Local
      null -> if (chat) Tap.Asks else Tap.None
    }
    TapKind.Row -> when (action) {
      ActionReach.Asks -> if (chat) Tap.Asks else Tap.Local
      ActionReach.Opens -> Tap.Opens
      ActionReach.Local -> Tap.Local
      null -> Tap.None
    }
    TapKind.Chip, TapKind.Tab, TapKind.Choice, TapKind.CarouselItem, TapKind.Day, TapKind.Slot, TapKind.Pin ->
      when {
        bound -> Tap.Local
        chat -> Tap.Asks
        else -> Tap.Local
      }
    TapKind.CarouselText -> if (bound) Tap.Local else Tap.None
    TapKind.Checklist -> if (bound) Tap.Local else Tap.None
    TapKind.Tags, TapKind.Field, TapKind.More -> Tap.Local
    TapKind.Thread -> if (chat) Tap.Asks else Tap.None
    TapKind.ProfileAction -> Tap.None
    TapKind.Shortcut -> Tap.Opens
  }
}

/** Whether the screen being drawn is in a conversation, where a tap can ask the agent. */
@Composable
fun inChat(): Boolean = LocalSay.current != null

/** Whether [key] of the piece [id] is bound to a `$variable` of the screen being drawn. */
@Composable
fun isBound(id: String?, key: String): Boolean = id != null && LocalLive.current?.binds(id, key) == true

/** Where the action of the piece [id] reaches, in the screen being drawn. */
@Composable
fun actionOf(id: String?): ActionReach? {
  val live = LocalLive.current
  // A piece with an id on a screen that keeps no state was pressed through its statement, which stays on the screen.
  return id?.let { live?.action(it) ?: if (live == null) ActionReach.Local else null }
}

/**
 * The mark at the end of a row or on a card that says what a tap does: the send arrow in a disc when it asks the agent,
 * a chevron when it opens something, and nothing otherwise. [ground] is the disc's tone (glass over a photo is passed in
 * by the card), [tint] the glyph's.
 */
@Composable
fun TapMark(tap: Tap, modifier: Modifier = Modifier, ground: Color = MaterialTheme.colorScheme.surfaceContainer, tint: Color = MaterialTheme.colorScheme.onSurface) {
  val look = LocalBasicLook.current
  when (tap) {
    Tap.Asks -> Box(modifier.size(look.markDisc).background(ground, CircleShape), contentAlignment = Alignment.Center) {
      lucide(look.asksIcon)?.let { Icon(it, null, Modifier.size(look.markGlyph), tint = tint) }
    }
    Tap.Opens -> lucide(look.opensIcon)?.let { Icon(it, null, modifier.size(look.markGlyph + 4.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    else -> Unit
  }
}

/** The send arrow beside the words of a chip or a button that asks the agent; nothing for any other tap. */
@Composable
fun AsksGlyph(tap: Tap, tint: Color, modifier: Modifier = Modifier) {
  if (tap != Tap.Asks) return
  val look = LocalBasicLook.current
  lucide(look.asksIcon)?.let { Icon(it, null, modifier.size(look.markGlyph), tint = tint) }
}
