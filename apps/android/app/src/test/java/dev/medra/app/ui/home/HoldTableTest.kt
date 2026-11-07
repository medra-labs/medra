package dev.medra.app.ui.home

import androidx.compose.ui.geometry.Rect
import dev.medra.app.ui.motion.MenuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What holding does, over the whole table of kinds and places (One UI's way): the background zooms the pages out; anything
 * else shows its popup, drags from the hold, and only widgets, stacks and blocks show resize handles.
 */
class HoldTableTest {
  private val sample = mapOf(
    HoldKind.App to HomeItem.App("com.maps"),
    HoldKind.MedraApp to HomeItem.MiniApp("agua", "Agua"),
    HoldKind.Shortcut to HomeItem.Shortcut("com.maps", "home", "Ir a casa"),
    HoldKind.Folder to HomeItem.Folder("f"),
    HoldKind.Widget to HomeItem.Widget(3, "p/q"),
    HoldKind.Stack to HomeItem.Stack("s"),
    HoldKind.Block to HomeItem.Block(BlockKind.Agents),
    HoldKind.Piece to HomeItem.Piece("tu-dia"),
    HoldKind.Generic to HomeItem.Generic("image", "a"),
    HoldKind.Group to HomeItem.Group("g"),
  )

  /** Every kind on a page, as expected: what opens, shortcuts, rows, buttons, handles, drag. */
  private val onAPage = mapOf(
    HoldKind.Background to Hold(HoldOpens.Overview),
    HoldKind.App to Hold(HoldOpens.Popup, shortcuts = true, buttons = listOf(HoldAction.Select, HoldAction.RemoveFromHome, HoldAction.AppInfo, HoldAction.Uninstall), drags = true),
    HoldKind.MedraApp to Hold(HoldOpens.Popup, buttons = listOf(HoldAction.Select, HoldAction.RemoveFromHome), drags = true),
    HoldKind.Shortcut to Hold(HoldOpens.Popup, buttons = listOf(HoldAction.Remove), drags = true),
    HoldKind.Folder to Hold(HoldOpens.Popup, buttons = listOf(HoldAction.Select, HoldAction.RemoveFolder), drags = true),
    HoldKind.Widget to Hold(HoldOpens.Popup, buttons = listOf(HoldAction.Remove), handles = true, drags = true),
    HoldKind.Stack to Hold(HoldOpens.Popup, rows = listOf(HoldAction.RotateOn, HoldAction.TakeOutOfStack), buttons = listOf(HoldAction.Remove), handles = true, drags = true),
    HoldKind.Block to Hold(HoldOpens.Popup, buttons = listOf(HoldAction.Remove), handles = true, drags = true),
    HoldKind.Piece to Hold(HoldOpens.Popup, rows = listOf(HoldAction.ChangeByTalking), buttons = listOf(HoldAction.Remove), handles = true, drags = true),
    HoldKind.Generic to Hold(HoldOpens.Popup, buttons = listOf(HoldAction.Remove), handles = true, drags = true),
    HoldKind.Group to Hold(HoldOpens.Popup, rows = listOf(HoldAction.TakeOutOfGroup), buttons = listOf(HoldAction.Remove), handles = true, drags = true),
  )

  @Test
  fun `every kind held on a page does what One UI does`() {
    assertEquals(HoldKind.entries.toSet(), onAPage.keys)
    for ((kind, expected) in onAPage) assertEquals(kind.name, expected, holdOf(kind))
    // Every kind of home item maps to its row of the table, and nothing to the background.
    for ((kind, item) in sample) assertEquals(kind, holdKindOf(item))
    assertEquals(HoldKind.Background, holdKindOf(null))
  }

  @Test
  fun `the background never drags or shows a popup, and only what can be resized shows handles`() {
    for (kind in HoldKind.entries) {
      val hold = holdOf(kind)
      assertEquals(kind.name, kind != HoldKind.Background, hold.drags)
      assertEquals(kind.name, kind in setOf(HoldKind.Widget, HoldKind.Stack, HoldKind.Block, HoldKind.Piece, HoldKind.Generic, HoldKind.Group), hold.handles)
      assertEquals(kind.name, kind != HoldKind.Background, hold.opens == HoldOpens.Popup)
      // No popup is empty: there is always a way to take the thing off.
      if (hold.opens == HoldOpens.Popup) assertTrue(kind.name, hold.buttons.isNotEmpty())
    }
  }

  @Test
  fun `the facts change only what they are about`() {
    assertEquals(listOf(HoldAction.Remove, HoldAction.WidgetSettings), holdOf(HoldKind.Widget, HoldFacts(configurable = true)).buttons)
    assertEquals(listOf(HoldAction.PinToPhone), holdOf(HoldKind.Widget, HoldFacts(pinnable = true)).rows)
    assertFalse(holdOf(HoldKind.Block, HoldFacts(resizable = false)).handles)
    assertEquals(HoldAction.RotateOff, holdOf(HoldKind.Stack, HoldFacts(rotating = true)).rows.first())
    // One of Medra's widgets offers the other of background or none (the weather's sky), once its list is read.
    assertEquals(listOf(HoldAction.ChangeByTalking, HoldAction.BackgroundOn), holdOf(HoldKind.Piece, HoldFacts(background = false)).rows)
    assertEquals(listOf(HoldAction.ChangeByTalking, HoldAction.BackgroundOff), holdOf(HoldKind.Piece, HoldFacts(background = true)).rows)
    for (kind in HoldKind.entries - HoldKind.Piece) assertFalse(kind.name, holdOf(kind, HoldFacts(background = true)).rows.any { it == HoldAction.BackgroundOn || it == HoldAction.BackgroundOff })
    // A system app is not offered for uninstalling.
    assertFalse(HoldAction.Uninstall in holdOf(HoldKind.App, HoldFacts(removable = false)).buttons)
  }

  @Test
  fun `an app held in the dock or the drawer offers what fits there, with its shortcuts`() {
    val dock = holdOf(HoldKind.App, HoldFacts(place = HoldPlace.Dock))
    assertEquals(listOf(HoldAction.TakeOutOfDock, HoldAction.AppInfo, HoldAction.Uninstall), dock.buttons)
    assertTrue(dock.shortcuts && dock.drags)
    assertEquals(listOf(HoldAction.AddToHome, HoldAction.AppInfo, HoldAction.Uninstall), holdOf(HoldKind.App, HoldFacts(place = HoldPlace.Drawer, onHome = false)).buttons)
    assertEquals(listOf(HoldAction.RemoveFromHome, HoldAction.AppInfo, HoldAction.Uninstall), holdOf(HoldKind.App, HoldFacts(place = HoldPlace.Drawer, onHome = true)).buttons)
    assertEquals(listOf(HoldAction.AddToHome), holdOf(HoldKind.MedraApp, HoldFacts(place = HoldPlace.Drawer, onHome = false)).buttons)
    assertEquals(listOf(HoldAction.TakeOutOfDock, HoldAction.RemoveFolder), holdOf(HoldKind.Folder, HoldFacts(place = HoldPlace.Dock)).buttons)
  }

  @Test
  fun `the popup puts the shortcuts first, then the rows, then the buttons, and runs what is picked`() {
    val ran = ArrayList<HoldAction>()
    val shortcut = MenuItem("Ir a casa") {}
    val app = heldMenuOf(holdOf(HoldKind.App), Rect.Zero, "Maps", 0f, { it.name }, { ran += it }, listOf(shortcut))
    assertEquals(listOf("Ir a casa"), app.items.map { it.label })
    assertEquals(listOf("Select", "RemoveFromHome", "AppInfo", "Uninstall"), app.buttons.map { it.label })
    app.buttons[1].onSelect()
    assertEquals(listOf(HoldAction.RemoveFromHome), ran)
    // A kind without shortcuts does not show the ones it is given.
    val stack = heldMenuOf(holdOf(HoldKind.Stack), Rect.Zero, "Stack", 0f, { it.name }, { ran += it }, listOf(shortcut))
    assertEquals(listOf("RotateOn", "TakeOutOfStack"), stack.items.map { it.label })
  }
}
