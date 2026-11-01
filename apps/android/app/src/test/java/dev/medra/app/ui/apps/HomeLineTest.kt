package dev.medra.app.ui.apps

import dev.medra.app.settings.HomeLineSettings
import dev.medra.app.settings.HomeLineWithGestures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The home line inside an app behaves as the iPhone's: a swipe up goes home, a swipe up that stops or goes far opens all the apps. */
class HomeLineTest {
  private val s = HomeLineSettings()

  @Test fun everyWayOfLettingGoGoesWhereTheIphoneWould() {
    // up (dp), speed up (dp/s), engaged -> where it goes.
    val table = listOf(
      Triple(10f, 0f, false) to null, // a nudge does nothing
      Triple(39f, 100f, false) to null, // short of home, slow
      Triple(40f, 0f, false) to HomeLineGesture.Home, // far enough
      Triple(12f, 900f, false) to HomeLineGesture.Home, // a flick, however short
      Triple(120f, 50f, true) to HomeLineGesture.Drawer, // stopped and held: all the apps
      Triple(300f, 400f, true) to HomeLineGesture.Drawer, // taken far, let go without a flick
      Triple(300f, 1200f, true) to HomeLineGesture.Home, // a flick up from there still goes home
      Triple(200f, -900f, true) to null, // flicked back down: put away
      Triple(80f, -900f, false) to null,
    )
    for ((input, expected) in table) {
      val (up, speed, engaged) = input
      assertEquals("$input", expected, homeLineRelease(up, speed, engaged, s))
    }
  }

  @Test fun allTheAppsEngageByHoldingOrByGoingFar() {
    assertFalse("moving, not held", homeLineEngaged(120f, 100, s))
    assertTrue("held long enough", homeLineEngaged(120f, s.holdMillis.toLong(), s))
    assertFalse("held too low: that is a slow way home", homeLineEngaged(s.holdMinDp - 1f, 2000, s))
    assertTrue("far up without stopping", homeLineEngaged(s.drawerDragDp.toFloat(), 0, s))
  }

  @Test fun theLineRisesWithTheFingerButNotFar() {
    assertEquals(0f, homeLineLift(0f, s), 0f)
    assertEquals(0f, homeLineLift(-20f, s), 0f)
    val near = homeLineLift(10f, s)
    val far = homeLineLift(400f, s)
    assertTrue(near > 0f && far > near)
    assertTrue(far < s.followDp)
    assertEquals(0f, homeLineLift(100f, s.copy(followDp = 0)), 0f)
  }

  @Test fun everyNavigationModeGetsAPlanThatKeepsTheSystemsGestureWorking() {
    val off = s.copy(withGestureNavigation = HomeLineWithGestures.Off)
    for (mode in NavigationMode.entries) {
      // Line off: nothing is drawn and the system's bar is left alone, in every mode.
      assertEquals("$mode disabled", HomeLinePlan(false, false, false), homeLinePlan(mode, s.copy(enabled = false)))
      when (mode) {
        // No system gesture at the bottom edge: Medra hides its bar and the swipe starts at the edge.
        NavigationMode.ThreeButton, NavigationMode.TwoButton ->
          for (settings in listOf(s, off)) assertEquals("$mode", HomeLinePlan(true, true, false), homeLinePlan(mode, settings))
        // The system owns the bottom edge: its bar stays, and the line is above it or left out.
        NavigationMode.Gestures -> {
          assertEquals("$mode above", HomeLinePlan(true, false, true), homeLinePlan(mode, s))
          assertEquals("$mode off", HomeLinePlan(false, false, false), homeLinePlan(mode, off))
        }
      }
    }
  }

  @Test fun theHomesBarHidesTheSystemsBarOnlyWhereTheLineDoes() {
    val off = s.copy(withGestureNavigation = HomeLineWithGestures.Off)
    // The home's bar asks the same rule as the line in apps, for every mode and every setting of the line.
    for (mode in NavigationMode.entries) for (settings in listOf(s, off, s.copy(enabled = false))) {
      val expected = mode != NavigationMode.Gestures
      assertEquals("$mode", expected, hidesSystemBar(mode, settings))
      if (settings.enabled) assertEquals("$mode", homeLinePlan(mode, settings).hideSystemBar, hidesSystemBar(mode, settings))
    }
  }

  @Test fun aWidgetThatShowedBeforeComesBackWithoutFading() {
    val table = listOf(
      Triple(false, WidgetStandIn.Picture, WidgetEntry.Fade),
      Triple(false, WidgetStandIn.Skeleton, WidgetEntry.Fade),
      Triple(false, WidgetStandIn.Snapshot, WidgetEntry.Fade),
      Triple(true, WidgetStandIn.Picture, WidgetEntry.Hold),
      Triple(true, WidgetStandIn.Skeleton, WidgetEntry.None),
      Triple(true, WidgetStandIn.Snapshot, WidgetEntry.None),
    )
    for ((shown, standIn, expected) in table) assertEquals("$shown $standIn", expected, widgetEntry(shown, standIn))
  }

  @Test fun theNavigationModeIsReadFromTheSystemsSetting() {
    val table = listOf(0 to NavigationMode.ThreeButton, 1 to NavigationMode.TwoButton, 2 to NavigationMode.Gestures, 7 to NavigationMode.Gestures, null to NavigationMode.Gestures)
    for ((raw, expected) in table) assertEquals("$raw", expected, navigationModeOf(raw))
  }

  @Test fun theLineIsTheIphonesByDefault() {
    assertTrue(s.enabled)
    assertEquals(134, s.widthDp)
    assertEquals(5f, s.heightDp, 0f)
    assertEquals(8, s.bottomDp)
    // The room kept for it holds it whole.
    assertTrue(s.reserveDp >= s.bottomDp * 2 + s.heightDp)
  }
}
