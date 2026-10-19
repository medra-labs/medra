package dev.medra.app.settings

/** Which agent answers a new conversation, and how long an answer may take. Where the server is lives in [ConnectionSettings]. */
data class AssistantSettings(
  val agent: String = "general",
  /** How long the chat waits for the next line of an answer before it gives up. */
  val chatReadTimeoutMillis: Int = 120_000,
)
