package dev.openui.lang

/** The custom functions a host supplies by name. Each gets its arguments keyed by the names of the library's `params`. */
typealias FunctionImpl = (Map<String, Any?>) -> Any?

/** What a tool call gives back, or why it failed. */
sealed interface ToolResult {
  data class Ok(val value: Any?) : ToolResult

  data class Failed(val code: String, val message: String) : ToolResult
}

/** The tools a host supplies, case-sensitive by name. A missing tool fails the call with `tool-not-found`. */
fun interface Tools {
  fun call(name: String, args: Map<String, Any?>): ToolResult?
}

class MutationState(val status: String = "idle", val data: Any? = null, val error: String? = null) {
  fun toValue(): Map<String, Any?> = linkedMapOf("status" to status, "data" to data, "error" to error)
}

/** What changes while a program is on screen: the state store, query results and mutation states. */
class Runtime(val functions: Map<String, FunctionImpl> = emptyMap(), var tools: Tools? = null) {
  /** The flat map from `$name` to value, scoped to one rendered program. */
  val state: MutableMap<String, Any?> = LinkedHashMap()

  /** The latest result of each query statement, by statement id. */
  val queryResults: MutableMap<String, Any?> = HashMap()

  val mutations: MutableMap<String, MutationState> = HashMap()
}
