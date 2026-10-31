package dev.medra.app.settings

import android.os.Build
import dev.medra.app.BuildConfig

/**
 * How the app reaches the person's Medra server. Each person runs their own server (docs/SELF-HOSTING.md) and the phone
 * pairs with it, so a real phone has no address built in: it comes from pairing, with the device's token. A debug build
 * may start from [defaultAddress]: the gradle property `medraBackend`, or on the emulator the development backend on
 * the computer. The defaults are values, not code paths.
 */
data class ConnectionSettings(
  /** The address used before any pairing, without a token. Null on a real phone. */
  val defaultAddress: String? = builtInAddress(),
  /** What the probe asks for. Any answer means the server is there; 401 means it no longer lets this device in. */
  val probePath: String = "/devices/me",
  val probeTimeoutMillis: Int = 4_000,
  /** How solid the page's tone is under the line when it floats over the home (0 to 1), so it reads over the widgets. */
  val lineOverHomeAlpha: Float = 0.94f,
  val connectTimeoutMillis: Int = 10_000,
  /** After the server could not be reached, the next try waits this long, then [retryFactor] times longer each time, up to [maxRetryMillis]. */
  val firstRetryMillis: Long = 2_000,
  val maxRetryMillis: Long = 60_000,
  val retryFactor: Double = 2.0,
  /** Addresses that only work inside a private network such as a tailnet: for them, a VPN that is off is the likely reason. */
  val privateHostSuffixes: List<String> = listOf(".ts.net"),
  val privateRanges: List<String> = listOf("100.64.0.0/10"),
  /** The app the "Open Tailscale" action opens, or its store page when it is not installed. */
  val tailscalePackage: String = "com.tailscale.ipn",
  val pairPath: String = "/pair",
)

/** The development backend on the computer, as the emulator sees it. */
const val DEV_EMULATOR_ADDRESS = "http://10.0.2.2:8000"

fun builtInAddress(): String? =
  BuildConfig.MEDRA_BACKEND.ifBlank { null } ?: if (BuildConfig.DEBUG && runsOnEmulator()) DEV_EMULATOR_ADDRESS else null

fun runsOnEmulator(): Boolean {
  val print = Build.FINGERPRINT.orEmpty()
  val model = Build.MODEL.orEmpty()
  return print.startsWith("generic") || print.contains("emulator") || model.contains("sdk_gphone") || model.contains("Emulator")
}
