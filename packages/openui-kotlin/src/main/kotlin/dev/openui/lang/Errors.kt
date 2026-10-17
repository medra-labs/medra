package dev.openui.lang

/**
 * An error in the shape of language.md, section 8.3. [severity] is "warning" for an error the page renders
 * through, and null for the others.
 */
data class OpenUiError(
  val source: String,
  val code: String,
  val statementId: String? = null,
  val component: String? = null,
  val path: String? = null,
  val message: String = "",
  val hint: String? = null,
  val severity: String? = null,
  val toolName: String? = null,
)
