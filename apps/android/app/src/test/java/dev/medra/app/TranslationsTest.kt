package dev.medra.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Every text the app shows in English has its Spanish too, with the same placeholders, so no screen falls back to English
 * on a phone in Spanish. A text marked translatable="false" (a name, a symbol) is left out.
 */
class TranslationsTest {
  private val res = File("src/main/res")

  private data class Entry(val kind: String, val name: String, val placeholders: Set<String>)

  private fun entries(folder: String): Map<String, Entry> {
    val files = File(res, folder).listFiles { f -> f.extension == "xml" }.orEmpty()
    val out = LinkedHashMap<String, Entry>()
    for (file in files) {
      val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
      val root = doc.documentElement
      if (root.tagName != "resources") continue
      val kids = root.childNodes
      for (i in 0 until kids.length) {
        val e = kids.item(i) as? Element ?: continue
        if (e.tagName !in setOf("string", "plurals", "string-array")) continue
        if (e.getAttribute("translatable") == "false") continue
        val name = e.getAttribute("name")
        out["${e.tagName}/$name"] = Entry(e.tagName, name, placeholders(e.textContent))
      }
    }
    return out
  }

  private val placeholder = Regex("%(\\d+\\$)?[sdf]")

  private fun placeholders(text: String): Set<String> = placeholder.findAll(text).map { it.value }.toSet()

  @Test
  fun everyTextHasItsSpanish() {
    val english = entries("values")
    val spanish = entries("values-es")
    assertTrue("no texts were read from $res", english.isNotEmpty())
    val missing = english.keys - spanish.keys
    assertEquals("texts with no Spanish in values-es/", emptyList<String>(), missing.sorted())
  }

  @Test
  fun aSpanishTextTakesTheSamePlaceholders() {
    val english = entries("values")
    val spanish = entries("values-es")
    val different = english.filter { (key, e) -> spanish[key]?.let { it.placeholders != e.placeholders } == true }.keys
    assertEquals("texts whose Spanish has other placeholders", emptyList<String>(), different.sorted())
  }

  /** Each Spanish text, item by item, as the phone shows it. */
  private fun spanishTexts(): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    for (file in File(res, "values-es").listFiles { f -> f.extension == "xml" }.orEmpty()) {
      val kids = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
      for (i in 0 until kids.length) {
        val e = kids.item(i) as? Element ?: continue
        val name = e.getAttribute("name")
        when (e.tagName) {
          "string" -> out += name to e.textContent
          "plurals", "string-array" -> {
            val items = e.getElementsByTagName("item")
            for (j in 0 until items.length) out += "$name[$j]" to items.item(j).textContent
          }
        }
      }
    }
    return out
  }

  // Words that say a text in values-es/ is still English: common, short, and never Spanish.
  private val english = setOf("the", "you", "your", "they", "their", "with", "this", "that", "what", "when", "which", "from", "would", "should", "there", "here", "into", "only", "every", "each", "how", "who", "where", "while", "after", "before", "cancel", "close", "back", "allow", "send", "save", "delete", "something", "went", "wrong", "try", "again")

  @Test
  fun noSpanishTextIsStillEnglish() {
    val texts = spanishTexts()
    assertTrue(texts.size > 100)
    val still = texts.filter { (_, text) -> Regex("[A-Za-z']+").findAll(text.replace(placeholder, " ")).any { it.value.lowercase() in english } }
    assertEquals("texts in values-es/ that are still English", emptyList<String>(), still.map { "${it.first}: ${it.second}" })
  }

  /**
   * A count beside a word that changes with it is a plural, so one is "1 paso dado" and not "1 pasos dados". A plain
   * string may put a number before a word only when the word stays the same for one and many: a unit ("min", "h"), "más",
   * "por ver", or [alwaysMany] (counts that are never one).
   */
  @Test
  fun aCountBesideAWordIsAPlural() {
    // A number that names one thing ("Línea 3 añadida", "Página 2 del inicio") is not a count either.
    val same = setOf("más", "min", "h", "s", "por", "de", "del", "of", "more", "waiting", "added", "changed", "deleted", "añadida", "cambiada", "borrada")
    // The app is built from dozens of libraries in several groups: neither count is ever one.
    val alwaysMany = setOf("credits_libraries_count")
    val counted = Regex("%(\\d+\\$)?d ([\\p{L}.]+)")
    val wrong = ArrayList<String>()
    for (folder in listOf("values", "values-es")) {
      for (file in File(res, folder).listFiles { f -> f.extension == "xml" }.orEmpty()) {
        val kids = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
        for (i in 0 until kids.length) {
          val e = kids.item(i) as? Element ?: continue
          if (e.tagName != "string" || e.getAttribute("name") in alwaysMany) continue
          val words = counted.findAll(e.textContent).map { it.groupValues[2].lowercase() }.filter { it !in same && it.first().isLowerCase() }
          if (words.any()) wrong += "$folder/${e.getAttribute("name")}: ${e.textContent}"
        }
      }
    }
    assertEquals("counts beside a word that is not a plural", emptyList<String>(), wrong)
  }

  @Test
  fun spanishHasNothingEnglishLacks() {
    val stale = entries("values-es").keys - entries("values").keys
    assertEquals("Spanish texts with no English one", emptyList<String>(), stale.sorted())
  }
}
