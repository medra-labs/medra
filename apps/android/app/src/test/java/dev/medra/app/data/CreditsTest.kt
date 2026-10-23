package dev.medra.app.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The credits in Acerca de: Licensee's report of the libraries, and the photos' table. */
class CreditsTest {
  private val report = """
    [
      {"groupId":"androidx.compose.ui","artifactId":"ui-text","version":"1.10.0","name":"Compose UI Text",
       "spdxLicenses":[{"identifier":"Apache-2.0","name":"Apache License 2.0","url":"https://www.apache.org/licenses/LICENSE-2.0"}],
       "scm":{"url":"https://cs.android.com"}},
      {"groupId":"androidx.compose.ui","artifactId":"ui","version":"1.10.0",
       "spdxLicenses":[{"identifier":"Apache-2.0","name":"Apache License 2.0","url":"https://www.apache.org/licenses/LICENSE-2.0"}]},
      {"groupId":"com.google.android.gms","artifactId":"play-services-base","version":"18.5.0",
       "unknownLicenses":[{"name":"Android Software Development Kit License","url":"https://developer.android.com/studio/terms.html"}]}
    ]
  """.trimIndent()

  @Test
  fun `the report is read into groups, in order, each with the licences of its libraries once`() {
    val groups = groupedLibraries(librariesOf(report))
    assertEquals(listOf("androidx.compose.ui", "com.google.android.gms"), groups.map { it.group })
    assertEquals(listOf("ui", "ui-text"), groups[0].libraries.map { it.artifactId })
    assertEquals(listOf("Apache License 2.0" to "https://www.apache.org/licenses/LICENSE-2.0"), groups[0].licences)
    assertEquals(listOf("Android Software Development Kit License" to "https://developer.android.com/studio/terms.html"), groups[1].licences)
  }

  @Test
  fun `a report that is missing or broken is no libraries, not a crash`() {
    assertTrue(librariesOf(null).isEmpty())
    assertTrue(librariesOf("not json").isEmpty())
  }

  @Test
  fun `the photos are read from the table, without its header, and a short row is left out`() {
    val md = """
      # Photo credits

      | Name | File on Commons | Licence | Author |
      | --- | --- | --- | --- |
      | glove0 | Boxing gloves.jpg | CC BY 2.5 | en:User:Andman8 |
      | broken | only two |
    """.trimIndent()
    assertEquals(listOf(PhotoCredit("glove0", "Boxing gloves.jpg", "CC BY 2.5", "en:User:Andman8")), photoCreditsOf(md))
  }

  @Test
  fun `every photo the examples carry has its credit`() {
    // The same folder the build copies into the app's assets, with the photos and their CREDITS.md.
    val folder = File("../../web/public/photos")
    val credited = photoCreditsOf(File(folder, "CREDITS.md").readText()).map { it.name }.toSet()
    val photos = folder.listFiles().orEmpty().filter { it.extension == "jpg" }.map { it.nameWithoutExtension }
    assertTrue(photos.isNotEmpty())
    assertEquals(emptyList<String>(), photos.filter { it !in credited })
  }
}
