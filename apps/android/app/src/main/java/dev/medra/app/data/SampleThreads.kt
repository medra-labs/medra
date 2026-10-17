package dev.medra.app.data

import dev.medra.app.R

/** Sample conversations to open, the same as the web demo. There is no agent behind them yet. */
object SampleThreads {
  private val films =
    ChatThread(
      title = "Training and a haircut",
      agent = "Medra",
      role = "General agent",
      icon = AgentIcon.Sparkles,
      turns =
        listOf(
          Turn.You("Find me something to watch tonight"),
          Turn.Agent(
            "Here are four that fit tonight.",
            listOf(
              Piece.Photo(R.drawable.cinema, title = "Four films for tonight", sub = "From what you rated high"),
              Piece.Posters(
                listOf(
                  Poster("Last Light", "2026 · Sci-fi", "★ 8.1", R.drawable.film0),
                  Poster("The Quiet Orbit", "2025 · Drama", "★ 7.6", R.drawable.film1),
                  Poster("Salt Road", "2026 · Thriller", "★ 7.9", R.drawable.film2),
                  Poster("Paper Tigers", "2024 · Comedy", "★ 7.2", R.drawable.film3),
                ),
              ),
            ),
          ),
        ),
    )

  private val all = listOf(films).associateBy { it.title }

  fun has(title: String) = title in all

  fun byTitle(title: String): ChatThread? = all[title]
}
