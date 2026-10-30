package dev.medra.app.ui.actions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.settings.BarButton
import dev.medra.app.settings.BarSettings
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide

/**
 * Every screen that can draw a back arrow at its top, and whether it is shown under Medra's bottom bar. Each one draws its
 * arrow through [TopBack], so the rule in [drawsTopBack] is the only place that decides.
 */
enum class TopBackScreen(val underBar: Boolean) {
  Settings(true),
  Advanced(true),
  Models(true),
  Profile(true),
  Notifications(true),
  Offers(true),
  Learning(true),
  Memory(true),
  Skills(true),
  SkillPage(true),
  Connections(true),
  HomeAssistant(true),
  Routines(true),
  RoutineIdeas(true),
  WakeLog(true),
  MedraList(true),
  WhatsNew(true),
  Chat(true),
  Page(true),
  Credits(true),
  Privacy(true),
  Autonomy(true),
  PhoneControl(true),
}

/**
 * Medra's bottom bar as the screens under it see it, or null where there is none (a screen drawn on its own, as in a test):
 * the navigation that draws the bar provides it.
 */
val LocalBottomBar = staticCompositionLocalOf<BarSettings?> { null }

/**
 * Whether [screen] draws a back arrow at its top (docs/DECISIONS.md, "One 'Ajustes' and one back"): not when it is shown
 * under a bottom bar that has Atrás, since two backs on one screen say the same twice. With no bar, a bar that is off or
 * one without Atrás, the arrow is the way back and stays. The bar hiding while the keyboard is up does not count: the
 * keyboard goes with the system's back first, and an arrow that came and went with it would move the header.
 */
fun drawsTopBack(screen: TopBackScreen, bar: BarSettings?): Boolean =
  !(screen.underBar && bar != null && bar.enabled && BarButton.Back in bar.buttons)

/**
 * A screen's back arrow at its top, when [drawsTopBack] says it has one. Without it, [gap] keeps a little room where it
 * was, so a title under it is not pressed against the top.
 */
@Composable
fun TopBack(screen: TopBackScreen, onBack: () -> Unit, modifier: Modifier = Modifier, gap: Dp = 8.dp) {
  if (!drawsTopBack(screen, LocalBottomBar.current)) {
    Spacer(Modifier.size(gap))
    return
  }
  val back = stringResource(R.string.back)
  Box(modifier.size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }.testTag("top-back"), contentAlignment = Alignment.Center) {
    lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurface) }
  }
}
