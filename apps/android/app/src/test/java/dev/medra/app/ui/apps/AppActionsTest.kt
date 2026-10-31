package dev.medra.app.ui.apps

import dev.medra.app.data.MedraApp
import dev.medra.app.ui.home.HoldAction
import dev.medra.app.ui.home.HoldFacts
import dev.medra.app.ui.home.HoldKind
import dev.medra.app.ui.home.HoldPlace
import dev.medra.app.ui.home.appActionOf
import dev.medra.app.ui.home.holdActionOf
import dev.medra.app.ui.home.holdOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What can be done to one of the person's apps lives on its icon's long press (docs/DECISIONS.md, "Inside an app, Medra's
 * chrome is the iPhone's"): one plan for every kind of app, the same list wherever the icon is held, and nothing of the
 * page's old "…" menu lost.
 */
class AppActionsTest {
  @Test fun onePlanDecidesTheActionsOfEveryKindOfApp() {
    val cases = listOf(
      // A note template with a widget it can add.
      AppFacts(canAddWidget = true) to listOf(AppAction.AddWidget, AppAction.Versions, AppAction.Duplicate, AppAction.Pause, AppAction.Delete),
      // A canvas whose parts were allowed something, while Medra is not the launcher.
      AppFacts(canPinToPhone = true, hasGrants = true) to listOf(AppAction.PinToPhone, AppAction.Versions, AppAction.Duplicate, AppAction.Pause, AppAction.ForgetAnswers, AppAction.Delete),
      // A live screen refreshes first.
      AppFacts(live = true) to listOf(AppAction.Refresh, AppAction.Versions, AppAction.Duplicate, AppAction.Pause, AppAction.Delete),
      // Paused, live or not: its versions and a copy are still there, and it resumes.
      AppFacts(live = true, paused = true) to listOf(AppAction.Refresh, AppAction.Versions, AppAction.Duplicate, AppAction.Resume, AppAction.Delete),
      AppFacts(paused = true, canAddWidget = true, canPinToPhone = true, hasGrants = true) to
        listOf(AppAction.AddWidget, AppAction.PinToPhone, AppAction.Versions, AppAction.Duplicate, AppAction.Resume, AppAction.ForgetAnswers, AppAction.Delete),
    )
    for ((facts, plan) in cases) {
      val made = appActionsPlan(facts)
      assertEquals(facts.toString(), plan, made)
      assertEquals("delete is last", AppAction.Delete, made.last())
      assertTrue("every app keeps its versions and can be copied", AppAction.Versions in made && AppAction.Duplicate in made)
    }
  }

  @Test fun nothingOfTheOldMenuIsLost() {
    // Every action the page's menu had, but home's own (on the hold's buttons), is in some plan.
    val all = appActionsPlan(AppFacts(live = true, canAddWidget = true, canPinToPhone = true, hasGrants = true)) + appActionsPlan(AppFacts(paused = true))
    assertEquals(AppAction.entries.toSet(), all.toSet())
  }

  @Test fun theActionsThatNeedThePageOpenIt() {
    val table = mapOf(
      AppAction.Refresh to true, AppAction.Versions to true, AppAction.Duplicate to true,
      AppAction.AddWidget to false, AppAction.PinToPhone to false, AppAction.Pause to false, AppAction.Resume to false,
      AppAction.ForgetAnswers to false, AppAction.Delete to false,
    )
    assertEquals(AppAction.entries.toSet(), table.keys)
    for ((action, opens) in table) assertEquals(action.name, opens, appActionOpensPage(action))
  }

  @Test fun eachActionIsOneEntryOfTheHoldAndBack() {
    val holds = AppAction.entries.map(::holdActionOf)
    assertEquals("one entry each", holds.size, holds.toSet().size)
    for (action in AppAction.entries) {
      assertEquals(action, appActionOf(holdActionOf(action)))
      assertEquals("said as the app's action", action.label, holdActionOf(action).label)
    }
    assertEquals(null, appActionOf(HoldAction.Select))
  }

  @Test fun theIconShowsTheSameListWhereverItIsHeld() {
    val facts = AppFacts(live = true, hasGrants = true)
    val rows = listOf(HoldAction.AppRefresh, HoldAction.AppVersions, HoldAction.AppDuplicate, HoldAction.AppPause, HoldAction.AppForgetAnswers)
    val buttons = mapOf(
      HoldFacts(place = HoldPlace.Page, app = facts) to listOf(HoldAction.Select, HoldAction.RemoveFromHome, HoldAction.AppDelete),
      HoldFacts(place = HoldPlace.Dock, app = facts) to listOf(HoldAction.TakeOutOfDock, HoldAction.AppDelete),
      HoldFacts(place = HoldPlace.Drawer, onHome = false, app = facts) to listOf(HoldAction.AddToHome, HoldAction.AppDelete),
      HoldFacts(place = HoldPlace.Drawer, onHome = true, app = facts) to listOf(HoldAction.RemoveFromHome, HoldAction.AppDelete),
    )
    assertEquals(HoldPlace.entries.toSet(), buttons.keys.map { it.place }.toSet())
    for ((held, expected) in buttons) {
      val hold = holdOf(HoldKind.MedraApp, held)
      assertEquals(held.place.name, rows, hold.rows)
      assertEquals(held.place.name, expected, hold.buttons)
    }
    // An installed app has none of them, and a Medra app the server has not listed yet has only the home's.
    assertTrue(holdOf(HoldKind.App, HoldFacts(app = facts)).rows.isEmpty())
    assertEquals(listOf(HoldAction.Select, HoldAction.RemoveFromHome), holdOf(HoldKind.MedraApp, HoldFacts()).buttons)
  }

  @Test fun theFactsComeFromTheServersList() {
    val app = MedraApp("tiempo", "Tiempo", "sun", "weather", "Tiempo", paused = true, templateKind = "live", hasGrants = true)
    assertEquals(AppFacts(live = true, paused = true, canAddWidget = false, canPinToPhone = true, hasGrants = true), appFactsOf(app, canAddWidget = false, canPinToPhone = true))
  }
}
