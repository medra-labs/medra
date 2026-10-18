package dev.medra.app.ui.home

import android.app.Activity
import androidx.compose.ui.geometry.Rect
import dev.medra.app.data.AppEntry
import dev.medra.app.data.MiniFace
import dev.medra.app.ui.motion.anchoredPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerAndMenuTest {
  private val fling = 1800f
  private val threshold = 0.3f

  @Test
  fun dragMovesTheSheetByTheShareOfItsHeightAndStaysInside() {
    assertEquals(0.25f, DrawerDrag.progressAfter(0f, -500f, 2000f), 1e-4f)
    assertEquals(0.75f, DrawerDrag.progressAfter(1f, 500f, 2000f), 1e-4f)
    assertEquals(1f, DrawerDrag.progressAfter(0.9f, -900f, 2000f), 0f)
    assertEquals(0f, DrawerDrag.progressAfter(0.1f, 900f, 2000f), 0f)
    // Before the sheet is measured nothing moves.
    assertEquals(0.4f, DrawerDrag.progressAfter(0.4f, -100f, 0f), 0f)
  }

  @Test
  fun aSlowReleaseGoesWhereTheFingerTookItPastTheThreshold() {
    assertFalse(DrawerDrag.settlesOpen(0.2f, 0f, fling, threshold, wasOpen = false))
    assertTrue(DrawerDrag.settlesOpen(0.35f, 0f, fling, threshold, wasOpen = false))
    // Closing is measured from open: pulled down a little it stays open, past the threshold it closes.
    assertTrue(DrawerDrag.settlesOpen(0.8f, 0f, fling, threshold, wasOpen = true))
    assertFalse(DrawerDrag.settlesOpen(0.6f, 0f, fling, threshold, wasOpen = true))
  }

  @Test
  fun aFlickGoesItsWayWhateverTheDistance() {
    assertTrue(DrawerDrag.settlesOpen(0.05f, -2500f, fling, threshold, wasOpen = false))
    assertFalse(DrawerDrag.settlesOpen(0.95f, 2500f, fling, threshold, wasOpen = true))
    // A flick back down undoes a long pull up.
    assertFalse(DrawerDrag.settlesOpen(0.6f, 2500f, fling, threshold, wasOpen = false))
  }

  @Test
  fun settlingTakesItsShareOfTheTripAndLessWhenTheFingerPushes() {
    assertEquals(0, DrawerDrag.settleMillis(1f, 1f, 0f, 2000f, 420, 140))
    assertEquals(420, DrawerDrag.settleMillis(0f, 1f, 0f, 2000f, 420, 140))
    assertEquals(210, DrawerDrag.settleMillis(0.5f, 1f, 0f, 2000f, 420, 140))
    // Up at 4000 px/s with 1000 px to go: the curve leaves at that speed, so it takes 2.25 * 1000 / 4000 s.
    assertEquals(563, DrawerDrag.settleMillis(0f, 1f, -4000f, 1000f, 1000, 140))
    assertEquals(210, DrawerDrag.settleMillis(0.5f, 1f, -4000f, 2000f, 420, 140))
    // Never quicker than the floor, and a push the other way does not shorten it.
    assertEquals(140, DrawerDrag.settleMillis(0.5f, 1f, -100000f, 2000f, 420, 140))
    assertEquals(210, DrawerDrag.settleMillis(0.5f, 1f, 4000f, 2000f, 420, 140))
  }

  @Test
  fun aFlickTooShortForTheTrackerIsMeasuredWhole() {
    assertEquals(-1200f, DrawerDrag.releaseVelocity(-1200f, -350f, 80), 0f)
    assertEquals(-4375f, DrawerDrag.releaseVelocity(0f, -350f, 80), 0.1f)
    assertEquals(0f, DrawerDrag.releaseVelocity(0f, -350f, 900), 0f)
    assertEquals(0f, DrawerDrag.releaseVelocity(0f, -350f, 0), 0f)
  }

  private val app = AppEntry("Maps", "com.maps")
  private val system = AppEntry("Phone", "com.phone", removable = false)
  private val mini = AppEntry("Water", miniHomeId("agua"), MiniFace("agua", "droplet"))

  @Test
  fun aHeldIconOnAPageOffersRemoveInfoUninstallAndEdit() {
    assertEquals(
      listOf(AppAction.RemoveFromHome, AppAction.PutInDock, AppAction.AppInfo, AppAction.Uninstall, AppAction.EditHome),
      appActions(app, MenuPlace.Page, onHome = true, inDock = false, dockFull = false, editing = false),
    )
    // While editing, Edit home is not offered again; a full dock is not offered either.
    assertEquals(
      listOf(AppAction.RemoveFromHome, AppAction.AppInfo, AppAction.Uninstall),
      appActions(app, MenuPlace.Page, onHome = true, inDock = false, dockFull = true, editing = true),
    )
  }

  @Test
  fun aSystemAppIsNotOfferedForUninstallingAndAMedraAppHasNoSystemActions() {
    assertFalse(AppAction.Uninstall in appActions(system, MenuPlace.Page, true, false, false, false))
    assertEquals(listOf(AppAction.RemoveFromHome, AppAction.EditHome), appActions(mini, MenuPlace.Page, true, false, false, false))
  }

  @Test
  fun theDockAndTheDrawerOfferWhatFitsThere() {
    assertEquals(
      listOf(AppAction.TakeOutOfDock, AppAction.RemoveFromHome, AppAction.AppInfo, AppAction.Uninstall, AppAction.EditHome),
      appActions(app, MenuPlace.Dock, onHome = true, inDock = true, dockFull = true, editing = false),
    )
    assertEquals(listOf(AppAction.AddToHome, AppAction.AppInfo, AppAction.Uninstall), appActions(app, MenuPlace.Drawer, false, false, false, false))
    assertEquals(listOf(AppAction.RemoveFromHome, AppAction.AppInfo, AppAction.Uninstall), appActions(app, MenuPlace.Drawer, true, false, false, false))
  }

  @Test
  fun theUninstallerAnswerIsReadAgainstWhetherTheAppIsStillThere() {
    assertEquals(UninstallOutcome.Removed, uninstallOutcome(Activity.RESULT_OK, stillInstalled = false))
    // The installer can say cancelled after all; the package being gone is what counts.
    assertEquals(UninstallOutcome.Removed, uninstallOutcome(Activity.RESULT_CANCELED, stillInstalled = false))
    assertEquals(UninstallOutcome.Cancelled, uninstallOutcome(Activity.RESULT_CANCELED, stillInstalled = true))
    assertEquals(UninstallOutcome.Failed, uninstallOutcome(Activity.RESULT_FIRST_USER, stillInstalled = true))
  }

  @Test
  fun aHeldMenuSitsUnderItsIconOrAboveItNearTheBottom() {
    val window = Rect(0f, 0f, 1080f, 2000f)
    val under = anchoredPlacement(Rect(100f, 200f, 300f, 450f), 600f, 400f, window, 40f, 16f)
    assertEquals(Rect(40f, 466f, 640f, 866f), under)
    val above = anchoredPlacement(Rect(800f, 1600f, 1000f, 1850f), 600f, 400f, window, 40f, 16f)
    assertEquals(Rect(440f, 1184f, 1040f, 1584f), above)
  }
}
