package dev.medra.app.ui.render

import dev.medra.app.data.ActionReach
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one rule for what a tap does, over the whole table of kinds (docs/DECISIONS.md, "Acting on a screen is never
 * destructive"). Each kind is checked in every situation it can be in: a scenario's step, bound to a `$variable` or not,
 * with each kind of action, in a conversation or not.
 */
class TapsTest {
  private data class Case(val kind: TapKind, val to: Int? = null, val bound: Boolean = false, val action: ActionReach? = null, val chat: Boolean = false, val tap: Tap)

  private val options = listOf(TapKind.Chip, TapKind.Tab, TapKind.Choice, TapKind.CarouselItem, TapKind.Day, TapKind.Slot, TapKind.Pin)

  private val table: List<Case> = buildList {
    // A step of a scenario opens, whatever the piece.
    TapKind.entries.forEach { add(Case(it, to = 3, chat = true, tap = Tap.Opens)); add(Case(it, to = 3, bound = true, tap = Tap.Opens)) }
    // A button: its action decides; with none it says its words in a conversation and is inert elsewhere.
    add(Case(TapKind.Button, action = ActionReach.Asks, chat = true, tap = Tap.Asks))
    add(Case(TapKind.Button, action = ActionReach.Asks, chat = false, tap = Tap.Local))
    add(Case(TapKind.Button, action = ActionReach.Local, chat = true, tap = Tap.Local))
    add(Case(TapKind.Button, action = ActionReach.Opens, chat = true, tap = Tap.Opens))
    add(Case(TapKind.Button, chat = true, tap = Tap.Asks))
    add(Case(TapKind.Button, chat = false, tap = Tap.None))
    // A row: its action decides; with none it is there to read.
    add(Case(TapKind.Row, action = ActionReach.Asks, chat = true, tap = Tap.Asks))
    add(Case(TapKind.Row, action = ActionReach.Asks, chat = false, tap = Tap.Local))
    add(Case(TapKind.Row, action = ActionReach.Local, chat = true, tap = Tap.Local))
    add(Case(TapKind.Row, action = ActionReach.Opens, chat = true, tap = Tap.Opens))
    add(Case(TapKind.Row, chat = true, tap = Tap.None))
    add(Case(TapKind.Row, chat = false, tap = Tap.None))
    // @Open opens a page over the conversation, with the chevron, on every piece that can carry it; with no conversation
    // to open it over (an app's page) it does nothing.
    listOf(TapKind.Button, TapKind.Row, TapKind.Photo, TapKind.CarouselItem, TapKind.CarouselText).forEach {
      add(Case(it, action = ActionReach.Page, chat = true, tap = Tap.Opens))
      add(Case(it, action = ActionReach.Page, chat = false, tap = Tap.None))
    }
    // A card's own action wins over its being an option, even a bound one: it opens rather than picks.
    add(Case(TapKind.CarouselItem, bound = true, action = ActionReach.Page, chat = true, tap = Tap.Opens))
    add(Case(TapKind.CarouselItem, action = ActionReach.Asks, chat = true, tap = Tap.Asks))
    // A photo is there to look at, unless it carries an action.
    add(Case(TapKind.Photo, chat = true, tap = Tap.None))
    add(Case(TapKind.Photo, chat = false, tap = Tap.None))
    // An option: bound, it picks on the screen; unbound, it asks in a conversation and picks in place elsewhere.
    options.forEach {
      add(Case(it, bound = true, chat = true, tap = Tap.Local))
      add(Case(it, bound = true, chat = false, tap = Tap.Local))
      add(Case(it, bound = false, chat = true, tap = Tap.Asks))
      add(Case(it, bound = false, chat = false, tap = Tap.Local))
    }
    // A card of words or a step is read, unless its pick is kept on the screen.
    add(Case(TapKind.CarouselText, bound = true, chat = true, tap = Tap.Local))
    add(Case(TapKind.CarouselText, bound = false, chat = true, tap = Tap.None))
    add(Case(TapKind.CarouselText, bound = false, chat = false, tap = Tap.None))
    // Ticks stay on the screen when they are kept, and a list that keeps none is to read.
    add(Case(TapKind.Checklist, bound = true, chat = true, tap = Tap.Local))
    add(Case(TapKind.Checklist, bound = false, chat = true, tap = Tap.None))
    add(Case(TapKind.Checklist, bound = false, chat = false, tap = Tap.None))
    // Tags, form fields and "show more" never leave the screen.
    listOf(TapKind.Tags, TapKind.Field, TapKind.More).forEach { k ->
      listOf(true, false).forEach { chat -> listOf(true, false).forEach { bound -> add(Case(k, bound = bound, chat = chat, tap = Tap.Local)) } }
    }
    add(Case(TapKind.Thread, chat = true, tap = Tap.Asks))
    add(Case(TapKind.Thread, chat = false, tap = Tap.None))
    add(Case(TapKind.ProfileAction, chat = true, tap = Tap.None))
    add(Case(TapKind.Shortcut, chat = true, tap = Tap.Opens))
    add(Case(TapKind.Shortcut, chat = false, tap = Tap.Opens))
  }

  @Test
  fun everyKindOfPieceTapsAsTheTableSays() {
    table.forEach { c -> assertEquals(c.toString(), c.tap, tapOf(c.kind, c.to, c.bound, c.action, c.chat)) }
  }

  @Test
  fun theTableCoversEveryKind() {
    assertEquals(TapKind.entries.toSet(), table.map { it.kind }.toSet())
  }

  @Test
  fun aPickThatIsKeptOnTheScreenNeverAsksTheAgent() {
    // The heart of the decision: a pick bound to a variable (a Detail swap, a tick, a slider) is local in every case.
    TapKind.entries.filter { it != TapKind.Button && it != TapKind.Row && it != TapKind.Photo && it != TapKind.Thread && it != TapKind.ProfileAction && it != TapKind.Shortcut }.forEach { k ->
      listOf(true, false).forEach { chat -> assertEquals("$k chat=$chat", Tap.Local, tapOf(k, bound = true, chat = chat)) }
    }
  }
}
