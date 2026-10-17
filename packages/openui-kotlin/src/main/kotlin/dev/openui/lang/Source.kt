package dev.openui.lang

/**
 * Prepares the text a model wrote before it is read (language.md, section 1.2): the host's marker lines go,
 * fences are extracted, comments are stripped and the ends are trimmed.
 */
internal object Source {
  fun prepare(raw: String): String = stripComments(extractFences(Messages.content(raw))).trim()

  /** The contents of every fence joined with newlines. Without a fence, the whole text is the program. */
  fun extractFences(text: String): String {
    if (!hasFence(text)) return text
    val parts = mutableListOf<String>()
    var i = 0
    val n = text.length
    while (i < n) {
      // A fence opens only with three backticks at the start of a line.
      val atLineStart = i == 0 || text[i - 1] == '\n'
      if (atLineStart && text.startsWith("```", i)) {
        var j = i + 3
        while (j < n && text[j] != '\n') j++ // the language tag
        val contentStart = if (j < n) j + 1 else n
        var k = contentStart
        var inString = false
        var closed = false
        while (k < n) {
          val c = text[k]
          if (inString) {
            if (c == '\\') k++ else if (c == '"') inString = false
          } else if (c == '"') {
            inString = true
          } else if (text.startsWith("```", k)) {
            closed = true
            break
          }
          k++
        }
        if (closed) {
          parts += text.substring(contentStart, k)
          i = k + 3
        } else {
          parts += text.substring(minOf(contentStart, n), n)
          i = n
        }
      } else {
        // Skip the rest of this line: prose.
        val nl = text.indexOf('\n', i)
        i = if (nl < 0) n else nl + 1
      }
    }
    return parts.joinToString("\n")
  }

  private fun hasFence(text: String): Boolean {
    var i = 0
    while (i < text.length) {
      if ((i == 0 || text[i - 1] == '\n') && text.startsWith("```", i)) return true
      val nl = text.indexOf('\n', i)
      if (nl < 0) return false
      i = nl + 1
    }
    return false
  }

  /** `//` and `#` start a comment to the end of the line. Markers inside strings are not comments. */
  fun stripComments(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    var quote = 0.toChar()
    while (i < text.length) {
      val c = text[i]
      if (quote != 0.toChar()) {
        out.append(c)
        if (c == '\\' && i + 1 < text.length) {
          out.append(text[i + 1])
          i += 2
          continue
        }
        if (c == quote) quote = 0.toChar()
        i++
        continue
      }
      when {
        c == '"' || c == '\'' -> { quote = c; out.append(c); i++ }
        c == '#' || (c == '/' && i + 1 < text.length && text[i + 1] == '/') -> {
          while (i < text.length && text[i] != '\n') i++
        }
        else -> { out.append(c); i++ }
      }
    }
    return out.toString()
  }
}
