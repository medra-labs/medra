package dev.medra.app.settings

import android.os.Build

/**
 * Where the assistant runs and which agent answers. The emulator reaches the computer that hosts the backend at
 * 10.0.2.2. A real phone reaches it through `adb reverse tcp:8000 tcp:8000`, which makes `localhost` the computer.
 */
data class AssistantSettings(
  val baseUrl: String = if (runsOnEmulator()) "http://10.0.2.2:8000" else "http://localhost:8000",
  val agent: String = "general",
)

private fun runsOnEmulator(): Boolean = Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator") || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Emulator")
