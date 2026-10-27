package dev.medra.app.ui.home

import androidx.compose.ui.geometry.Rect
import dev.medra.app.data.Agent
import dev.medra.app.data.AppEntry
import dev.medra.app.data.Conversation
import dev.medra.app.settings.HomeSettings
import dev.medra.app.settings.WidgetLoading
import dev.medra.app.settings.WidgetSettings
import dev.medra.app.settings.WidgetSpan
import dev.medra.app.settings.widgetSizeChoices
import dev.medra.app.settings.widgetSpanFor
import dev.medra.app.ui.apps.WidgetStandIn
import dev.medra.app.ui.apps.widgetStandIn
import dev.medra.app.ui.selection.selectionAnchor
import dev.medra.app.widgets.WidgetLaunch
import dev.medra.app.widgets.parseLaunch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules behind the chat over the screen, the glance's place, Open apps' pictures and the widgets' sizes and loading look. */
class OverScreenRulesTest {
  @Test
  fun theChatOverTheScreenGoesOnUnlessItWasClosedLongOrComesWithAQuote() {
    val minute = 60_000L
    // (quote, closed at, now, keep minutes) to whether a new conversation starts.
    val table = listOf(
      Triple(null, 0L, 0L) to true, // the first time
      Triple(null, 1_000L, 1_000L + 5 * minute) to false, // back within ten minutes
      Triple(null, 1_000L, 1_000L + 11 * minute) to true, // later
      Triple("fotosíntesis", 1_000L, 1_000L + minute) to true, // Ask Medra on a selection
    )
    table.forEach { (case, fresh) -> assertEquals(case.toString(), fresh, startsNew(case.first, case.second, case.third, 10)) }
  }

  @Test
  fun theGlanceAtASelectionIsAnchoredAtTheTextNotTheHandlesUnderIt() {
    val line = 60f
    val handles = 75f
    // A selection of one line: the bounds the system gives reach past it by the handles' height.
    assertEquals(Rect(10f, 100f, 300f, 100f + line), selectionAnchor(Rect(10f, 100f, 300f, 100f + line + handles), handles))
    // Two lines, the same.
    assertEquals(Rect(10f, 100f, 300f, 100f + 2 * line), selectionAnchor(Rect(10f, 100f, 300f, 100f + 2 * line + handles), handles))
    // Nothing to take off, or bounds no taller than the handles: kept.
    assertEquals(Rect(0f, 0f, 10f, 50f), selectionAnchor(Rect(0f, 0f, 10f, 50f), handles))
    assertEquals(Rect(0f, 0f, 10f, 200f), selectionAnchor(Rect(0f, 0f, 10f, 200f), 0f))
  }

  @Test
  fun everyKindOfCardShowsThePictureItIsKeptUnder() {
    val entry = AppEntry("Ajustes", "com.android.settings")
    val agent = Agent("cook", "Cocina", "chef-hat", "")
    val table = listOf(
      OpenCard.Phone(entry) to "phone:com.android.settings",
      OpenCard.MedraApp("agua", null) to "app:agua",
      OpenCard.Chat(Conversation("c1", "Hola", 0L, "Medra", "sparkles", emptyList())) to "chat:c1",
      OpenCard.AgentAtWork(agent, "c2") to "chat:c2",
      OpenCard.AgentAtWork(agent, null) to null,
    )
    table.forEach { (card, key) -> assertEquals(card.toString(), key, pictureKey(card)) }
  }

  @Test
  fun aConversationLinkOpensThatConversationAndAPlainOneANewOne() {
    assertEquals(WidgetLaunch.Chat, parseLaunch("medra://chat"))
    assertEquals(WidgetLaunch.Conversation("c-42_x"), parseLaunch("medra://chat/c-42_x"))
    assertEquals(WidgetLaunch.Chat, parseLaunch("medra://chat/../../etc"))
  }

  private val five = listOf(WidgetSpan(2, 1), WidgetSpan(4, 1), WidgetSpan(2, 2), WidgetSpan(4, 2), WidgetSpan(4, 4))

  @Test
  fun aWidgetTakesAnySizeWithFreeResizeAndTheNearestOfferedOneWithout() {
    val free = WidgetSettings()
    val fixed = WidgetSettings(freeResize = false)
    // (asked columns, rows) to (free, fixed).
    val table = listOf(
      (3 to 2) to (WidgetSpan(3, 2) to WidgetSpan(4, 2)), // in between: kept free, the nearest otherwise
      (2 to 3) to (WidgetSpan(2, 3) to WidgetSpan(2, 2)),
      (4 to 1) to (WidgetSpan(4, 1) to WidgetSpan(4, 1)),
      (1 to 1) to (WidgetSpan(1, 1) to WidgetSpan(2, 1)),
      (4 to 5) to (WidgetSpan(4, 5) to WidgetSpan(4, 4)),
    )
    table.forEach { (asked, want) ->
      assertEquals("free $asked", want.first, widgetSpanFor(asked.first, asked.second, free, 4))
      assertEquals("fixed $asked", want.second, widgetSpanFor(asked.first, asked.second, fixed, 4))
    }
  }

  @Test
  fun theSizesOfferedAreTheSettingsListAndChangeWithIt() {
    assertEquals(five, widgetSizeChoices(WidgetSettings(), 4))
    // A home of three columns leaves out what does not fit.
    assertEquals(listOf(WidgetSpan(2, 1), WidgetSpan(2, 2)), widgetSizeChoices(WidgetSettings(), 3))
    val mine = WidgetSettings(homeSizes = listOf(WidgetSpan(1, 1), WidgetSpan(3, 2)), freeResize = false)
    assertEquals(listOf(WidgetSpan(1, 1), WidgetSpan(3, 2)), widgetSizeChoices(mine, 4))
    assertEquals(WidgetSpan(3, 2), widgetSpanFor(4, 2, mine, 4))
  }

  @Test
  fun resizingAWidgetOnTheHomeGoesThroughTheOneRule() {
    val widget = HomeItem.Widget(1, "dev.medra.app/dev.medra.app.widgets.MedraAppWidgetReceiver", 2, 2, "agua")
    val layout = HomeLayout(columns = 4, rows = 6).place(widget, 2, 2)
    val free = HomeSettings()
    val fixed = HomeSettings(widgets = WidgetSettings(freeResize = false))
    val id = layout.pages[0].items.first().id
    // 3 by 2, between the offered sizes, stays 3 by 2 with free resize: nothing breaks.
    val three = layout.resize(id, 3, 2, free::sizes, free::fitSize).find(id)!!
    assertEquals(3 to 2, three.width to three.height)
    val snapped = layout.resize(id, 3, 2, fixed::sizes, fixed::fitSize).find(id)!!
    assertEquals(4 to 2, snapped.width to snapped.height)
    // An icon is not a widget: the rule leaves it as asked.
    assertEquals(3 to 2, free.fitSize(HomeItem.App("pkg"), 3, 2))
  }

  @Test
  fun aLiveWidgetLoadsBehindItsLastPictureOrASoftSkeletonTheFirstTime() {
    val keep = WidgetSettings()
    // (has a picture, settings) to the stand-in.
    val table = listOf(
      Pair(true, keep) to WidgetStandIn.Picture,
      Pair(false, keep) to WidgetStandIn.Skeleton,
      Pair(true, WidgetSettings(updating = WidgetLoading.Skeleton)) to WidgetStandIn.Skeleton,
      Pair(false, WidgetSettings(firstLoad = WidgetLoading.Snapshot)) to WidgetStandIn.Snapshot,
      Pair(false, WidgetSettings(firstLoad = WidgetLoading.KeepLast)) to WidgetStandIn.Skeleton,
      Pair(true, WidgetSettings(updating = WidgetLoading.Snapshot)) to WidgetStandIn.Snapshot,
    )
    table.forEach { (case, want) -> assertEquals(case.toString(), want, widgetStandIn(case.first, case.second)) }
    assertTrue(keep.freeResize)
    assertFalse(WidgetSettings(freeResize = false).freeResize)
  }
}
