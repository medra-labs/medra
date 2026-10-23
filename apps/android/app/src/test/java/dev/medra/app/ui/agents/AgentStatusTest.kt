package dev.medra.app.ui.agents

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.medra.app.data.Agent
import dev.medra.app.settings.AvatarSettings
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.render.lucideRes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An agent's state on its card is one icon (docs/DECISIONS.md, "Agent cards"): every state the list can say has its icon in
 * Medra's Lucide set, one state wins when several are true, and the avatar takes the same state.
 */
@RunWith(AndroidJUnit4::class)
class AgentStatusTest {
  private val agent = Agent("planner", "Planner", "calendar-clock", "Organiza tu semana")

  /** Every state, with an agent the list would say it of, and the state its avatar takes. */
  private val table = listOf(
    Triple(agent.copy(working = true), AgentStatus.Working, AvatarState.Working),
    Triple(agent.copy(working = true, waiting = true), AgentStatus.Waiting, AvatarState.Waiting),
    Triple(agent.copy(failed = true), AgentStatus.Failed, AvatarState.Blocked),
    Triple(agent.copy(paused = true, working = true, waiting = true, failed = true), AgentStatus.Paused, AvatarSettings().pausedAs),
    Triple(agent, AgentStatus.Idle, AvatarState.Idle),
  )

  @Test
  fun theTableCoversEveryStateAndEachAgentHasTheStateItSays() {
    assertEquals(AgentStatus.entries.toSet(), table.map { it.second }.toSet())
    table.forEach { (a, status, avatar) ->
      assertEquals(a.toString(), status, agentStatus(a))
      assertEquals(a.toString(), avatar, avatarState(a))
    }
    // Working again after a failure shows working, not the failure.
    assertEquals(AgentStatus.Working, agentStatus(agent.copy(working = true, failed = true)))
  }

  @Test
  fun everyStateHasAnIconThatShipsInTheApp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val icons = AgentsSettings().statusIcons
    assertEquals(AgentStatus.entries.toSet(), icons.keys)
    icons.forEach { (status, icon) -> assertNotEquals("$status: $icon", 0, lucideRes(context, icon)) }
    // Each state looks different from the others.
    assertEquals(icons.size, icons.values.toSet().size)
    // The gear and the muted bell too.
    assertNotEquals(0, lucideRes(context, "settings"))
    assertNotEquals(0, lucideRes(context, "bell-off"))
    assertNotEquals(0, lucideRes(context, "hat-glasses"))
    assertNotEquals(0, lucideRes(context, "user-minus"))
  }
}
