package dev.medra.app.settings

import android.os.Build
import dev.medra.app.data.Backend

/**
 * Where the assistant runs and which agent answers. The backend lives on brainserver, reached inside the Tailscale
 * network over HTTPS, so the phone talks to it from anywhere the Tailscale app is connected. A real phone uses only that
 * one, so its conversations and apps live in one place. The emulator tries the computer first (10.0.2.2), where the
 * development backend runs, and the tailnet after. `LOCAL_ADB` (`adb reverse tcp:8000 tcp:8000`) stays for a debug run.
 */
data class AssistantSettings(
  val urls: List<String> = if (runsOnEmulator()) listOf(LOCAL_EMULATOR, TAILNET) else listOf(TAILNET),
  val agent: String = "general",
) {
  /** The address to call now. It may probe the network, so only from a background thread. */
  fun baseUrl(): String = Backend.pick(urls)
}

const val TAILNET = "https://brainserver.tail4e1627.ts.net:8444"
const val LOCAL_EMULATOR = "http://10.0.2.2:8000"
const val LOCAL_ADB = "http://localhost:8000"

private fun runsOnEmulator(): Boolean = Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator") || Build.MODEL.contains("sdk_gphone") || Build.MODEL.contains("Emulator")
