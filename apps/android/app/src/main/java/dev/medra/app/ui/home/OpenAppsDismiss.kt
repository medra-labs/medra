package dev.medra.app.ui.home

import android.content.Context
import dev.medra.app.data.Agent
import dev.medra.app.ui.agents.agentStatus

/**
 * What dismissing one card of Open apps does, as on a Samsung S21's recents: the thing really goes. One rule for every kind
 * ([removalOf]); the place that holds the tasks and the screens carries it out.
 */
sealed interface Removal {
  /** A Medra app: its own task is finished and removed from the system's recents. */
  data class MedraTask(val id: String) : Removal

  /** A conversation leaves the opened ones (and the screens behind, if it was one of them) until it is opened again. */
  data class Conversation(val id: String) : Removal

  /** An agent at work keeps working; only its card stays away, until the agent's state changes. */
  data class AgentCard(val id: String) : Removal

  /** A phone app's task is removed from the system's recents through Shizuku, and its card stays away until it is used again. */
  data class PhoneTask(val packageName: String) : Removal

  /** Without Shizuku a launcher cannot touch another app's task: its card stays away until it is used again. */
  data class PhoneCard(val packageName: String) : Removal
}

/** The one rule for what dismissing [card] does. [removeTasks] is whether the phone's own tasks can be removed now (Shizuku ready and allowed). */
fun removalOf(card: OpenCard, removeTasks: Boolean): Removal = when (card) {
  is OpenCard.MedraApp -> Removal.MedraTask(card.id)
  is OpenCard.Chat -> Removal.Conversation(card.conversation.id)
  is OpenCard.AgentAtWork -> Removal.AgentCard(card.agent.id)
  is OpenCard.Phone -> if (removeTasks) Removal.PhoneTask(card.app.packageName) else Removal.PhoneCard(card.app.packageName)
}

/**
 * What Open apps knows besides what it reads when it opens: the Medra apps whose task is open, the conversations opened in
 * this session (latest first), and what the person took away ([dismissed], a card's [OpenCard.dismissKey] and its mark).
 */
data class OpenState(
  val medraApps: List<String> = emptyList(),
  val opened: List<String> = emptyList(),
  val dismissed: Map<String, Long> = emptyMap(),
)

/**
 * Takes [cards] away at [now] and says what else has to happen outside (tasks to close, screens to drop). A phone app's mark
 * is the later of [now] and its last use, so it stays away until it is used after that, whatever the clocks say.
 */
fun OpenState.dismiss(cards: List<OpenCard>, now: Long, removeTasks: Boolean): Pair<OpenState, List<Removal>> {
  val removals = cards.map { removalOf(it, removeTasks) }
  val marks = cards.associate { card -> card.dismissKey to if (card is OpenCard.Phone) maxOf(now, card.usedAt) else now }
  val gone = removals.filterIsInstance<Removal.MedraTask>().map { it.id }.toSet()
  val chats = removals.filterIsInstance<Removal.Conversation>().map { it.id }.toSet()
  return copy(medraApps = medraApps - gone, opened = opened - chats, dismissed = dismissed + marks) to removals
}

/** The conversations open on screen now count as opened again: latest first, and back in Open apps if they were taken away. */
fun OpenState.openedChats(ids: List<String>): OpenState =
  copy(opened = (ids.reversed() + opened).distinct(), dismissed = dismissed - ids.map { "chat:$it" }.toSet())

/**
 * Follows what changed outside: an agent's card comes back once its state is not the one it was dismissed in, and a Medra
 * app's mark goes once its task is gone, so opening it again shows it. Unknown agents (null) leave the marks as they are.
 */
fun OpenState.following(agents: List<Agent>?, openMedraApps: List<String>? = null): OpenState {
  val statuses = agents?.associate { it.id to agentStatus(it).name }
  val kept = dismissed.filter { (key, _) ->
    when {
      key.startsWith("agent:") && statuses != null -> key.removePrefix("agent:").let { statuses[it.substringBeforeLast(':')] == it.substringAfterLast(':') }
      key.startsWith("app:") && openMedraApps != null -> key.removePrefix("app:") in openMedraApps
      else -> true
    }
  }
  return copy(medraApps = openMedraApps ?: medraApps, dismissed = kept)
}

/** Marks older than [hours] say nothing any more: nothing that old is shown. */
fun Map<String, Long>.recentMarks(now: Long, hours: Int): Map<String, Long> = filterValues { now - it <= hours * 3_600_000L }

/** Whether a card pushed up by [offset] and let go at [velocity] (both px, up is negative) leaves, or springs back. */
fun cardLeaves(offset: Float, velocity: Float, distance: Float, flingVelocity: Float): Boolean =
  -offset >= distance || (offset < 0f && -velocity >= flingVelocity)

/** The marks of what was taken away, kept on the phone so neither a refresh nor a restart brings a card back. */
object OpenAppsMemory {
  private const val PREFS = "medra-open-apps"
  private const val DISMISSED = "dismissed"

  fun load(context: Context, now: Long, hours: Int): Map<String, Long> =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(DISMISSED, emptySet()).orEmpty()
      .mapNotNull { line -> line.substringAfterLast('=').toLongOrNull()?.let { line.substringBeforeLast('=') to it } }
      .toMap().recentMarks(now, hours)

  fun save(context: Context, marks: Map<String, Long>) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(DISMISSED, marks.map { (k, v) -> "$k=$v" }.toSet()).apply()
}
