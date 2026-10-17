package dev.medra.app

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import dev.medra.app.ui.agents.AgentsScreen
import dev.medra.app.ui.chat.ChatScreen
import dev.medra.app.ui.chat.ConversationsScreen
import dev.medra.app.ui.demo.OpenUiPreview
import dev.medra.app.ui.demo.ScenarioListScreen
import dev.medra.app.ui.demo.ScenarioPlayer
import dev.medra.app.ui.home.HomeScreen

@Composable
fun MainNavigation(open: androidx.navigation3.runtime.NavKey? = null) {
  val backStack = rememberNavBackStack(Home)

  // A scenario and step, or an OpenUI sample, can be opened from outside, for checking a screen quickly:
  // adb shell am start -n dev.medra.app/.MainActivity --es scenario rain --ei step 1
  // adb shell am start -n dev.medra.app/.MainActivity --es openui morning
  androidx.compose.runtime.LaunchedEffect(open) { if (open != null) backStack.add(open) }

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Home> { HomeScreen(onAsk = { backStack.add(Chat()) }, onConversations = { backStack.add(Conversations) }, onAgents = { backStack.add(Agents) }, onScenarios = { backStack.add(Scenarios) }, modifier = Modifier.safeDrawingPadding()) }
        entry<Agents> { AgentsScreen(onTalk = { backStack.add(Chat(agent = it)) }, modifier = Modifier.safeDrawingPadding()) }
        entry<Scenarios> { ScenarioListScreen(onOpen = { backStack.add(Player(it)) }, modifier = Modifier.safeDrawingPadding()) }
        // The window already resizes for the keyboard, so only the system bars are left out here.
        entry<Conversations> { ConversationsScreen(onOpen = { backStack.add(Chat(it)) }, onNew = { backStack.add(Chat()) }, modifier = Modifier.systemBarsPadding()) }
        // One mechanism for the insets, as the Android edge-to-edge guide asks: safeDrawing already holds the keyboard, so nothing
        // else (imePadding) is added below it, or the composer would sit too high.
        entry<Chat> { key -> ChatScreen(key.id, key.agent, onExit = { backStack.removeLastOrNull() }, modifier = Modifier.safeDrawingPadding()) }
        entry<Preview> { key -> OpenUiPreview(key.sample, onExit = { backStack.removeLastOrNull() }, modifier = Modifier.safeDrawingPadding()) }
        entry<Player> { key -> ScenarioPlayer(key.id, key.step, key.chrome, onExit = { backStack.removeLastOrNull() }, modifier = Modifier.safeDrawingPadding()) }
      },
  )
}
