package dev.medra.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Home : NavKey

@Serializable data object Scenarios : NavKey

@Serializable data class Player(val id: String, val step: Int = -1, val chrome: Boolean = true) : NavKey

@Serializable data class Preview(val sample: String) : NavKey

/** A conversation with the assistant: a saved one by its id, or a new one. */
@Serializable data class Chat(val id: String? = null, val agent: String? = null) : NavKey

@Serializable data object Conversations : NavKey

@Serializable data object Agents : NavKey
