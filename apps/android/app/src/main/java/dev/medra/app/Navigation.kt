package dev.medra.app

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import dev.medra.app.data.SampleThreads
import dev.medra.app.ui.chat.ChatScreen
import dev.medra.app.ui.conversations.ConversationsScreen
import dev.medra.app.ui.demo.ScenarioListScreen
import dev.medra.app.ui.demo.ScenarioPlayer
import dev.medra.app.ui.home.HomeScreen

@Composable
fun MainNavigation(open: Player? = null) {
  val backStack = rememberNavBackStack(Home)

  // A scenario and step can be opened from outside, for checking a screen quickly:
  // adb shell am start -n dev.medra.app/.MainActivity --es scenario rain --ei step 1
  androidx.compose.runtime.LaunchedEffect(open) { if (open != null) backStack.add(open) }

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Home> { HomeScreen(onAsk = { backStack.add(Conversations) }, onScenarios = { backStack.add(Scenarios) }, modifier = Modifier.safeDrawingPadding()) }
        entry<Conversations> {
          ConversationsScreen(
            onOpen = { if (SampleThreads.has(it.title)) backStack.add(Chat(it.title)) },
            modifier = Modifier.safeDrawingPadding(),
          )
        }
        entry<Scenarios> { ScenarioListScreen(onOpen = { backStack.add(Player(it)) }, modifier = Modifier.safeDrawingPadding()) }
        entry<Player> { key -> ScenarioPlayer(key.id, key.step, onExit = { backStack.removeLastOrNull() }, modifier = Modifier.safeDrawingPadding()) }
        entry<Chat> { key -> ChatScreen(key.title, onBack = { backStack.removeLastOrNull() }, modifier = Modifier.safeDrawingPadding()) }
      },
  )
}
