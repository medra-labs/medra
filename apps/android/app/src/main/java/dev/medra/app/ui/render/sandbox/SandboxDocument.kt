package dev.medra.app.ui.render.sandbox

import java.net.URI
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * How a free-form part becomes a page the WebView loads, and which requests it may make (docs/SANDBOX.md). Pure, so the
 * rules are tested on the JVM: the WebView only asks these functions.
 */
object SandboxDocument {
  const val NETWORK = "network:"

  /** What a part declares to read another app's data: "app:agua" reads Agua, never changes it. */
  const val APP = "app:"

  /** The end of a host's write grant: "network:ha.example:write" lets medra.send change something there, through the server. */
  const val WRITE = ":write"

  /** What a part declares to run one of the person's routines and read its runs: "routine:general/a1b2" (medra.routines). */
  const val ROUTINE = "routine:"

  /**
   * What a question about [tool] is about: a host to connect to, a host to send changes to, another app's data to read,
   * one of the person's routines to run, something the phone does with a small model of its own (`cap:ocr`,
   * phone/Capabilities.kt), or one of Medra's tools.
   */
  enum class Asked { Network, Send, AppData, Routine, Capability, Tool }

  /** The one rule for every kind of question a part's tool raises, so each is asked in its own words. */
  fun asked(tool: String): Asked = when {
    tool.startsWith(NETWORK) && tool.endsWith(WRITE) -> Asked.Send
    tool.startsWith(NETWORK) -> Asked.Network
    tool.startsWith(ROUTINE) && tool.length > ROUTINE.length -> Asked.Routine
    tool.startsWith(APP) && tool.length > APP.length -> Asked.AppData
    dev.medra.app.phone.Capability.ofKey(tool) != null -> Asked.Capability
    else -> Asked.Tool
  }

  /** The app a question about reading another app's data names: "app:agua" is agua. */
  fun appOf(tool: String): String? = tool.takeIf { asked(it) == Asked.AppData }?.removePrefix(APP)

  /**
   * The address the page is loaded at. `.invalid` never resolves, so nothing can be fetched from it, and every request to
   * it is refused anyway; it only gives the page an https origin of its own, shared with nothing else.
   */
  const val ORIGIN = "https://sandbox.medra.invalid/"

  /** What a part counts as reacting to a tap: what takes input, and anything that says it handles a click. */
  const val REACTS = "a[href],button,input,select,textarea,label,summary,[onclick],[role=button],[role=link],[data-tap],[tabindex]"

  /**
   * A script that answers whether the part reacts to a tap at ([x], [y]) in CSS pixels: true when what is there, or
   * something round it, is one of [REACTS]. A widget opens its app on a tap the part does not take.
   */
  fun reactsAt(x: Float, y: Float): String =
    "(function(){var e=document.elementFromPoint($x,$y);return !!(e&&e.closest('${REACTS}'));})()"

  /**
   * The https hosts a part declares among its tools to reach from the page: "network:api.open-meteo.com" is
   * api.open-meteo.com. A host it only sends changes to ("network:<host>:write") is reached through the server, never
   * from the page, so it is not one of them.
   */
  fun hostsOf(tools: List<String>?): List<String> = tools.orEmpty().filter { asked(it) == Asked.Network }.map { it.removePrefix(NETWORK).lowercase() }.distinct()

  /**
   * The page: the shared shell (packages/contract/sandbox/shell.html) with Medra's stylesheet, the bridge and the part.
   * The Content-Security-Policy lists exactly the [granted] hosts for connections and images, so a host the person did not
   * allow is blocked by the page itself as well as by [allows].
   */
  fun wrap(shell: String, css: String, bridge: String, fragment: String, dark: Boolean, reduced: Boolean, lang: String, granted: List<String>, hue: AppHue? = null, lookCss: String = ""): String {
    val hosts = granted.filter(::isHost).joinToString("") { " https://$it" }
    val connect = if (hosts.isEmpty()) "'none'" else hosts.trim()
    return shell
      .replace("{{theme}}", if (dark) "dark" else "light")
      .replace("{{motion}}", if (reduced) "reduced" else "full")
      .replace("{{lang}}", lang.filter { it.isLetterOrDigit() || it == '-' }.take(16))
      .replace("{{hosts}}", hosts)
      .replace("{{connect}}", connect)
      .replace("{{css}}", css + hueCss(hue, dark) + lookCss)
      .replace("{{bridge}}", bridge)
      .replace("{{fragment}}", fragment)
  }

  private val HEX = Regex("^#[0-9a-fA-F]{6}$")

  /**
   * The app's own colour as the part's `--data`, after Medra's stylesheet so it wins (docs/DESIGN.md, Color). Only a
   * plain #rrggbb is taken; anything else leaves the stylesheet's hue.
   */
  fun hueCss(hue: AppHue?, dark: Boolean): String {
    val tone = (if (dark) hue?.dark else hue?.light)?.takeIf { HEX.matches(it) } ?: return ""
    return "\n:where(:root, :root[data-theme=\"dark\"]) { --data: $tone; }"
  }

  private val HOST = Regex("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$")

  fun isHost(host: String): Boolean = HOST.matches(host)

  /**
   * Whether the WebView may make a request: only https, on the default port, to a host the person granted. Everything
   * else (the page's own origin, http, file, content, data the page did not inline, another host) is refused.
   */
  fun allows(url: String, granted: Collection<String>, mainFrame: Boolean = false): Boolean {
    // The page itself: the WebView loads the document it was given as a data: address in the main frame. Navigating the
    // main frame anywhere else is stopped before it gets here.
    if (mainFrame && url.startsWith("data:text/html")) return true
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    if (uri.scheme != "https" || uri.rawUserInfo != null) return false
    if (uri.port != -1 && uri.port != 443) return false
    val host = uri.host?.lowercase() ?: return false
    return host in granted.map { it.lowercase() }
  }

  /** Navigation is never allowed: a part stays the page it is. */
  fun allowsNavigation(@Suppress("UNUSED_PARAMETER") url: String): Boolean = false
}

/** An app's own hue, light and dark, as `GET /apps/{id}` sends it in `color` (services/src/medra/apps/settle.py). */
data class AppHue(val light: String, val dark: String) {
  companion object {
    fun of(o: JsonObject?): AppHue? {
      o ?: return null
      fun t(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
      return AppHue(t("light") ?: return null, t("dark") ?: return null)
    }
  }
}
