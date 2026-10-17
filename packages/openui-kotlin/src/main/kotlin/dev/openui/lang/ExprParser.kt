package dev.openui.lang

internal class TooDeep : RuntimeException("nesting too deep")

private const val MAX_DEPTH = 400

/** Reads one statement's tokens into an [Expr] by recursive descent over the grammar of language.md, 1.6. */
internal class ExprParser(private val tokens: List<Token>) {
  private var pos = 0
  var openedBrackets = 0
    private set

  /** True when the tokens ended before an open bracket was closed. */
  var closedImplicitly = false
    private set

  private var depth = 0

  private fun peek(offset: Int = 0) = tokens[minOf(pos + offset, tokens.lastIndex)]

  private fun next(): Token = tokens[pos].also { if (pos < tokens.lastIndex) pos++ }

  private fun at(t: T) = peek().t == t

  /** `name = expression`, or null when the line does not have that shape. */
  fun statement(): Pair<String, Expr>? {
    val head = peek()
    if (head.t != T.IDENT && head.t != T.COMP && head.t != T.STATE) return null
    if (peek(1).t != T.EQ) return null
    next(); next()
    val expr = expression() ?: return null
    return head.text to expr
  }

  fun expression(): Expr? {
    if (depth > MAX_DEPTH) throw TooDeep()
    depth++
    try { return ternary() } finally { depth-- }
  }

  private fun ternary(): Expr? {
    val cond = or() ?: return null
    if (!at(T.QUESTION)) return cond
    next()
    val a = ternary() ?: Expr.Lit(null)
    if (at(T.COLON)) next()
    val b = ternary() ?: Expr.Lit(null)
    return Expr.Ternary(cond, a, b)
  }

  private inline fun binary(sub: () -> Expr?, vararg ops: Pair<T, String>): Expr? {
    var left = sub() ?: return null
    while (true) {
      val op = ops.firstOrNull { it.first == peek().t } ?: return left
      next()
      val right = sub() ?: return left
      left = Expr.Binary(op.second, left, right)
    }
  }

  private fun or() = binary(::and, T.OR to "||")

  private fun and() = binary(::equality, T.AND to "&&")

  private fun equality() = binary(::comparison, T.EQEQ to "==", T.NEQ to "!=")

  private fun comparison() = binary(::additive, T.GT to ">", T.LT to "<", T.GTE to ">=", T.LTE to "<=")

  private fun additive() = binary(::multiplicative, T.PLUS to "+", T.MINUS to "-")

  private fun multiplicative() = binary(::unary, T.STAR to "*", T.SLASH to "/", T.PERCENT to "%")

  private fun unary(): Expr? {
    if (at(T.NOT)) { next(); return Expr.Unary("!", unary() ?: Expr.Lit(null)) }
    if (at(T.MINUS)) { next(); return Expr.Unary("-", unary() ?: Expr.Lit(null)) }
    return postfix()
  }

  private fun postfix(): Expr? {
    var e = primary() ?: return null
    while (true) {
      if (at(T.DOT)) {
        val after = peek(1)
        val field = when (after.t) {
          T.IDENT, T.COMP -> after.text
          T.STATE -> after.text.removePrefix("$")
          T.STR -> after.value as String
          T.NUM -> after.text
          T.TRUE -> "true"
          T.FALSE -> "false"
          T.NULL -> "null"
          else -> return e
        }
        next(); next()
        e = Expr.Member(e, field)
      } else if (at(T.LBRACK)) {
        next()
        openedBrackets++
        val index = expression() ?: Expr.Lit(null)
        closeBracket(T.RBRACK)
        e = Expr.Index(e, index)
      } else return e
    }
  }

  private fun primary(): Expr? {
    val t = peek()
    return when (t.t) {
      T.STR -> { next(); Expr.Lit(t.value) }
      T.NUM -> { next(); Expr.Lit(t.value) }
      T.TRUE -> { next(); Expr.Lit(true) }
      T.FALSE -> { next(); Expr.Lit(false) }
      T.NULL -> { next(); Expr.Lit(null) }
      T.IDENT -> { next(); Expr.Ref(t.text) }
      T.COMP -> {
        next()
        if (at(T.LPAREN)) { next(); openedBrackets++; Expr.Call(t.text, arguments(T.RPAREN)) } else Expr.Ref(t.text)
      }
      T.FUNC -> {
        next()
        if (at(T.LPAREN)) { next(); openedBrackets++; Expr.Func(t.text, arguments(T.RPAREN)) } else Expr.Lit(null)
      }
      T.STATE -> {
        next()
        if (at(T.EQ)) { next(); Expr.Assign(t.text, ternary() ?: Expr.Lit(null)) } else Expr.State(t.text)
      }
      T.LBRACK -> { next(); openedBrackets++; Expr.Arr(arguments(T.RBRACK)) }
      T.LBRACE -> { next(); openedBrackets++; objectBody() }
      T.LPAREN -> {
        next()
        openedBrackets++
        val inner = expression() ?: Expr.Lit(null)
        closeBracket(T.RPAREN)
        inner
      }
      else -> null
    }
  }

  /** Arguments or array elements: expressions with optional commas, up to the closing bracket. */
  private fun arguments(close: T): List<Expr> {
    val items = ArrayList<Expr>()
    while (true) {
      val t = peek().t
      when {
        t == close -> { next(); openedBrackets--; return items }
        t == T.EOF -> { closedImplicitly = true; openedBrackets--; return items }
        t == T.COMMA -> next()
        t == T.RPAREN || t == T.RBRACK || t == T.RBRACE -> next() // a closer that does not match is skipped
        else -> {
          val before = pos
          val e = expression()
          if (e != null) items += e
          if (pos == before) next() // never stand still on a token that starts nothing
        }
      }
    }
  }

  private fun objectBody(): Expr {
    val entries = ArrayList<Pair<String, Expr>>()
    while (true) {
      val t = peek()
      when (t.t) {
        T.RBRACE -> { next(); openedBrackets--; return Expr.Obj(entries) }
        T.EOF -> { closedImplicitly = true; openedBrackets--; return Expr.Obj(entries) }
        T.COMMA, T.RPAREN, T.RBRACK -> next()
        else -> {
          val key = keyOf(t)
          next()
          if (at(T.COLON)) {
            next()
            val v = expression() ?: Expr.Lit(null)
            entries += key to v
          }
        }
      }
    }
  }

  private fun keyOf(t: Token): String =
    when (t.t) {
      T.IDENT, T.COMP -> t.text
      T.STATE -> t.text.removePrefix("$")
      T.STR -> t.value as String
      T.NUM -> Js.numberToString(t.value as Double)
      else -> "?"
    }

  private fun closeBracket(close: T) {
    while (at(T.RPAREN) || at(T.RBRACK) || at(T.RBRACE)) {
      if (at(close)) { next(); openedBrackets--; return }
      next()
    }
    if (at(T.EOF)) { closedImplicitly = true; openedBrackets-- }
  }
}

/** Reads statement text into a [Statement], or null when the text is not a statement. */
internal object StatementParser {
  /** Never throws: a statement nested too deeply to read is skipped like any line that is not a statement. */
  fun parse(text: String): Statement? =
    try {
      val lexed = Lexer.lex(text)
      val parser = ExprParser(lexed.tokens)
      val (id, expr) = parser.statement() ?: return null
      Statement(id, expr, text, closedImplicitly = lexed.unterminatedString || parser.closedImplicitly)
    } catch (e: TooDeep) {
      null
    } catch (e: StackOverflowError) {
      null
    }
}
