package dev.openui.lang

/**
 * Reads OpenUI Lang a chunk at a time (language.md, section 4). Every partial text gives a valid page, and at the
 * end of the stream the result equals a batch parse of the whole text.
 */
class OpenUiParser(val library: Library) {
  private val buffer = StringBuilder()
  private var ended = false

  /** Adds a chunk. After [end], a chunk starts a new stream. */
  fun push(chunk: String) {
    if (ended) { buffer.setLength(0); ended = false }
    buffer.append(chunk)
  }

  /** The host's signal that the last chunk has arrived: the pending tail becomes complete. */
  fun end() { ended = true }

  val isEnded: Boolean get() = ended

  /** The program as it stands now. */
  fun program(): Program = parse(buffer.toString(), ended, library)

  /** Convenience for a whole text: push it, end the stream and read it. */
  companion object {
    fun parse(text: String, library: Library): Program = parse(text, true, library)

    internal fun parse(raw: String, final: Boolean, library: Library): Program {
      val prepared = Source.prepare(raw)
      val segments = Splitter.split(prepared)
      val statements = ArrayList<Statement>()
      var incomplete = false
      segments.forEachIndexed { i, seg ->
        val s = StatementParser.parse(seg.text) ?: return@forEachIndexed
        val pending = !seg.completed && i == segments.lastIndex
        if (pending && s.closedImplicitly) {
          incomplete = true
          // A pending statement that needed closing never replaces a completed one, until the stream ends.
          if (!final && statements.any { it.id == s.id }) return@forEachIndexed
        }
        statements += s
      }
      return Program(statements, library, incomplete, hasText = prepared.isNotBlank())
    }
  }
}

/** Evaluates a program against a runtime. [final] is true once the stream has ended. */
fun Program.render(runtime: Runtime = Runtime(), final: Boolean = true): Rendered = Interpreter(this, runtime, final).render()

fun Program.summary(runtime: Runtime = Runtime(), final: Boolean = true): Summary = Summary(this, runtime, Interpreter(this, runtime, final))
