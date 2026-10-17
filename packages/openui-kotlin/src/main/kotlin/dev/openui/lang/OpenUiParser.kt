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
      // Nothing has arrived yet: no statements, no errors, and the page is not complete.
      if (prepared.isEmpty()) return Program(emptyList(), library, true, hasText = false)
      if (final) {
        // The stream is over: the whole text is closed and read at once, so streaming equals parsing.
        val closed = Splitter.autoClose(prepared)
        return Program(read(closed.text), library, closed.wasIncomplete, hasText = true)
      }
      // Still streaming: completed statements are read as they are, and the pending tail is closed on its own.
      val cut = Splitter.scanCompleted(prepared)
      val statements = LinkedHashMap<String, Statement>()
      read(prepared.substring(0, cut).trim()).forEach { statements[it.id] = it }
      val tail = prepared.substring(cut).trim()
      var incomplete = false
      if (tail.isNotEmpty()) {
        val closed = Splitter.autoClose(tail)
        incomplete = closed.wasIncomplete
        for (s in read(closed.text)) {
          // A pending statement that needed closing never replaces a completed one.
          if (statements.containsKey(s.id) && closed.wasIncomplete) continue
          statements[s.id] = s
        }
      }
      return Program(statements.values.toList(), library, incomplete, hasText = true)
    }

    /** Reads text that is already closed into statements. A statement nested too deeply to read is skipped. */
    internal fun read(text: String): List<Statement> {
      val out = LinkedHashMap<String, Statement>()
      for (raw in Splitter.split(text)) {
        val expr = try { ExprParser(raw.tokens).parse() } catch (e: TooDeep) { continue } catch (e: StackOverflowError) { continue }
        out[raw.id] = Statement(raw.id, expr, raw.text) // a later definition wins, in the place of the first
      }
      return out.values.toList()
    }
  }
}

/** Evaluates a program against a runtime. [final] is true once the stream has ended. */
fun Program.render(runtime: Runtime = Runtime(), final: Boolean = true): Rendered = Interpreter(this, runtime, final).render()

fun Program.summary(runtime: Runtime = Runtime(), final: Boolean = true): Summary = Summary(this, runtime, Interpreter(this, runtime, final))
