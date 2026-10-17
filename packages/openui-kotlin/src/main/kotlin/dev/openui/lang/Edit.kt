package dev.openui.lang

/**
 * Incremental editing (language.md, section 7): the model answers with a patch of changed statements and the host
 * merges it into the current program by name, once the patch has finished streaming.
 */
object Editing {
  /**
   * A patch statement whose name exists replaces the original and a new name is appended. `name = null` at the top
   * level of a patch deletes the statement, state declarations included. Afterwards, statements `root` cannot reach
   * are removed, unless there is no `root`. The merged text is the statements one per line group.
   */
  fun merge(current: String, patch: String, library: Library? = null): String {
    val merged = LinkedHashMap<String, Statement>()
    for (s in statements(current)) merged[s.id] = s
    for (s in statements(patch)) {
      val deleting = s.expr is Expr.Lit && s.expr.value == null
      if (deleting) merged.remove(s.id) else merged[s.id] = s
    }
    var kept = merged.values.toList()
    if (merged.containsKey("root")) {
      // Reachability is the same as for orphans: a statement a query or mutation uses is never removed.
      val orphans = Program(kept, library ?: Library(kotlinx.serialization.json.JsonObject(emptyMap())), false).orphans
      kept = kept.filter { it.id !in orphans }
    }
    return kept.joinToString("\n") { it.text.trim() }
  }

  private fun statements(text: String): List<Statement> =
    Splitter.split(Source.prepare(text)).mapNotNull { StatementParser.parse(it.text) }
}
