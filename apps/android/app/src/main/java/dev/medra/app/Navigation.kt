package dev.medra.app

import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import dev.medra.app.ui.conversations.ConversationsScreen
import dev.medra.app.ui.home.HomeScreen

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(Home)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Home> { HomeScreen(onAsk = { backStack.add(Conversations) }, modifier = Modifier.safeDrawingPadding()) }
        entry<Conversations> { ConversationsScreen(Modifier.safeDrawingPadding()) }
      },
  )
}
