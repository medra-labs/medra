package dev.medra.app.settings

/** Where the assistant runs and which agent answers. On the emulator, 10.0.2.2 is the computer that hosts it. */
data class AssistantSettings(
  val baseUrl: String = "http://10.0.2.2:8000",
  val agent: String = "general",
)
