package dev.medra.app.ui.home

import android.app.Activity
import dev.medra.app.R
import dev.medra.app.data.AppEntry

/** What can be done to an app from the menu held open at its icon. */
enum class AppAction(val label: Int, val icon: String) {
  AddToHome(R.string.add_to_home, "plus"),
  RemoveFromHome(R.string.remove_from_home, "circle-minus"),
  PutInDock(R.string.put_in_dock, "dock"),
  TakeOutOfDock(R.string.take_out_of_dock, "layout-grid"),
  AppInfo(R.string.app_info, "info"),
  Uninstall(R.string.uninstall, "trash-2"),
  EditHome(R.string.edit_home, "pencil"),
}

/** Where the icon was held: a page of the home, the dock or the drawer. */
enum class MenuPlace { Page, Dock, Drawer }

/**
 * The actions the menu at [app]'s icon offers, in order. A Medra app is not a package: it has no system page and nothing to
 * uninstall, and the dock holds packages only. An app the system will not let go of (a system app) is not offered for
 * uninstalling. "Edit home" is there while the home is not already being edited, and not in the drawer.
 */
fun appActions(app: AppEntry, place: MenuPlace, onHome: Boolean, inDock: Boolean, dockFull: Boolean, editing: Boolean): List<AppAction> = buildList {
  val pkg = app.mini == null
  when (place) {
    MenuPlace.Drawer -> add(if (onHome) AppAction.RemoveFromHome else AppAction.AddToHome)
    MenuPlace.Dock -> { add(AppAction.TakeOutOfDock); add(AppAction.RemoveFromHome) }
    MenuPlace.Page -> { add(AppAction.RemoveFromHome); if (pkg && !inDock && !dockFull) add(AppAction.PutInDock) }
  }
  if (pkg) {
    add(AppAction.AppInfo)
    if (app.removable) add(AppAction.Uninstall)
  }
  if (place != MenuPlace.Drawer && !editing) add(AppAction.EditHome)
}

/** What came of asking the system to uninstall an app. */
enum class UninstallOutcome { Removed, Cancelled, Failed }

/**
 * Reads the uninstaller's answer. Whether the package is still there is what counts: the installer can answer "cancelled"
 * after all, and the app being gone means it went. While it is there, OK or cancelled means the person said no, and
 * anything else (the installer's own error codes start at RESULT_FIRST_USER) means the system could not do it.
 */
fun uninstallOutcome(resultCode: Int, stillInstalled: Boolean): UninstallOutcome =
  when {
    !stillInstalled -> UninstallOutcome.Removed
    resultCode == Activity.RESULT_CANCELED || resultCode == Activity.RESULT_OK -> UninstallOutcome.Cancelled
    else -> UninstallOutcome.Failed
  }
