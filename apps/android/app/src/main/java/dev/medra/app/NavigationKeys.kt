package dev.medra.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Home : NavKey

@Serializable data object Scenarios : NavKey

@Serializable data class Player(val id: String, val step: Int = -1, val chrome: Boolean = true) : NavKey

@Serializable data class Preview(val sample: String) : NavKey

/**
 * A conversation with the assistant: a saved one by its id, or a new one. A new one can open with a message already sent
 * ([say]), about a screen the assistant prepared on its own ([about], such as the day card) that the model has not seen.
 */
@Serializable data class Chat(val id: String? = null, val agent: String? = null, val say: String? = null, val about: String? = null) : NavKey

@Serializable data object Conversations : NavKey

@Serializable data object Agents : NavKey

/** An agent's routines: what wakes it with nobody talking to it, made and changed here. */
@Serializable data class Routines(val agent: String) : NavKey

/** The log of every wake, of one agent or (null) all of them. */
@Serializable data class WakeLog(val agent: String? = null) : NavKey

/** The connections (connectors): outside services whose tools agents use. From an agent's card, [agent] puts its own first. */
@Serializable data class Connections(val agent: String? = null) : NavKey

/** Medra's own settings and about page: the server, the home's look, the scenarios walk-through and the version. */
@Serializable data object MedraSettings : NavKey

/** Connect with the person's own Medra server: pair, connect again, or forget it. [url] and [code] come from a pairing QR. */
@Serializable data class Connect(val url: String? = null, val code: String? = null) : NavKey

/** What a new version brings: before the update, from the line at the top; after it, once, with the notes it kept ([installed]). */
@Serializable data class WhatsNewPage(val installed: dev.medra.app.data.WhatsNew? = null) : NavKey
