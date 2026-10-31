package dev.medra.app

import androidx.navigation3.runtime.NavKey
import java.util.UUID
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

@Serializable data object Home : NavKey

@Serializable data object Scenarios : NavKey

@Serializable data class Player(val id: String, val step: Int = -1, val chrome: Boolean = true) : NavKey

@Serializable data class Preview(val sample: String) : NavKey

/**
 * A conversation with the assistant: a saved one by its id, or a new one. A new one can open with a message already sent
 * ([say]), about a screen the assistant prepared on its own ([about], such as the day card) that the model has not seen.
 *
 * Each opening is its own entry: [opening] is new every time a key is made, and kept when the back stack is saved. Without
 * it two new conversations are the same key, so the second one got the first one's view model and saved state, and what
 * the person typed went into the old thread.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Chat(
  val id: String? = null,
  val agent: String? = null,
  val say: String? = null,
  val about: String? = null,
  /** What came before, said and answered outside a conversation (a glance at a selection), which the conversation goes on from. */
  val priorAsk: String? = null,
  val priorAnswer: String? = null,
  @EncodeDefault val opening: String = UUID.randomUUID().toString(),
  /** A new conversation that keeps nothing (docs/DECISIONS.md, "Incognito conversations"). */
  val incognito: Boolean = false,
) : NavKey

@Serializable data object Conversations : NavKey

/**
 * A page opened by tapping something that carries `@Open` (docs/DECISIONS.md, "Tapping opens a page"): over [conversation],
 * from its answer [turn] and from the page [parent] when it was tapped inside one. [page] is set when it is opened again by
 * its id (the line "Abriste" under the answer); otherwise [title], [what] and [context] (JSON text) say what it asks for.
 */
@Serializable
data class GeneratedPage(
  val conversation: String,
  val turn: Int,
  val title: String,
  val what: String = "",
  val context: String? = null,
  val parent: String? = null,
  val agent: String = "general",
  val page: String? = null,
) : NavKey

@Serializable data object Agents : NavKey

/** An agent's routines: what wakes it with nobody talking to it, made and changed here. */
/** An agent's routines; [focus] is one of them to bring into view, such as the one a line of "Mientras no estabas" names. */
@Serializable data class Routines(val agent: String, val focus: String? = null) : NavKey

/** Every item of one kind of the Medra page ([dev.medra.app.ui.home.PageKind.key]) that has no screen of its own: every routine of every agent. */
@Serializable data class MedraList(val kind: String) : NavKey

/** "Ideas de rutinas": templates that fill a draft routine, what works now first. */
@Serializable data object RoutineIdeas : NavKey

/** The log of every wake, of one agent or (null) all of them. */
@Serializable data class WakeLog(val agent: String? = null) : NavKey

/** The connections (connectors): outside services whose tools agents use. From an agent's card, [agent] puts its own first; from a card in a conversation, [add] opens the panel to add that catalog entry; from an agent's list of MCP servers, [open] opens that server's card. */
@Serializable data class Connections(val agent: String? = null, val add: String? = null, val open: String? = null) : NavKey

/** What Medra knows about the person: the notes by group; with [agent], only the notes that agent used. */
@Serializable data class Memory(val agent: String? = null) : NavKey

/** Ajustes → Habilidades: every skill the agents can have. */
@Serializable data object Skills : NavKey

/** One skill to read and edit, or a new one when [name] is null. */
@Serializable data class SkillPage(val name: String? = null) : NavKey

/** One note of what Medra knows, opened at [line] when the chat's "Remembered" card opened it. */
@Serializable data class MemoryNotePage(val name: String, val line: Int? = null) : NavKey

/** Ajustes: every setting in one screen, grouped, with a search (docs/DECISIONS.md, "Personalization and one settings screen with everything"). */
@Serializable data object MedraSettings : NavKey

/** Personalization: the person's profile, how Medra talks to them, read by every agent. */
@Serializable data object Profile : NavKey

/** Funciones opcionales: every optional feature of the person's server, with its switches and what it sends outside. */
@Serializable data object FeatureSettings : NavKey
@Serializable data object PhoneControlPage : NavKey

/** Autonomia: who may change each kind of Medra pieces. */
@Serializable data object AutonomyPage : NavKey
@Serializable data object HomeAssistantSettings : NavKey

/** Avanzado: every setting of the person's server; [focus] opens one, found from the Ajustes search. */
@Serializable data class AdvancedSettings(val focus: String? = null) : NavKey

/** Everything that can notify the person, each with a switch: app reminders, routines and agents. */
@Serializable data object NotificationSources : NavKey

/** Añadir a Medra: everything Medra offers to add, each with what it does and what it needs (`GET /offers`). */
@Serializable data object Offers : NavKey

/** "Lo que sé de ti": what Medra learned from the signals the person allowed, each fact correctable and forgettable. */
@Serializable data object WhatIKnow : NavKey

/** Which model each role uses, chosen from the server's models. */
@Serializable data object Models : NavKey

/** Connect with the person's own Medra server: pair, connect again, or forget it. [url] and [code] come from a pairing QR. */
@Serializable data class Connect(val url: String? = null, val code: String? = null) : NavKey

/** What a new version brings: before the update, from the line at the top; after it, once, with the notes it kept ([installed]). */
@Serializable data class WhatsNewPage(val installed: dev.medra.app.data.WhatsNew? = null) : NavKey

/** The welcome: what Medra is, the person's server, and three things to try. It opens by itself the first time, and from Acerca de. */
@Serializable data object Welcome : NavKey

/** Acerca de → Créditos: the libraries, icons, fonts and photos, with their licences. */
@Serializable data object Credits : NavKey

/** Acerca de → Privacidad: what stays on the phone, what goes to the server and to the model's provider. */
@Serializable data object Privacy : NavKey

/** The Despertador's alarms (ui/alarms), from medra://alarms; [open] is one alarm to show. */
@Serializable data class Alarms(val open: String? = null) : NavKey
