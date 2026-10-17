package dev.openui.lang

/** One statement's text. A completed statement ended with a newline that nothing can extend. */
internal class Segment(val text: String, val completed: Boolean)

/**
 * Cuts the prepared text into statements (language.md, section 1.4). A newline ends a statement only at
 * bracket depth zero, outside a string, with no ternary open and no `?` starting the next line. Streaming
 * (section 4, rule 1) makes the last boundary provisional until the next line has begun.
 */
internal object Splitter {
  fun split(text: String): List<Segment> {
    val out = mutableListOf<Segment>()
    val n = text.length
    var depth = 0
    var questions = 0
    var colons = 0
    var elseEmpty = false
    var start = 0
    var i = 0
    while (i < n) {
      val c = text[i]
      when {
        c == ' ' || c == '\t' || c == '\r' -> i++
        c == '\n' -> {
          if (depth == 0) {
            val open = questions > colons || elseEmpty
            val next = nextNonSpace(text, i + 1)
            if (!open && !(next >= 0 && text[next] == '?')) {
              out += Segment(text.substring(start, i), completed = next >= 0)
              start = i + 1
              questions = 0
              colons = 0
              elseEmpty = false
            }
          }
          i++
        }
        c == '"' || c == '\'' -> {
          if (depth == 0 && elseEmpty) elseEmpty = false
          i = skipString(text, i)
        }
        c == '(' || c == '[' || c == '{' -> {
          if (depth == 0 && elseEmpty) elseEmpty = false
          depth++
          i++
        }
        c == ')' || c == ']' || c == '}' -> {
          if (depth > 0) depth--
          i++
        }
        c == '?' -> {
          if (depth == 0) questions++
          i++
        }
        c == ':' -> {
          if (depth == 0 && questions > colons) {
            colons++
            elseEmpty = true
          }
          i++
        }
        else -> {
          if (depth == 0 && elseEmpty && (c.isLetterOrDigit() || c == '_' || c == '$' || c == '@' || c == '-' || c == '!')) elseEmpty = false
          i++
        }
      }
    }
    if (start < n && text.substring(start).isNotBlank()) out += Segment(text.substring(start), completed = false)
    return out
  }

  /** The index of the first character after the closing quote, or the end of the text when the string is open. */
  fun skipString(text: String, open: Int): Int {
    val quote = text[open]
    var i = open + 1
    while (i < text.length) {
      val c = text[i]
      if (c == '\\') i += 2
      else if (c == quote) return i + 1
      else i++
    }
    return text.length
  }

  private fun nextNonSpace(text: String, from: Int): Int {
    var i = from
    while (i < text.length) {
      if (!text[i].isWhitespace()) return i
      i++
    }
    return -1
  }
}
