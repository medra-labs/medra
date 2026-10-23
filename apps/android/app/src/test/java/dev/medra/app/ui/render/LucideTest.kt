package dev.medra.app.ui.render

import android.content.Context
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * The phone draws any Lucide icon from the set in its assets, the same release as the server's index and the contract's
 * names (scripts/lucide-index.py): the weather's skies the old list lacked among them, an old name as the icon it still
 * means, and nothing for a name the set does not have.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LucideTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()

  @Test
  fun theWholeSetIsThereAndTheWeatherSkiesDraw() {
    assertTrue(Lucide.size(context) > 1800)
    for (name in listOf("cloud", "cloud-sun", "cloud-moon", "cloud-fog", "cloud-drizzle", "cloud-lightning", "snowflake", "glass-water", "hand-fist")) {
      assertNotNull(name, Lucide.vector(context, name))
      val picture = Lucide.bitmap(context, name, 48, Color.WHITE)!!
      var inked = 0
      for (x in 0 until 48) for (y in 0 until 48) if (Color.alpha(picture.getPixel(x, y)) > 0) inked++
      assertTrue("$name draws nothing", inked > 20)
    }
  }

  @Test
  fun anOldNameIsTheIconItStillMeansAndAnUnknownOneDrawsNothingOrTheFallback() {
    assertEquals("face-slightly-smiling", Lucide.canonical(context, "smile"))
    assertEquals("sliders-horizontal", Lucide.canonical(context, "sliders"))
    assertEquals("circle-question-mark", Lucide.canonical(context, "circle-help"))
    assertNull(Lucide.vector(context, "not-an-icon"))
    assertNotNull(Lucide.bitmap(context, "not-an-icon", 24, Color.WHITE, fallback = "layout-grid"))
    assertNull(Lucide.bitmap(context, "not-an-icon", 24, Color.WHITE))
  }

  /** Every icon the app's code names by a literal draws: a name that left Lucide would draw nothing. */
  @Test
  fun everyIconTheCodeNamesIsInTheSet() {
    val named = Regex("""(?:lucide|Glyph|Icon|icon\s*=|IconTile|CardIcon|HeaderIcon|RoundIcon|StepIcon|ActionIcon|AwayIcon)\(?\s*"([a-z0-9]+(?:-[a-z0-9]+)*)"""")
    val names = File("src/main/java").walk().filter { it.extension == "kt" }.flatMap { f -> named.findAll(f.readText()).map { it.groupValues[1] } }.toSet()
    assertTrue(names.size > 40)
    val missing = names.filter { !Lucide.has(context, it) }
    assertEquals(emptyList<String>(), missing.sorted())
  }
}
