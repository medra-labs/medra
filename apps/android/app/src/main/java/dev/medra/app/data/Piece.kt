package dev.medra.app.data

import androidx.annotation.DrawableRes

/** The pieces an answer is made of. Each one follows a piece in the shared contract (`packages/contract`). */
sealed interface Piece {
  data class Text(val text: String, val muted: Boolean = false) : Piece

  /** A photo, with an optional title and line over it. */
  data class Photo(@DrawableRes val image: Int, val title: String? = null, val sub: String? = null) : Piece

  /** Tall cards to slide through, each with a photo, a line and a mark over the photo. */
  data class Posters(val items: List<Poster>) : Piece
}

data class Poster(val title: String, val text: String, val mark: String, @DrawableRes val image: Int)

/** One turn of a conversation: what the person said, or what the agent answered with its pieces. */
sealed interface Turn {
  data class You(val text: String) : Turn

  data class Agent(val text: String, val pieces: List<Piece> = emptyList()) : Turn
}

data class ChatThread(val title: String, val agent: String, val role: String, val icon: AgentIcon, val turns: List<Turn>)
