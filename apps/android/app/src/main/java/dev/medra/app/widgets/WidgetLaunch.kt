package dev.medra.app.widgets

import java.net.URI
import java.net.URLDecoder

/** Where a widget's tap (a `medra://` link) asks Medra to go. */
sealed interface WidgetLaunch {
  data object Chat : WidgetLaunch

  /** One conversation by its id (medra://chat/<id>), as the chat over an app's own task opens it full screen. */
  data class Conversation(val id: String) : WidgetLaunch

  data object Today : WidgetLaunch

  data class App(val id: String) : WidgetLaunch

  /** Medra's own places, for Medra's bar inside an app's own task: All apps, Conversations, Agents & apps. */
  data object Drawer : WidgetLaunch

  data object Conversations : WidgetLaunch

  data object Agents : WidgetLaunch

  /** Ajustes, for the Settings button of Medra's bar inside an app's own task (medra://settings). */
  data object Settings : WidgetLaunch

  /** Open apps, for the first button of Medra's bar inside an app's own task (medra://open-apps). */
  data object OpenApps : WidgetLaunch

  /** Medra's field with the microphone, for holding Home inside an app's own task (medra://talk). */
  data object Talk : WidgetLaunch

  /** Connections, where the page after a connector's sign-in sends the phone back (medra://connections). */
  data object Connections : WidgetLaunch

  /** The Despertador's alarms (medra://alarms). */
  data object Alarms : WidgetLaunch

  /** The server's pairing QR, read by the phone's camera: the pairing screen opens filled in. */
  data class Pair(val invite: dev.medra.app.data.PairInvite) : WidgetLaunch
}

/** One arrival of a link: the same link twice is two arrivals, so a second tap on the widget still opens it. */
data class LaunchRequest(val launch: WidgetLaunch, val nonce: Long)

const val LINK_SCHEME = "medra"

/** An app id as the backend makes them: short, letters, digits, dashes and underscores. Anything else from an intent is ignored. */
fun validAppId(id: String): Boolean = id.length in 1..80 && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }

/** Reads a `medra://` link. Anything that is not one of these, or an app id that is not one, is nothing. */
fun parseLaunch(link: String?): WidgetLaunch? {
  val uri = runCatching { URI(link ?: return null) }.getOrNull() ?: return null
  if (uri.scheme != LINK_SCHEME) return null
  return when (uri.host) {
    "chat" -> uri.rawPath?.trim('/')?.takeIf { it.isNotEmpty() }?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
      ?.let { id -> if (validAppId(id)) WidgetLaunch.Conversation(id) else null } ?: WidgetLaunch.Chat
    "today" -> WidgetLaunch.Today
    "drawer" -> WidgetLaunch.Drawer
    "conversations" -> WidgetLaunch.Conversations
    "agents" -> WidgetLaunch.Agents
    "settings" -> WidgetLaunch.Settings
    "connections" -> WidgetLaunch.Connections
    "open-apps" -> WidgetLaunch.OpenApps
    "talk" -> WidgetLaunch.Talk
    "alarms" -> WidgetLaunch.Alarms
    "pair" -> dev.medra.app.data.Pairing.invite(link)?.let { WidgetLaunch.Pair(it) }
    "app" -> uri.rawPath?.trim('/')?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }?.takeIf(::validAppId)?.let { WidgetLaunch.App(it) }
    else -> null
  }
}
