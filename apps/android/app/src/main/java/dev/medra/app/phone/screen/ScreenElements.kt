package dev.medra.app.phone.screen

import dev.medra.app.settings.ScreenDriverSettings
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.w3c.dom.Element
import org.xml.sax.InputSource

/** What an element is for an agent, by the name the wire gives it. */
enum class ElementRole(val wire: String) { Button("button"), Field("field"), Text("text"), Item("item"), Switch("switch"), Other("other") }

/** A rectangle on the screen, in pixels: left, top, right, bottom. */
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
  val width: Int get() = right - left
  val height: Int get() = bottom - top
  val centerX: Int get() = left + width / 2
  val centerY: Int get() = top + height / 2

  fun json(): JsonArray = JsonArray(listOf(left, top, right, bottom).map { JsonPrimitive(it) })

  companion object {
    private val FORM = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")

    /** Bounds as a dump writes them: `[0,63][1080,210]`. */
    fun of(text: String): Bounds? = FORM.matchEntire(text.trim())?.destructured?.let { (l, t, r, b) -> Bounds(l.toInt(), t.toInt(), r.toInt(), b.toInt()) }
  }
}

/**
 * One element of the screen as an agent sees it: its index in the read ([i]), what it is for, the words on it ([text]: its
 * own text, its description, or the text inside it for a row that holds several), the [hint] of an empty field, and its
 * place. [checked] is set only for an element that can be checked (a switch, a box, a radio button): whether it is on.
 * [password] is kept on the phone only: a field whose text is hidden cannot be checked after typing.
 */
data class ScreenElement(
  val i: Int,
  val role: ElementRole,
  val text: String,
  val hint: String = "",
  val enabled: Boolean = true,
  val focused: Boolean = false,
  val bounds: Bounds,
  val password: Boolean = false,
  val checked: Boolean? = null,
) {
  /** The element on the wire; `checked` only when it can be checked, so an element that cannot never says "off". */
  fun json(): JsonObject = JsonObject(
    buildMap {
      put("i", JsonPrimitive(i))
      put("role", JsonPrimitive(role.wire))
      put("text", JsonPrimitive(text))
      put("hint", JsonPrimitive(hint))
      put("enabled", JsonPrimitive(enabled))
      put("focused", JsonPrimitive(focused))
      checked?.let { put("checked", JsonPrimitive(it)) }
      put("bounds", bounds.json())
    },
  )
}

/**
 * A read of the screen: the app in front ([pkg]), its elements, and the [id] that later actions name it by. [cut] counts the
 * elements left out past the most a read gives back. [width] and [height] are the screen's, for swipes.
 */
data class Screen(val id: String, val pkg: String, val elements: List<ScreenElement>, val width: Int, val height: Int, val cut: Int = 0) {
  /** The screen as the wire carries it: `{id, package, elements}`, and `cut` only when some were left out. */
  fun json(): JsonObject = JsonObject(
    buildMap {
      put("id", JsonPrimitive(id))
      put("package", JsonPrimitive(pkg))
      put("elements", JsonArray(elements.map { it.json() }))
      if (cut > 0) put("cut", JsonPrimitive(cut))
    },
  )
}

/** What a dump came to before it has an id: the package in front, the elements, the screen's size and how many were cut. */
data class ParsedScreen(val pkg: String, val elements: List<ScreenElement>, val width: Int, val height: Int, val cut: Int = 0)

/**
 * Turns a `uiautomator dump` into the compact list an agent reads. A node is kept when a person could act on it (it is
 * clickable, checkable, editable) or when it carries words and no kept node above it does: a row of Settings, a clickable
 * layout with a title and a summary inside, is one item with both words, and the words inside it are not listed again.
 * Nodes with no size, or wholly off the screen, are left out.
 */
object UiDump {
  private val LIST_CLASSES = listOf("RecyclerView", "ListView", "GridView")
  private val SWITCH_CLASSES = listOf("Switch", "ToggleButton", "CheckBox", "RadioButton", "CheckedTextView")
  private val FIELD_CLASSES = listOf("EditText", "AutoCompleteTextView")
  private val BUTTON_CLASSES = listOf("Button", "ImageButton", "FloatingActionButton")

  private fun Element.attr(name: String): String = getAttribute(name).orEmpty()
  private fun Element.flag(name: String): Boolean = getAttribute(name) == "true"
  private fun Element.nodes(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == "node" }
  private fun Element.cls(): String = attr("class").substringAfterLast('.')

  private fun Element.actionable(): Boolean =
    flag("clickable") || flag("long-clickable") || flag("checkable") || isField()

  /** A field takes text: an editable node (the phone's own reads say so), or one of the classes that are fields. */
  private fun Element.isField(): Boolean = flag("editable") || cls().let { c -> FIELD_CLASSES.any { c.contains(it) } }

  /** The words a node carries: its text, else its description. */
  private fun Element.words(): String = attr("text").trim().ifEmpty { attr("content-desc").trim() }

  /** The words inside a node, in order, each once, for a row whose own node has none. */
  private fun Element.inner(): List<String> = nodes().flatMap { child -> listOfNotNull(child.words().ifEmpty { null }) + child.inner() }.distinct()

  private fun Element.isList(): Boolean = cls().let { c -> LIST_CLASSES.any { c.contains(it) } }

  private fun roleOf(node: Element, inList: Boolean): ElementRole {
    val c = node.cls()
    return when {
      node.isField() -> ElementRole.Field
      node.flag("checkable") || SWITCH_CLASSES.any { c.contains(it) } -> ElementRole.Switch
      inList && node.actionable() -> ElementRole.Item
      BUTTON_CLASSES.any { c.contains(it) } -> ElementRole.Button
      node.actionable() -> ElementRole.Button
      node.words().isNotEmpty() -> ElementRole.Text
      else -> ElementRole.Other
    }
  }

  private fun cut(text: String, max: Int): String = if (text.length <= max) text else text.take(maxOf(0, max - 1)).trimEnd() + "…"

  /** Null when [xml] is not a dump with a screen in it. */
  fun parse(xml: String, settings: ScreenDriverSettings = ScreenDriverSettings()): ParsedScreen? {
    val doc = runCatching {
      val factory = DocumentBuilderFactory.newInstance()
      // A dump is the phone's own, but nothing from outside is fetched while reading it all the same.
      runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
      factory.isExpandEntityReferences = false
      // The shell may print a line before the dump ("UI hierchary dumped to ..."): the document starts at its own first tag.
      val start = xml.indexOf("<?xml").takeIf { it >= 0 } ?: xml.indexOf("<hierarchy").takeIf { it >= 0 } ?: return null
      factory.newDocumentBuilder().parse(InputSource(xml.substring(start).reader()))
    }.getOrNull() ?: return null
    val hierarchy = doc.documentElement?.takeIf { it.tagName == "hierarchy" } ?: return null
    val roots = hierarchy.nodes()
    val root = roots.firstOrNull() ?: return null
    // The phone's own reads say the screen's size, since a dialog's window is smaller than the screen; a plain dump does not.
    val width = hierarchy.attr("width").toIntOrNull()
    val height = hierarchy.attr("height").toIntOrNull()
    val screen = if (width != null && height != null && width > 0 && height > 0) Bounds(0, 0, width, height) else Bounds.of(root.attr("bounds")) ?: return null
    val kept = mutableListOf<ScreenElement>()
    fun visit(node: Element, inList: Boolean, absorbed: Boolean, row: String) {
      val bounds = Bounds.of(node.attr("bounds"))
      // A sliver at the edge of a list (a row scrolled almost out) cannot be tapped: it is left out like a hidden one.
      val shown = bounds != null && bounds.width >= settings.minSidePx && bounds.height >= settings.minSidePx &&
        bounds.right > screen.left && bounds.left < screen.right && bounds.bottom > screen.top && bounds.top < screen.bottom
      val actionable = node.actionable()
      val own = node.words()
      val role = roleOf(node, inList)
      // A field shows its hint as its text while empty on older Androids; the dump's `hint` says which.
      val hint = node.attr("hint").trim()
      val text = when {
        role == ElementRole.Field && own == hint -> ""
        own.isNotEmpty() -> own
        actionable -> node.inner().joinToString(" · ")
        else -> ""
      }.ifEmpty {
        // A switch with no words of its own or inside it is named by the row it sits in ("Airplane mode").
        if (role == ElementRole.Switch) row else ""
      }
      val keep = shown && !absorbed && (actionable || text.isNotEmpty())
      if (keep) {
        kept += ScreenElement(
          i = kept.size,
          role = role,
          text = cut(text, settings.maxTextChars),
          hint = cut(hint, settings.maxTextChars),
          enabled = node.attr("enabled") != "false",
          focused = node.flag("focused"),
          bounds = bounds!!,
          password = node.flag("password"),
          checked = if (node.flag("checkable")) node.flag("checked") else null,
        )
      }
      // The words inside a kept actionable row are its own; a field, a switch or a button inside it is still listed.
      val childAbsorbed = absorbed || keep && actionable
      val list = node.isList()
      for (child in node.nodes()) {
        visit(child, inList = list, absorbed = childAbsorbed && !child.actionable(), row = if (keep && actionable && text.isNotEmpty()) text else row)
      }
    }
    for (r in roots) visit(r, inList = false, absorbed = false, row = "")
    val pkg = root.attr("package")
    val max = settings.maxElements.coerceAtLeast(1)
    return ParsedScreen(pkg, kept.take(max), screen.width, screen.height, cut = (kept.size - max).coerceAtLeast(0))
  }
}
