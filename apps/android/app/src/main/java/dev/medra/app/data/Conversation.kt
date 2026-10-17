package dev.medra.app.data

/** The icon of what an agent does, shown inside its circle. */
enum class AgentIcon { Sparkles, CalendarClock, Plane, GraduationCap }

data class Conversation(
  val title: String,
  val text: String,
  val agent: String,
  val icon: AgentIcon,
  val time: String,
  val unread: Int = 0,
)

interface ConversationsRepository {
  val conversations: List<Conversation>
}

/** Sample conversations, the same as the web demo. There is no agent behind them yet. */
class SampleConversations : ConversationsRepository {
  override val conversations =
    listOf(
      Conversation("Training and a haircut", "Films, gloves, a place to eat", "Medra", AgentIcon.Sparkles, "12:14"),
      Conversation("Exam week", "Moved two blocks", "Planner", AgentIcon.CalendarClock, "09:40", unread = 2),
      Conversation("Reading notes", "Writing 12 questions…", "Quizzer", AgentIcon.GraduationCap, "now"),
      Conversation("Trip to Porto", "Three flight options", "Travel", AgentIcon.Plane, "Mon"),
    )
}
