package dev.medra.app.ui.render

import android.view.View
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A view Medra made again for the same place is the one shown, for every kind it hosts (a part's WebView, a system
 * widget's host view, any view): on Jose's phone Tu día's part was made again when the server's screen replaced the one
 * kept on the phone, and the place kept showing the first WebView, destroyed and blank.
 */
@RunWith(AndroidJUnit4::class)
class HostedViewTest {
  @get:Rule val rule = createComposeRule()

  @Test
  fun aViewMadeAgainForThePlaceIsTheOneShownForEveryKind() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val kinds: List<() -> View> = listOf({ WebView(context) }, { android.appwidget.AppWidgetHostView(context) }, { View(context) })
    var shown by mutableStateOf<View>(View(context))
    rule.setContent { HostedView(shown) }
    for (make in kinds) {
      val before = shown
      rule.runOnIdle { shown = make() }
      rule.waitForIdle()
      assertNotNull(make.toString(), shown.parent)
      assertNull("the view it replaced left the screen", before.parent)
    }
  }
}
