package dev.medra.app.ui.home

import dev.medra.app.R

/**
 * What holding something on the home does, as on One UI (Samsung's launcher, which the dock already follows): the empty
 * background zooms the pages out, and anything else shows a small popup by it, with the app's own shortcuts first and the
 * system's actions under them. A widget, a stack or a block also shows its resize handles, and every item can be dragged
 * from the hold, which closes the popup.
 */
enum class HoldKind { App, MedraApp, Shortcut, Folder, Widget, Stack, Block, Piece, Background }

/** Where the thing was held. */
enum class HoldPlace { Page, Dock, Drawer }

/** What the popup offers. [label] and [icon] are how it shows; the buttons sit in a row under the shortcuts, as on One UI. */
enum class HoldAction(val label: Int, val icon: String) {
  Select(R.string.hold_select, "circle-check"),
  AddToHome(R.string.add_to_home, "plus"),
  RemoveFromHome(R.string.remove_from_home, "circle-minus"),
  TakeOutOfDock(R.string.take_out_of_dock, "layout-grid"),
  AppInfo(R.string.app_info, "info"),
  Uninstall(R.string.uninstall, "trash-2"),
  RemoveFolder(R.string.remove_folder, "circle-minus"),
  WidgetSettings(R.string.hold_widget_settings, "settings"),
  PinToPhone(R.string.add_to_phone_home, "smartphone"),
  RotateOn(R.string.rotate_on, "clock"),
  RotateOff(R.string.rotate_off, "clock"),
  TakeOutOfStack(R.string.take_out_of_stack, "layers"),
  Remove(R.string.hold_remove, "circle-minus"),
  ChangeByTalking(R.string.hold_change_by_talking, "message-circle"),
  BackgroundOn(R.string.hold_background_on, "square"),
  BackgroundOff(R.string.hold_background_off, "square-dashed"),
}

/** The zoomed-out pages, or a popup by the thing. */
enum class HoldOpens { Overview, Popup }

/**
 * What one hold does: what opens, whether the app's shortcuts lead the popup, the rows under them (longer words, as a
 * stack's rotation), the buttons, whether resize handles show round the item, and whether moving the finger drags it.
 */
data class Hold(
  val opens: HoldOpens,
  val shortcuts: Boolean = false,
  val rows: List<HoldAction> = emptyList(),
  val buttons: List<HoldAction> = emptyList(),
  val handles: Boolean = false,
  val drags: Boolean = false,
)

/** What is known about the thing held that changes its popup. */
data class HoldFacts(
  val place: HoldPlace = HoldPlace.Page,
  /** For the drawer: whether the app is on the home already (then Remove, else Add). */
  val onHome: Boolean = true,
  /** Whether the system lets the app go (not a system app). */
  val removable: Boolean = true,
  /** Whether the widget has its own settings screen to open again. */
  val configurable: Boolean = false,
  /** Whether Medra can ask the phone's launcher to pin this widget too (Medra's own widget, and Medra is not the launcher). */
  val pinnable: Boolean = false,
  /** Whether the widget or block can take more than one size. */
  val resizable: Boolean = true,
  /** For a stack: whether it rotates by the hour now. */
  val rotating: Boolean = false,
  /** For a Medra app: whether it has widgets that are not on the home, which its popup offers first (as an app's shortcuts). */
  val widgets: Boolean = false,
  /** For one of Medra's widgets: whether it has a background now (the weather's is its sky); null while unknown. */
  val background: Boolean? = null,
)

/** The kind of a home item, for [holdOf]; null is the empty background. */
fun holdKindOf(item: HomeItem?): HoldKind = when (item) {
  null -> HoldKind.Background
  is HomeItem.App -> HoldKind.App
  is HomeItem.MiniApp -> HoldKind.MedraApp
  is HomeItem.Shortcut -> HoldKind.Shortcut
  is HomeItem.Folder -> HoldKind.Folder
  is HomeItem.Widget -> HoldKind.Widget
  is HomeItem.Stack -> HoldKind.Stack
  is HomeItem.Block -> HoldKind.Block
  is HomeItem.Piece -> HoldKind.Piece
}

/**
 * The one rule for what holding does, for every kind of thing and every place it can be held. An installed app leads with
 * its shortcuts and offers Select (on a page), Remove from home (Take out of the dock in the dock, Add to home in the drawer
 * when it is not there), App info and Uninstall when the system lets it go. A Medra app has no shortcuts, system page or
 * uninstall; it leads with its widgets that are not on the home, when it has some. Widgets (the system's and Medra's),
 * stacks and blocks show their handles when they can take another size.
 */
fun holdOf(kind: HoldKind, facts: HoldFacts = HoldFacts()): Hold = when (kind) {
  HoldKind.Background -> Hold(HoldOpens.Overview)
  HoldKind.App, HoldKind.MedraApp -> {
    val pkg = kind == HoldKind.App
    val buttons = buildList {
      when (facts.place) {
        HoldPlace.Page -> { add(HoldAction.Select); add(HoldAction.RemoveFromHome) }
        HoldPlace.Dock -> add(HoldAction.TakeOutOfDock)
        HoldPlace.Drawer -> add(if (facts.onHome) HoldAction.RemoveFromHome else HoldAction.AddToHome)
      }
      if (pkg) {
        add(HoldAction.AppInfo)
        if (facts.removable) add(HoldAction.Uninstall)
      }
    }
    Hold(HoldOpens.Popup, shortcuts = pkg || (kind == HoldKind.MedraApp && facts.widgets), buttons = buttons, drags = true)
  }
  HoldKind.Shortcut -> Hold(HoldOpens.Popup, buttons = listOf(HoldAction.Remove), drags = true)
  HoldKind.Folder -> Hold(
    HoldOpens.Popup,
    buttons = if (facts.place == HoldPlace.Dock) listOf(HoldAction.TakeOutOfDock, HoldAction.RemoveFolder) else listOf(HoldAction.Select, HoldAction.RemoveFolder),
    drags = true,
  )
  HoldKind.Widget -> Hold(
    HoldOpens.Popup,
    rows = listOfNotNull(HoldAction.PinToPhone.takeIf { facts.pinnable }),
    buttons = listOfNotNull(HoldAction.Remove, HoldAction.WidgetSettings.takeIf { facts.configurable }),
    handles = facts.resizable,
    drags = true,
  )
  HoldKind.Stack -> Hold(
    HoldOpens.Popup,
    rows = listOf(if (facts.rotating) HoldAction.RotateOff else HoldAction.RotateOn, HoldAction.TakeOutOfStack),
    buttons = listOf(HoldAction.Remove),
    handles = facts.resizable,
    drags = true,
  )
  HoldKind.Block -> Hold(HoldOpens.Popup, buttons = listOf(HoldAction.Remove), handles = facts.resizable, drags = true)
  // One of Medra's widgets: Remove takes it off the home (it stays in the widget picker), the person changes it by
  // talking, in the chat over the screen with its app in context, and gives it a background or none, each widget its own.
  HoldKind.Piece -> Hold(
    HoldOpens.Popup,
    rows = listOfNotNull(HoldAction.ChangeByTalking, facts.background?.let { if (it) HoldAction.BackgroundOff else HoldAction.BackgroundOn }),
    buttons = listOf(HoldAction.Remove),
    handles = facts.resizable,
    drags = true,
  )
}

/**
 * The popup a [hold] shows at [anchor]: the app's [shortcuts] first when it has them, then its rows, then its buttons, each
 * named by [words] and doing [run]. Every place an item is held (a page, the dock, the drawer) builds it here.
 */
fun heldMenuOf(
  hold: Hold,
  anchor: androidx.compose.ui.geometry.Rect,
  label: String,
  radius: Float,
  words: (HoldAction) -> String,
  run: (HoldAction) -> Unit,
  shortcuts: List<dev.medra.app.ui.motion.MenuItem> = emptyList(),
): dev.medra.app.ui.motion.HeldMenu =
  dev.medra.app.ui.motion.HeldMenu(
    anchor, label, radius = radius,
    items = (if (hold.shortcuts) shortcuts else emptyList()) + hold.rows.map { a -> dev.medra.app.ui.motion.MenuItem(words(a), a.icon, tag = "hold:" + a.name) { run(a) } },
    buttons = hold.buttons.map { a -> dev.medra.app.ui.motion.MenuItem(words(a), a.icon, tag = "hold:" + a.name) { run(a) } },
  )
