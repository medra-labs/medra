package dev.medra.app.ui.connection

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** A picture of the release notes, full screen: a pinch zooms it, a double tap zooms in and a second one fits it again. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h740dp-xxhdpi")
class PictureViewerUiTest {
  @get:Rule val rule = createComposeRule()

  private fun zoomed(percent: Int) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "$percent %")

  private fun show() {
    val picture = Bitmap.createBitmap(600, 3000, Bitmap.Config.ARGB_8888).asImageBitmap()
    rule.setContent { Zoomable(picture, Modifier.testTag("picture")) }
  }

  @Test
  fun aDoubleTapZoomsInAndASecondFitsItAgain() {
    show()
    rule.onNodeWithTag("picture").assert(zoomed(100))
    rule.onNodeWithTag("picture").performTouchInput { doubleClick(Offset(centerX, height * 0.2f)) }
    rule.onNodeWithTag("picture").assert(zoomed(250))
    rule.onNodeWithTag("picture").performTouchInput { doubleClick() }
    rule.onNodeWithTag("picture").assert(zoomed(100))
  }

  @Test
  fun aPinchZoomsIt() {
    show()
    rule.onNodeWithTag("picture").performTouchInput {
      pinch(Offset(centerX - 20f, centerY), Offset(centerX - 300f, centerY), Offset(centerX + 20f, centerY), Offset(centerX + 300f, centerY))
    }
    rule.onNodeWithTag("picture").assert(SemanticsMatcher("zoomed in") { (it.config.getOrElseNullable(SemanticsProperties.StateDescription) { null }?.removeSuffix(" %")?.toIntOrNull() ?: 0) > 150 })
  }
}
