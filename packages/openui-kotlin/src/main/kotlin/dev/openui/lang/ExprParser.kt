package dev.openui.lang

private const val PREC_TERNARY = 1
private const val PREC_OR = 2
private const val PREC_AND = 3
private const val PREC_EQ = 4
private const val PREC_CMP = 5
private const val PREC_ADD = 6
private const val PREC_MUL = 7
private const val PREC_UNARY = 8
private const val PREC_MEMBER = 9
private const val MAX_DEPTH = 400

internal class TooDeep : RuntimeException("nesting too deep")

/**
 * Reads the tokens of one statement's expression by precedence climbing, as the reference implementation does
 * (language.md, 1.5 and 1.6). A token that starts no expression is skipped and read as null, a closer that is not
 * there is not required, and tokens left after a complete expression are ignored. The statement text is closed
 * first, so brackets balance by the time it gets here.
 */
internal class ExprParser(private val tokens: List<Token>) {
  private var pos = 0
  private var depth = 0

  private fun cur(): Token = tokens.getOrElse(pos) { Token(T.EOF) }

  private fun adv(): Token = cur().also { pos++ }

  private fun eat(kind: T) { if (cur().t == kind) pos++ }

  private fun infixPrec(t: Token): Int =
    when (t.t) {
      T.QUESTION -> PREC_TERNARY
      T.OR -> PREC_OR
      T.AND -> PREC_AND
      T.EQEQ, T.NEQ -> PREC_EQ
      T.GT, T.LT, T.GTE, T.LTE -> PREC_CMP
      T.PLUS, T.MINUS -> PREC_ADD
      T.STAR, T.SLASH, T.PERCENT -> PREC_MUL
      T.DOT, T.LBRACK -> PREC_MEMBER
      else -> 0
    }

  fun parse(): Expr = expr(0)

  private fun expr(minPrec: Int): Expr {
    if (++depth > MAX_DEPTH) throw TooDeep()
    try {
      var left = prefix()
      while (infixPrec(cur()) > minPrec) left = infix(left)
      return left
    } finally {
      depth--
    }
  }

  private fun prefix(): Expr {
    val tok = cur()
    when (tok.t) {
      T.STR, T.NUM -> { adv(); return Expr.Lit(tok.value) }
      T.TRUE -> { adv(); return Expr.Lit(true) }
      T.FALSE -> { adv(); return Expr.Lit(false) }
      T.NULL -> { adv(); return Expr.Lit(null) }
      T.LBRACK -> return array()
      T.LBRACE -> return obj()
      T.STATE -> {
        adv()
        if (cur().t == T.EQ) {
          adv()
          return Expr.Assign(tok.text, expr(0))
        }
        return Expr.State(tok.text)
      }
      T.COMP -> {
        // Built-ins need the `@`. Only `Action` is written without it.
        if (tokens.getOrNull(pos + 1)?.t == T.LPAREN && (!Builtins.isBuiltin(tok.text) && !Builtins.isStep(tok.text) || tok.text == "Action")) {
          adv(); adv()
          return Expr.Call(tok.text, arguments())
        }
        adv()
        return Expr.Ref(tok.text)
      }
      T.FUNC -> {
        if (tokens.getOrNull(pos + 1)?.t == T.LPAREN) {
          adv(); adv()
          return Expr.Func(tok.text, arguments())
        }
        adv()
        return Expr.Ref(tok.text)
      }
      T.IDENT -> { adv(); return Expr.Ref(tok.text) }
      T.NOT -> { adv(); return Expr.Unary("!", expr(PREC_UNARY)) }
      T.MINUS -> { adv(); return Expr.Unary("-", expr(PREC_UNARY)) }
      T.LPAREN -> {
        adv()
        val inner = expr(0)
        eat(T.RPAREN)
        return inner
      }
      else -> { adv(); return Expr.Lit(null) } // a token that starts no expression is skipped
    }
  }

  private fun infix(left: Expr): Expr {
    val tok = cur()
    fun bin(op: String, prec: Int): Expr { adv(); return Expr.Binary(op, left, expr(prec)) }
    return when (tok.t) {
      T.PLUS -> bin("+", PREC_ADD)
      T.MINUS -> bin("-", PREC_ADD)
      T.STAR -> bin("*", PREC_MUL)
      T.SLASH -> bin("/", PREC_MUL)
      T.PERCENT -> bin("%", PREC_MUL)
      T.EQEQ -> bin("==", PREC_EQ)
      T.NEQ -> bin("!=", PREC_EQ)
      T.GT -> bin(">", PREC_CMP)
      T.LT -> bin("<", PREC_CMP)
      T.GTE -> bin(">=", PREC_CMP)
      T.LTE -> bin("<=", PREC_CMP)
      T.AND -> bin("&&", PREC_AND)
      T.OR -> bin("||", PREC_OR)
      T.QUESTION -> {
        adv()
        val then = expr(0)
        eat(T.COLON)
        val otherwise = expr(0)
        Expr.Ternary(left, then, otherwise)
      }
      T.DOT -> {
        adv()
        val f = cur()
        val field = when (f.t) {
          T.IDENT, T.COMP -> { adv(); f.text }
          T.STR -> { adv(); f.value as String }
          T.NUM -> { adv(); Js.numberToString(f.value as Double) }
          T.STATE -> { adv(); f.text.removePrefix("$") }
          else -> { adv(); "?" }
        }
        Expr.Member(left, field)
      }
      T.LBRACK -> {
        adv()
        val index = expr(0)
        eat(T.RBRACK)
        Expr.Index(left, index)
      }
      else -> left
    }
  }

  private fun arguments(): List<Expr> {
    val args = ArrayList<Expr>()
    while (cur().t != T.RPAREN && cur().t != T.EOF) {
      args += expr(0)
      if (cur().t == T.COMMA) adv()
    }
    eat(T.RPAREN)
    return args
  }

  private fun array(): Expr {
    adv()
    val els = ArrayList<Expr>()
    while (cur().t != T.RBRACK && cur().t != T.EOF) {
      els += expr(0)
      if (cur().t == T.COMMA) adv()
    }
    eat(T.RBRACK)
    return Expr.Arr(els)
  }

  private fun obj(): Expr {
    adv()
    val entries = ArrayList<Pair<String, Expr>>()
    while (cur().t != T.RBRACE && cur().t != T.EOF) {
      val k = cur()
      val key = when (k.t) {
        T.IDENT, T.COMP -> { adv(); k.text }
        T.STR -> { adv(); k.value as String }
        T.NUM -> { adv(); Js.numberToString(k.value as Double) }
        T.STATE -> { adv(); k.text.removePrefix("$") }
        else -> { adv(); "?" }
      }
      eat(T.COLON)
      entries += key to expr(0)
      if (cur().t == T.COMMA) adv()
    }
    eat(T.RBRACE)
    return Expr.Obj(entries)
  }
}
