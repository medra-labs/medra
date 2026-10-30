package dev.medra.app.ui.home

import androidx.navigation3.runtime.NavKey
import dev.medra.app.Agents
import dev.medra.app.Chat
import dev.medra.app.Conversations
import dev.medra.app.MedraList
import dev.medra.app.Routines
import dev.medra.app.data.Agent
import dev.medra.app.data.Conversation
import dev.medra.app.data.MedraApp
import dev.medra.app.data.Routine
import dev.medra.app.data.shownTitle
import dev.medra.app.settings.MedraPageSettings
import dev.medra.app.ui.settings.matchesQuery

/** The kinds of thing the Medra page lists, each a section of its own. */
enum class PageKind(val key: String) {
  Conversations("conversations"),
  Agents("agents"),
  Routines("routines"),
  Apps("apps");

  companion object {
    fun of(key: String?): PageKind? = entries.firstOrNull { it.key == key }
  }
}

/** What the page knows, as read: null is not read yet. */
data class MedraPageData(
  val conversations: List<Conversation>? = null,
  val agents: List<Agent>? = null,
  val routines: List<Routine>? = null,
  val apps: List<MedraApp> = emptyList(),
)

/** One thing on the page: a conversation, an agent, a routine or one of Medra's apps. */
sealed interface PageItem {
  val id: String

  data class Talk(val conversation: Conversation) : PageItem { override val id get() = conversation.id }

  data class Helper(val agent: Agent) : PageItem { override val id get() = agent.id }

  data class Wake(val routine: Routine, val agentName: String = "") : PageItem { override val id get() = routine.agent + "/" + routine.id }

  data class Made(val app: MedraApp) : PageItem { override val id get() = app.id }
}

/** A section of the page: what it shows of [kind], and how many of it there are in all (or match the search). */
data class PageSection(val kind: PageKind, val items: List<PageItem>, val total: Int)

/** Every item of [kind] the page knows, in the order it lists them; null while that kind has not been read. */
internal fun itemsOf(kind: PageKind, data: MedraPageData): List<PageItem>? = when (kind) {
  // Newest first.
  PageKind.Conversations -> data.conversations?.sortedByDescending { it.updated }?.map { PageItem.Talk(it) }
  // The person's own agents, as the server orders them; the ones they could hire are in Agents & apps.
  PageKind.Agents -> data.agents?.filter { it.hired }?.map { PageItem.Helper(it) }
  // The one that wakes soonest first; a paused one, with no next time, after the others.
  PageKind.Routines -> data.routines?.let { all ->
    val names = data.agents.orEmpty().associate { it.id to it.name }
    all.sortedWith(compareBy<Routine> { it.next == null }.thenBy { it.next.orEmpty() }).map { PageItem.Wake(it, names[it.agent].orEmpty()) }
  }
  PageKind.Apps -> data.apps.map { PageItem.Made(it) }
}

/** Whether [item] answers [query]: every word of it is somewhere in its name or what it is about, ignoring case and accents. */
internal fun itemMatches(item: PageItem, query: String, titleWords: Int): Boolean = when (item) {
  is PageItem.Talk -> matchesQuery(query, item.conversation.shownTitle(titleWords)) || dev.medra.app.ui.chat.matches(item.conversation, query)
  is PageItem.Helper -> matchesQuery(query, item.agent.name, item.agent.role)
  is PageItem.Wake -> matchesQuery(query, item.routine.name, item.agentName)
  is PageItem.Made -> matchesQuery(query, item.app.name, item.app.templateName)
}

/**
 * The page's rows, in [MedraPageSettings.order]. With no [query] each shows its first few ([MedraPageSettings.rows]); with
 * one, what matches it, up to [MedraPageSettings.searchRows] each. A kind with nothing to show (not read yet, none, or
 * nothing matching) has no row, except a kind in [MedraPageSettings.keepEmpty] outside a search once it is read, so
 * Conversations keeps its "Nueva" at the end.
 */
fun medraPageSections(data: MedraPageData, query: String, settings: MedraPageSettings, titleWords: Int = 6, kinds: List<PageKind> = settings.order): List<PageSection> {
  val searching = query.isNotBlank()
  return kinds.mapNotNull { kind ->
    val all = itemsOf(kind, data) ?: return@mapNotNull null
    val found = if (searching) all.filter { itemMatches(it, query, titleWords) } else all
    val cap = if (searching) settings.searchRows else settings.rows[kind] ?: settings.searchRows
    val kept = !searching && kind in settings.keepEmpty
    found.takeIf { it.isNotEmpty() || kept }?.let { PageSection(kind, it.take(cap.coerceAtLeast(0)), it.size) }
  }
}

/**
 * Whether a row's header offers "Ver más": always outside a search, since it opens the full screen of the kind; while
 * searching, only when more match than the row shows.
 */
fun seesMore(section: PageSection, searching: Boolean): Boolean = !searching || section.total > section.items.size

/** Whether a row ends in "Nueva" (a new conversation): Conversations outside a search. */
fun endsInNew(kind: PageKind, searching: Boolean): Boolean = kind == PageKind.Conversations && !searching

/**
 * How much of the dock is in sight while the Medra page is [pageShown] open (0 to 1): it fades as the page comes in, with the
 * finger and on the page's own curve, and is back whole on the home. With [MedraPageSettings.hideDock] off it stays.
 */
fun dockShownBeside(pageShown: Float, settings: MedraPageSettings): Float = if (settings.hideDock) 1f - pageShown.coerceIn(0f, 1f) else 1f

/** What the drawer's search adds under the apps it found: conversations and agents by name, a few of each, only while searching. */
fun drawerFinds(data: MedraPageData, query: String, settings: MedraPageSettings, titleWords: Int = 6): List<PageSection> =
  if (query.isBlank()) emptyList()
  else medraPageSections(data, query, settings.copy(searchRows = settings.drawerRows), titleWords, settings.drawerKinds)

/** Where something on the page goes when it is tapped: one of Medra's screens, or an app in its own task. */
sealed interface PageTarget {
  data class Go(val key: NavKey) : PageTarget

  data class App(val id: String) : PageTarget
}

/**
 * The one rule for a tap on an item, for every kind: a conversation opens, an agent starts a new conversation with it (as its
 * widget does), a routine opens its agent's routines on it, an app opens.
 */
fun targetOf(item: PageItem): PageTarget = when (item) {
  is PageItem.Talk -> PageTarget.Go(Chat(item.conversation.id, agent = item.conversation.agentId))
  is PageItem.Helper -> PageTarget.Go(Chat(agent = item.agent.id))
  is PageItem.Wake -> PageTarget.Go(Routines(item.routine.agent, focus = item.routine.id))
  is PageItem.Made -> PageTarget.App(item.app.id)
}

/**
 * "Ver más" of a group: the full screen of its kind, where every one of them is listed. Conversations and agents have their
 * own screens, and Medra's apps are listed in Agents & apps. Routines live by agent, and Agents & apps lists none of them,
 * so theirs is the list of every routine of every agent ([MedraList]), each opening among its agent's routines.
 */
fun seeAllOf(kind: PageKind): NavKey = when (kind) {
  PageKind.Conversations -> Conversations
  PageKind.Agents, PageKind.Apps -> Agents
  PageKind.Routines -> MedraList(kind.key)
}

/**
 * The full list of [kind] ([MedraList]): every item the page knows, in the page's order, under the name of what it belongs
 * to when there are several of those (a routine's agent), so a long list reads by agent. Null while it has not been read.
 */
fun medraListGroups(kind: PageKind, data: MedraPageData): List<Pair<String?, List<PageItem>>>? {
  val items = itemsOf(kind, data) ?: return null
  val groups = items.groupBy { (it as? PageItem.Wake)?.let { w -> w.agentName.ifBlank { w.routine.agent } } }
  return if (groups.size <= 1) listOf(null to items) else groups.toList()
}

/** Whether the page is there: the person's own choice when they made one, the setting's default otherwise. */
fun medraPageOn(look: HomeLook, settings: MedraPageSettings): Boolean = look.medraPage ?: settings.on

/**
 * Where "Ver todo" of a widget (`medra.open({kind: "medra", section})`) goes: the page, when it is there (null), or else the
 * full screen of the widget's [section], so the way in never leads nowhere.
 */
fun medraPageOpen(section: PageKind?, pageOn: Boolean): NavKey? =
  if (pageOn) null else seeAllOf(section ?: PageKind.Conversations)

/**
 * Whether the page dots start with the Medra page's hollow dot: only while the page is there to swipe to. Zoomed out to
 * edit, the Medra page is not among the cards, so its dot is not either (docs/DESIGN.md, the Medra page).
 */
fun medraDotShown(pageOn: Boolean, editing: Boolean): Boolean = pageOn && !editing
