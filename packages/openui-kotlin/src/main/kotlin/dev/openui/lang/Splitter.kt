package dev.openui.lang

/** A statement cut from the tokens: its name, the kind of token that named it, the tokens of its expression and its text. */
internal class RawStatement(val id: String, val tokens: List<Token>, val text: String)

/**
 * Cuts prepared text into statements (language.md, sections 1.4 and 4). Text is first closed (strings and brackets),
 * then read as tokens, then cut at newlines that sit at bracket depth zero with no ternary open.
 */
internal object Splitter {
  class Closed(val text: String, val wasIncomplete: Boolean)

  /** Closes an unterminated string and unclosed brackets. A closer that does not match the open bracket is ignored. */
  fun autoClose(input: String): Closed {
    val stack = ArrayList<Char>()
    var inStr = 0.toChar()
    var esc = false
    for (c in input) {
      if (esc) { esc = false; continue }
      if (c == '\\' && inStr != 0.toChar()) { esc = true; continue }
      if (inStr != 0.toChar()) { if (c == inStr) inStr = 0.toChar(); continue }
      if (c == '"' || c == '\'') { inStr = c; continue }
      when {
        c == '(' || c == '[' || c == '{' -> stack += c
        c == ')' && stack.lastOrNull() == '(' -> stack.removeAt(stack.lastIndex)
        c == ']' && stack.lastOrNull() == '[' -> stack.removeAt(stack.lastIndex)
        c == '}' && stack.lastOrNull() == '{' -> stack.removeAt(stack.lastIndex)
      }
    }
    val incomplete = inStr != 0.toChar() || stack.isNotEmpty()
    if (!incomplete) return Closed(input, false)
    val out = StringBuilder(input)
    if (inStr != 0.toChar()) {
      if (esc) out.append('\\')
      out.append(inStr)
    }
    for (j in stack.indices.reversed()) out.append(if (stack[j] == '(') ')' else if (stack[j] == '[') ']' else '}')
    return Closed(out.toString(), true)
  }

  /**
   * Splits the tokens of [src] into statements. A line that is not `name = expression` is skipped to its end,
   * whatever brackets it holds. A statement runs to a newline at depth zero, unless a ternary is open or the next
   * token continues it.
   */
  fun split(src: String): List<RawStatement> {
    val tokens = Lexer.lex(src).tokens
    val out = ArrayList<RawStatement>()
    var pos = 0
    fun skipLine() { while (pos < tokens.size && tokens[pos].t != T.NEWLINE && tokens[pos].t != T.EOF) pos++ }
    while (pos < tokens.size) {
      while (pos < tokens.size && tokens[pos].t == T.NEWLINE) pos++
      if (pos >= tokens.size || tokens[pos].t == T.EOF) break
      val head = tokens[pos]
      if (head.t != T.IDENT && head.t != T.COMP && head.t != T.STATE) { skipLine(); continue }
      pos++
      if (pos >= tokens.size || tokens[pos].t != T.EQ) { skipLine(); continue }
      pos++
      val expr = ArrayList<Token>()
      var depth = 0
      var ternary = 0
      while (pos < tokens.size && tokens[pos].t != T.EOF) {
        val tt = tokens[pos].t
        if (tt == T.NEWLINE && depth <= 0 && ternary <= 0) {
          var peek = pos + 1
          while (peek < tokens.size && tokens[peek].t == T.NEWLINE) peek++
          val next = if (peek < tokens.size) tokens[peek].t else T.EOF
          if (next == T.QUESTION || (next == T.COLON && ternary > 0)) { pos++; continue }
          break
        }
        if (tt == T.NEWLINE) { pos++; continue }
        if (tt == T.LPAREN || tt == T.LBRACK || tt == T.LBRACE) depth++
        else if ((tt == T.RPAREN || tt == T.RBRACK || tt == T.RBRACE) && depth > 0) depth--
        else if (tt == T.QUESTION && depth == 0) ternary++
        else if (tt == T.COLON && depth == 0 && ternary > 0) ternary--
        expr += tokens[pos++]
      }
      if (expr.isNotEmpty()) {
        val end = tokens.getOrNull(pos)?.start ?: src.length
        out += RawStatement(head.text, expr, src.substring(head.start, end).trimEnd())
      }
    }
    return out
  }

  /**
   * The text up to where the last complete statement ends, and the text after it. Completion is decided on the
   * characters, as it is while streaming: a newline at depth zero ends a statement unless a ternary is open or the
   * next non-blank character is `?` (or `:` with a ternary open).
   */
  fun scanCompleted(cleaned: String): Int {
    var depth = 0
    var ternary = 0
    var inStr = 0.toChar()
    var esc = false
    var stmtStart = 0
    var i = 0
    while (i < cleaned.length) {
      val c = cleaned[i]
      if (esc) { esc = false; i++; continue }
      if (c == '\\' && inStr != 0.toChar()) { esc = true; i++; continue }
      if (inStr != 0.toChar()) { if (c == inStr) inStr = 0.toChar(); i++; continue }
      if (c == '"' || c == '\'') { inStr = c; i++; continue }
      when {
        c == '(' || c == '[' || c == '{' -> depth++
        c == ')' || c == ']' || c == '}' -> depth = maxOf(0, depth - 1)
        c == '?' && depth == 0 -> ternary++
        c == ':' && depth == 0 && ternary > 0 -> ternary--
        c == '\n' && depth <= 0 && ternary <= 0 -> {
          var peek = i + 1
          while (peek < cleaned.length && (cleaned[peek] == ' ' || cleaned[peek] == '\t' || cleaned[peek] == '\r' || cleaned[peek] == '\n')) peek++
          if (peek < cleaned.length && (cleaned[peek] == '?' || (cleaned[peek] == ':' && ternary > 0))) { i++; continue }
          stmtStart = i + 1
        }
      }
      i++
    }
    return stmtStart
  }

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
}
