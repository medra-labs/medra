package dev.medra.app.data

/** A reply as the person sees it: words, then perhaps a screen, then words. */
data class ReplyParts(val before: String, val code: String?, val after: String)

/**
 * Splits the text of a reply at its fenced block (language.md, section 1.2). Text outside the fence is plain chat
 * text and the inside is the screen. It works on a text that is still arriving: an unfinished fence line shows
 * nothing yet, and an unfinished block runs to the end.
 */
object ReplySplit {
  private val fence = Regex("(?m)^```[^\\n]*(\\n|$)")

  // One or two backticks at the start of the last line may be the start of a fence that has not finished arriving.
  private val halfFence = Regex("(?m)^`{1,2}\\z")

  private fun words(s: String) = s.replace(halfFence, "").trim()

  fun of(text: String): ReplyParts {
    val open = fence.find(text) ?: return ReplyParts(words(text), null, "")
    val before = text.substring(0, open.range.first).trim()
    val body = text.substring(open.range.last + 1)
    val close = fence.find(body)
    return if (close == null) ReplyParts(before, body, "") else ReplyParts(before, body.substring(0, close.range.first), words(body.substring(close.range.last + 1)))
  }
}
