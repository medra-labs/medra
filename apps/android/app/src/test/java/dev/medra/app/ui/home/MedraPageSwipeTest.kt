package dev.medra.app.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.settings.MedraPageSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The swipe to the Medra page: a swipe right on the home's first page pulls the page in, a swipe left puts it away, a swipe
 * right on a later page only turns the home's pages, a row on the page slides first and a swipe left it cannot take puts the
 * page away, and while the page is off (or the home is zoomed out) nothing pulls it.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class MedraPageSwipeTest {
  @get:Rule val compose = createComposeRule()

  private lateinit var page: MedraPageState
  private lateinit var pager: PagerState
  private var enabled by mutableStateOf(true)

  /** How many items the page's one row holds: a few fit the width, many slide. */
  private var rowItems = 0

  private fun show(start: Int = 0) = compose.setContent {
    MaterialTheme {
      page = rememberMedraPageState()
      pager = rememberPagerState(initialPage = start) { 3 }
      MedraPageHost(page, enabled, MedraPageSettings(), page = {
        Box(Modifier.fillMaxSize()) {
          Text("Medra")
          LazyRow(Modifier.fillMaxWidth().padding(top = 80.dp).testTag("row")) { items(rowItems) { Box(Modifier.size(100.dp)) { Text("$it") } } }
        }
      }) {
        HorizontalPager(pager, Modifier.fillMaxSize().testTag("home-pages")) { i -> Box(Modifier.fillMaxSize()) { Text("Página ${i + 1}") } }
      }
    }
  }

  private fun swipe(right: Boolean, tag: String = "home-pages") = compose.onNodeWithTag(tag).performTouchInput { if (right) swipeRight() else swipeLeft() }

  @Test
  fun a_swipe_right_on_the_first_page_opens_the_page_and_a_swipe_left_closes_it() {
    show()
    swipe(right = true)
    compose.waitForIdle()
    assertEquals(1f, page.shown)
    compose.onNodeWithTag("medra-page").assertIsDisplayed()
    swipe(right = false, tag = "medra-page")
    compose.waitForIdle()
    assertEquals(0f, page.shown)
    assertEquals(0, pager.currentPage)
  }

  @Test
  fun a_long_row_on_the_page_slides_and_the_page_stays() = swipeOnRow(items = 40, shownAfter = 1f)

  @Test
  fun a_swipe_left_a_short_row_cannot_take_closes_the_page() = swipeOnRow(items = 2, shownAfter = 0f)

  private fun swipeOnRow(items: Int, shownAfter: Float) {
    rowItems = items
    show()
    compose.runOnIdle { page.show() }
    compose.waitForIdle()
    swipe(right = false, tag = "row")
    compose.waitForIdle()
    assertEquals(shownAfter, page.shown)
  }

  @Test
  fun a_swipe_right_on_a_later_page_turns_the_home_s_pages() {
    show(start = 1)
    swipe(right = true)
    compose.waitForIdle()
    assertEquals(0, pager.currentPage)
    assertFalse(page.isOpen)
  }

  @Test
  fun off_or_zoomed_out_nothing_pulls_it() {
    enabled = false
    show()
    swipe(right = true)
    compose.waitForIdle()
    assertFalse(page.isOpen)
    compose.onNodeWithTag("medra-page").assertDoesNotExist()
  }

  @Test
  fun show_and_hide_move_it_on_the_curve() {
    show()
    compose.runOnIdle { page.show() }
    compose.waitForIdle()
    assertTrue(page.shown == 1f)
    compose.runOnIdle { page.hide() }
    compose.waitForIdle()
    assertEquals(0f, page.shown)
  }
}
