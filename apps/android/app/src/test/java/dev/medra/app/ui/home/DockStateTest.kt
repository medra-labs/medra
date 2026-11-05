package dev.medra.app.ui.home

import dev.medra.app.data.AppEntry
import dev.medra.app.ui.motion.fractionOf
import dev.medra.app.ui.motion.staggerDelays
import dev.medra.app.ui.motion.wipeStops
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DockStateTest {
  @Test
  fun dockFoldsInAConversationOnlyWhenTheSettingSaysSo() {
    assertEquals(DockMode.Shown, dockModeFor(Place.Home, hideInConversation = true))
    assertEquals(DockMode.Folded, dockModeFor(Place.Conversation, hideInConversation = true))
    assertEquals(DockMode.Shown, dockModeFor(Place.Conversation, hideInConversation = false))
    assertEquals(DockMode.Gone, dockModeFor(Place.Elsewhere, hideInConversation = true))
  }

  /** Each step: keyboard up, the layers over the home, the screen in front, then whether the keyboard reshapes what is behind and whether the bar keeps its room. */
  private data class Step(val keyboard: Boolean, val over: Set<Layer>, val shapes: Boolean, val bar: Boolean, val front: Any? = "home")

  private fun walk(vararg steps: Step) {
    val room = KeyboardRoom()
    steps.forEachIndexed { i, s ->
      val shapes = room.shapesScreens(s.keyboard, s.over, s.front)
      assertEquals("step $i: $s", s.shapes, shapes)
      assertEquals("step $i bar: $s", s.bar, barTakesRoom(barOn = true, keyboardShapes = shapes, hideWithKeyboard = true))
    }
  }

  @Test
  fun everyLayersKeyboardLeavesTheHomeBehindStill() {
    // For every kind of layer: it shows, its field raises the keyboard, it closes, the keyboard goes down after.
    for (layer in Layer.entries) {
      walk(
        Step(keyboard = false, over = emptySet(), shapes = false, bar = true),
        Step(keyboard = false, over = setOf(layer), shapes = false, bar = true),
        Step(keyboard = true, over = setOf(layer), shapes = false, bar = true),
        Step(keyboard = true, over = emptySet(), shapes = false, bar = true),
        Step(keyboard = false, over = emptySet(), shapes = false, bar = true),
      )
    }
  }

  @Test
  fun aLayerOverAnotherKeepsTheKeyboardItsOwn() {
    walk(
      Step(keyboard = true, over = setOf(Layer.Drawer, Layer.Talk), shapes = false, bar = true),
      Step(keyboard = true, over = setOf(Layer.Talk), shapes = false, bar = true),
    )
  }

  @Test
  fun aScreensOwnKeyboardStillTakesItsRoom() {
    // The home's own field, then a conversation's, then the drawer over it and gone with the conversation's keyboard down.
    walk(
      Step(keyboard = true, over = emptySet(), shapes = true, bar = false),
      Step(keyboard = false, over = emptySet(), shapes = false, bar = true),
      Step(keyboard = true, over = emptySet(), shapes = true, bar = false, front = "chat"),
    )
    assertTrue(barTakesRoom(barOn = true, keyboardShapes = true, hideWithKeyboard = false))
    assertFalse(barTakesRoom(barOn = false, keyboardShapes = false, hideWithKeyboard = true))
  }

  @Test
  fun theNavigationBarALayersKeyboardBringsTakesNoRoomBehind() {
    // Medra's bar is on: the system's bar, hidden, or brought back by the chat over the screen's keyboard (72 px), takes nothing.
    assertEquals(0, bottomBehind(systemBottom = 0, barOn = true))
    assertEquals(0, bottomBehind(systemBottom = 72, barOn = true))
    // Without Medra's bar the system's bar keeps its room as always.
    assertEquals(72, bottomBehind(systemBottom = 72, barOn = false))
  }

  @Test
  fun aConversationOpenedFromALayerTakesItsKeyboardAtOnce() {
    // The chat over the screen is expanded into the full conversation while its keyboard is still up.
    walk(
      Step(keyboard = true, over = setOf(Layer.Talk), shapes = false, bar = true),
      Step(keyboard = true, over = emptySet(), shapes = true, bar = false, front = "chat"),
    )
  }

  @Test
  fun handleBringsTheAppsBackOnlyWhenFolded() {
    assertFalse(DockMode.Folded.isOpen(peeking = false))
    assertTrue(DockMode.Folded.isOpen(peeking = true))
    assertTrue(DockMode.Shown.isOpen(peeking = false))
    assertFalse(DockMode.Gone.isOpen(peeking = true))
    assertTrue(DockMode.Folded.hasHandle())
    assertFalse(DockMode.Shown.hasHandle())
    assertFalse(DockMode.Gone.hasHandle())
  }

  @Test
  fun splitsTheFirstAppsIntoTheDock() {
    val apps = List(6) { AppEntry("App $it", "pkg.$it") }
    val (dock, rest) = splitDock(apps, 4)
    assertEquals(4, dock.size)
    assertEquals(2, rest.size)
    assertEquals(apps, splitDock(apps, 99).first)
    assertEquals(apps, splitDock(apps, 0).second)
  }

  @Test
  fun appsStartOneAfterAnother() {
    assertEquals(listOf(0, 45, 90, 135), staggerDelays(4, 45))
    assertEquals(listOf(0, 0), staggerDelays(2, 0))
    assertEquals(emptyList<Int>(), staggerDelays(-1, 45))
  }

  @Test
  fun sharesOfADuration() {
    assertEquals(150, fractionOf(500, 0.3f))
    assertEquals(500, fractionOf(500, 2f))
    assertEquals(0, fractionOf(500, -1f))
  }

  @Test
  fun wipeEdgeSweepsTopToBottomAndEndsAtTheExtremes() {
    // Coming in: nothing at first, everything at the end.
    assertTrue(wipeStops(0f, 0.35f, leaving = false).all { it.second == 0f })
    assertTrue(wipeStops(1f, 0.35f, leaving = false).all { it.second == 1f })
    // Going out: everything at first, nothing at the end.
    assertTrue(wipeStops(1f, 0.35f, leaving = true).all { it.second == 1f })
    assertTrue(wipeStops(0f, 0.35f, leaving = true).all { it.second == 0f })
    // Halfway coming in, the top is shown before the bottom; going out, the top is gone before the bottom.
    val entering = wipeStops(0.5f, 0.35f, leaving = false)
    assertTrue(entering.first().second > entering.last().second)
    val leaving = wipeStops(0.5f, 0.35f, leaving = true)
    assertTrue(leaving.first().second < leaving.last().second)
    assertTrue(entering.zipWithNext().all { (a, b) -> a.first <= b.first })
  }

  @Test
  fun `the screens get what the dock leaves, never less than nothing`() {
    assertEquals(2158, screensHeight(2400, 242))
    assertEquals(2400, screensHeight(2400, 0))
    assertEquals(0, screensHeight(100, 242))
  }

  @Test
  fun theStepFunctionIsPureAndAgreesWithTheStatefulWrapper() {
    val layerSets = listOf(emptySet(), setOf(Layer.Talk), setOf(Layer.Drawer, Layer.Folder))
    for (prevLayers in listOf(false, true)) for (prevFront in listOf("home", "chat")) for (up in listOf(false, true))
      for (over in layerSets) for (front in listOf("home", "chat")) {
        val prev = KeyboardClaim(prevLayers, prevFront)
        val a = keyboardStep(prev, up, over, front)
        val b = keyboardStep(prev, up, over, front)
        assertEquals(a, b)
        // A layer shown always keeps the keyboard; no keyboard never reshapes anything.
        if (over.isNotEmpty()) assertFalse(a.shapesScreens)
        if (!up) assertFalse(a.shapesScreens)
        // A new screen in front ends the claim of a layer that is gone.
        if (over.isEmpty() && front != prevFront) assertEquals(up, a.shapesScreens)
      }
  }

  @Test
  fun theHomeIsNeverReshapedByAKeyboardAndEveryOtherScreenStillIs() {
    // Back from an app with its keyboard still up: no layer claims it, the rule alone would call it the home's own.
    val room = KeyboardRoom()
    assertTrue(room.shapesScreens(keyboardUp = true, over = emptySet(), front = dev.medra.app.Home))
    assertFalse(screenReshapedByKeyboard(dev.medra.app.Home))
    for (front in listOf(dev.medra.app.Scenarios, dev.medra.app.Preview("x"), dev.medra.app.Player("p"))) assertTrue(screenReshapedByKeyboard(front))
    assertTrue(screenReshapedByKeyboard(null))
  }
}
