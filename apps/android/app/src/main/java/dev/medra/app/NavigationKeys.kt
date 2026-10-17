package dev.medra.app

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Home : NavKey

@Serializable data object Conversations : NavKey

@Serializable data class Chat(val title: String) : NavKey

@Serializable data object Scenarios : NavKey

@Serializable data class Player(val id: String, val step: Int = -1) : NavKey
