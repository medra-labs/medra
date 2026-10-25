package dev.medra.app.ui.agents

import dev.medra.app.data.Agent
import dev.medra.app.data.Offer

/** What the Agents screen offers to choose and how it looks. Every value is a default a person could change. */
data class AgentsSettings(
  /** The modes of autonomy the card offers, in order. The backend names them (`autonomy_modes`); one it does not know is refused. */
  val autonomyModes: List<String> = listOf("ask", "act"),
  /** How often the list is read again while the screen is in front and an agent works or waits, so its ring follows the work. */
  val pollMillis: Long = 1500,
  /** How often it is read again while the screen is in front and every agent rests, so one that starts working shows. */
  val restPollMillis: Long = 15_000,
  /** How often the log of wakes is read again while it is in front, so a run that ends, or starts to wait, shows how. */
  val wakeLogPollMillis: Long = 5_000,
  /** The icon a card shows for each state of its agent, from Medra's Lucide set. A state with no icon here shows none. */
  val statusIcons: Map<AgentStatus, String> = mapOf(
    AgentStatus.Working to "loader-circle",
    AgentStatus.Waiting to "hand",
    AgentStatus.Failed to "circle-alert",
    AgentStatus.Paused to "circle-pause",
    AgentStatus.Idle to "moon",
  ),
  /** Whether the working icon turns while the agent works. It stands still with less motion. */
  val statusSpins: Boolean = true,
  /** How long one turn of the working icon takes. */
  val statusSpinMillis: Int = 1400,
  /** The level in every other app an offer shows before it is hired: the server's default for a hire (hired_agent_apps). */
  val hireOthers: String = "none",
)

/**
 * What an agent is doing, as the list of agents says it, one state at a time: the card shows it as one icon, and the
 * avatar takes the same state ([avatarState]). Paused wins, since nothing of a paused agent runs; then a question that waits
 * for the person, since only they can move it on; then working; then a last run that failed; else it rests.
 */
enum class AgentStatus { Working, Waiting, Failed, Paused, Idle }

fun agentStatus(agent: Agent): AgentStatus = when {
  agent.paused -> AgentStatus.Paused
  agent.waiting -> AgentStatus.Waiting
  agent.working -> AgentStatus.Working
  agent.failed -> AgentStatus.Failed
  else -> AgentStatus.Idle
}

/**
 * How long the Agents screen waits before it reads the list again: soon while any agent works or waits for the person (its
 * ring and avatar follow the work), seldom while every one rests, is paused or failed.
 */
fun agentsPollMillis(agents: List<Agent>?, settings: AgentsSettings): Long =
  if (agents.orEmpty().any { agentStatus(it) == AgentStatus.Working || agentStatus(it) == AgentStatus.Waiting }) settings.pollMillis else settings.restPollMillis

enum class FactKind { Reads, Writes, Runs, Keeps, Term, Autonomy }

/** One small fact on a card: an icon and what it is. [key] says which words the screen finds for it. */
data class Fact(val kind: FactKind, val key: String, val icon: String)

/** The icon for what an agent reads. A source nobody drew an icon for is still shown, as a plain eye. */
fun sourceIcon(source: String): String =
  when (source) {
    "notes" -> "file-text"
    "weather" -> "cloud-sun"
    "web" -> "globe"
    else -> "eye"
  }

/** What an offer says of itself, in the order a person reads it: what it reads, what it writes, where it runs and what it keeps. */
fun offerFacts(offer: Offer): List<Fact> =
  offer.reads.map { Fact(FactKind.Reads, it, sourceIcon(it)) } +
    offer.writes.map { Fact(FactKind.Writes, it, "pencil") } +
    offer.runs.map { Fact(FactKind.Runs, it, if (it == "phone") "smartphone" else "monitor") } +
    Fact(FactKind.Keeps, offer.keeps, if (offer.keeps == "reaches_out") "globe" else "lock")

/** What a hired agent's card says of its terms: until when, and how much it does without asking. */
fun termFacts(agent: Agent): List<Fact> =
  if (agent.core || !agent.hired) emptyList()
  else listOfNotNull(
    Fact(FactKind.Term, if (agent.ends != null) "until" else "open", "clock"),
    agent.autonomy?.let { Fact(FactKind.Autonomy, it, if (it == "ask") "check" else "zap") },
  )

/** A choice of how long a hire lasts. [days] counts from today; null means it has no end. */
data class TermOption(val key: String, val days: Int?, val selected: Boolean)

/**
 * The terms a card offers. A hire with an end keeps it ("until 6 Nov", selected) or lets it run until the person stops it.
 * One with no end can start a term again for the server's default days.
 */
fun termOptions(agent: Agent): List<TermOption> =
  if (agent.ends != null) listOf(TermOption("until", null, true), TermOption("open", null, false))
  else listOfNotNull(
    TermOption("open", null, true),
    agent.defaultDays?.let { TermOption("days", it, false) },
  )

/** What choosing [option] sends: the term changes unless it is the one already there. */
fun termChange(option: TermOption): Boolean = !option.selected

/** The agents shown as offers: the ones that could be hired and that the person has not put away for now. */
fun offersOf(agents: List<Agent>?, dismissed: Set<String>): List<Agent> = agents.orEmpty().filter { !it.hired && it.id !in dismissed }
