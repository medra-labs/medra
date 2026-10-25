package dev.medra.app.ui.agents

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** An offered agent's "Lee …" and "Escribe en …" name each source in words, never by the server's key ("learning"). */
class AgentSourcesTest {
  private val services = File("../../services").takeIf { it.isDirectory } ?: File("../../../services")

  @Test fun every_source_a_shipped_agent_has_is_named_on_the_phone() {
    // The server's table from the first word of a tool to its source (`tool_sources`), as its settings write it.
    val line = File(services, "src/medra/settings.py").readLines().first { "\"notify\": \"notifications\"" in it }
    val table = Regex("\"([a-z_]+)\": \"([a-z_]*)\"").findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
    val tools = File(services, "agents").listFiles { f -> f.extension == "json" }.orEmpty().flatMap { file ->
      Regex("\"tools\"\\s*:\\s*\\[([^\\]]*)\\]").find(file.readText())?.groupValues?.get(1)
        ?.let { list -> Regex("\"([a-z_]+)\"").findAll(list).map { it.groupValues[1] }.toList() }.orEmpty()
    }
    assertTrue(tools.isNotEmpty())
    val sources = tools.map { it.substringBefore('_') }.map { table[it] ?: it }.filter { it.isNotEmpty() }.toSet()
    sources.forEach { assertTrue("the source $it has no words on the phone", sourceRes(it) != null) }
  }
}
