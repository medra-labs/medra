package dev.openui.lang

internal enum class T {
  IDENT, COMP, STATE, FUNC, STR, NUM, TRUE, FALSE, NULL, NEWLINE,
  LPAREN, RPAREN, LBRACK, RBRACK, LBRACE, RBRACE, COMMA, COLON, QUESTION, DOT,
  EQ, EQEQ, NEQ, GT, GTE, LT, LTE, AND, OR, NOT, PLUS, MINUS, STAR, SLASH, PERCENT,
  EOF,
}

/** [text] is the source text of identifiers and numbers. [value] is a string's content or a number's value. */
internal class Token(val t: T, val text: String = "", val value: Any? = null, val start: Int = 0, val end: Int = 0)

internal class Lexed(val tokens: List<Token>, val unterminatedString: Boolean)

/** Tokens of one statement. Lexing never fails: a character that matches no rule is skipped (language.md, 1.3). */
internal object Lexer {
  private fun isIdentStart(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c == '_'

  private fun isIdentPart(c: Char) = isIdentStart(c) || c in '0'..'9'

  fun lex(src: String): Lexed {
    val tokens = ArrayList<Token>()
    var unterminated = false
    var i = 0
    val n = src.length
    var tokenStart = 0
    fun add(t: T, text: String = "", value: Any? = null) = tokens.add(Token(t, text, value, tokenStart, tokenStart))
    while (i < n) {
      val c = src[i]
      tokenStart = i
      when {
        c == ' ' || c == '\t' || c == '\r' -> i++
        c == '\n' -> { add(T.NEWLINE); i++ }
        c == '(' -> { add(T.LPAREN); i++ }
        c == ')' -> { add(T.RPAREN); i++ }
        c == '[' -> { add(T.LBRACK); i++ }
        c == ']' -> { add(T.RBRACK); i++ }
        c == '{' -> { add(T.LBRACE); i++ }
        c == '}' -> { add(T.RBRACE); i++ }
        c == ',' -> { add(T.COMMA); i++ }
        c == ':' -> { add(T.COLON); i++ }
        c == '?' -> { add(T.QUESTION); i++ }
        c == '=' -> if (src.startsWith("==", i)) { add(T.EQEQ); i += 2 } else { add(T.EQ); i++ }
        c == '!' -> if (src.startsWith("!=", i)) { add(T.NEQ); i += 2 } else { add(T.NOT); i++ }
        c == '>' -> if (src.startsWith(">=", i)) { add(T.GTE); i += 2 } else { add(T.GT); i++ }
        c == '<' -> if (src.startsWith("<=", i)) { add(T.LTE); i += 2 } else { add(T.LT); i++ }
        c == '&' -> { add(T.AND); i += if (src.startsWith("&&", i)) 2 else 1 }
        c == '|' -> { add(T.OR); i += if (src.startsWith("||", i)) 2 else 1 }
        c == '+' -> { add(T.PLUS); i++ }
        c == '*' -> { add(T.STAR); i++ }
        c == '/' -> { add(T.SLASH); i++ }
        c == '%' -> { add(T.PERCENT); i++ }
        c == '.' -> { add(T.DOT); i++ }
        c == '"' -> {
          val end = Splitter.skipString(src, i)
          val closed = end > i + 1 && src[end - 1] == '"' && !endsEscaped(src, i + 1, end - 1)
          if (!closed) unterminated = true
          val raw = src.substring(i + 1, if (closed) end - 1 else end)
          add(T.STR, value = decodeDouble(raw))
          i = end
        }
        c == '\'' -> {
          val end = Splitter.skipString(src, i)
          val closed = end > i + 1 && src[end - 1] == '\'' && !endsEscaped(src, i + 1, end - 1)
          if (!closed) unterminated = true
          val raw = src.substring(i + 1, if (closed) end - 1 else end)
          add(T.STR, value = decodeSingle(raw))
          i = end
        }
        c == '-' && !afterValue(tokens) && i + 1 < n && src[i + 1] in '0'..'9' -> i = number(src, i, tokens)
        c == '-' -> { add(T.MINUS); i++ }
        c in '0'..'9' -> i = number(src, i, tokens)
        c == '$' && i + 1 < n && isIdentStart(src[i + 1]) -> {
          var j = i + 1
          while (j < n && isIdentPart(src[j])) j++
          add(T.STATE, text = src.substring(i, j))
          i = j
        }
        c == '@' && i + 1 < n && isIdentStart(src[i + 1]) -> {
          var j = i + 1
          while (j < n && isIdentPart(src[j])) j++
          add(T.FUNC, text = src.substring(i + 1, j))
          i = j
        }
        isIdentStart(c) -> {
          var j = i
          while (j < n && isIdentPart(src[j])) j++
          val word = src.substring(i, j)
          when (word) {
            "true" -> add(T.TRUE)
            "false" -> add(T.FALSE)
            "null" -> add(T.NULL)
            else -> add(if (c in 'A'..'Z') T.COMP else T.IDENT, text = word)
          }
          i = j
        }
        else -> i++ // any other character is skipped
      }
    }
    tokens.add(Token(T.EOF, start = n, end = n))
    return Lexed(tokens, unterminated)
  }

  /** True when the quote at [closing] is itself escaped, so the string is still open. */
  private fun endsEscaped(src: String, from: Int, closing: Int): Boolean {
    var k = closing - 1
    var slashes = 0
    while (k >= from && src[k] == '\\') { slashes++; k-- }
    return slashes % 2 == 1
  }

  private fun afterValue(tokens: List<Token>): Boolean {
    val p = tokens.lastOrNull()?.t ?: return false
    return p == T.NUM || p == T.STR || p == T.IDENT || p == T.COMP || p == T.STATE || p == T.FUNC || p == T.RPAREN || p == T.RBRACK || p == T.TRUE || p == T.FALSE || p == T.NULL
  }

  private fun number(src: String, from: Int, tokens: MutableList<Token>): Int {
    var i = from
    val n = src.length
    if (src[i] == '-') i++
    while (i < n && src[i] in '0'..'9') i++
    if (i + 1 < n && src[i] == '.' && src[i + 1] in '0'..'9') {
      i++
      while (i < n && src[i] in '0'..'9') i++
    }
    if (i < n && (src[i] == 'e' || src[i] == 'E')) {
      i++
      if (i < n && (src[i] == '+' || src[i] == '-')) i++
      while (i < n && src[i] in '0'..'9') i++
    }
    val text = src.substring(from, i)
    // A dangling exponent ("1e") is not a usable number.
    val value = text.toDoubleOrNull() ?: 0.0
    tokens.add(Token(T.NUM, text = text, value = value, start = from, end = i))
    return i
  }

  /** JSON escapes. A trailing backslash, from a string cut off mid-escape, is kept as a backslash. */
  private fun decodeDouble(raw: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < raw.length) {
      val c = raw[i]
      if (c != '\\') { sb.append(c); i++; continue }
      if (i + 1 >= raw.length) { sb.append('\\'); i++; continue }
      when (val e = raw[i + 1]) {
        'n' -> { sb.append('\n'); i += 2 }
        't' -> { sb.append('\t'); i += 2 }
        'r' -> { sb.append('\r'); i += 2 }
        'b' -> { sb.append('\b'); i += 2 }
        'f' -> { sb.append('\u000C'); i += 2 }
        '"' -> { sb.append('"'); i += 2 }
        '\\' -> { sb.append('\\'); i += 2 }
        '/' -> { sb.append('/'); i += 2 }
        'u' -> {
          val hex = if (i + 6 <= raw.length) raw.substring(i + 2, i + 6) else ""
          val code = if (hex.length == 4) hex.toIntOrNull(16) else null
          if (code != null) { sb.append(code.toChar()); i += 6 } else { sb.append('\\').append('u'); i += 2 }
        }
        else -> { sb.append('\\').append(e); i += 2 }
      }
    }
    return sb.toString()
  }

  private fun decodeSingle(raw: String): String {
    val sb = StringBuilder()
    var i = 0
    while (i < raw.length) {
      val c = raw[i]
      if (c != '\\') { sb.append(c); i++; continue }
      if (i + 1 >= raw.length) { i++; continue }
      when (val e = raw[i + 1]) {
        'n' -> sb.append('\n')
        't' -> sb.append('\t')
        else -> sb.append(e) // \' and \\ and any other escaped character
      }
      i += 2
    }
    return sb.toString()
  }
}
