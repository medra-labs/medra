package dev.medra.app.gallery

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.medra.app.settings.AvatarState
import dev.medra.app.settings.MotionSettings
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.motion.LocalMotion

/**
 * Every agent of `assets/identity/agents-logo.html` at 112, 40, 28 and 20 dp on the page's own card colours, and Medra in
 * each state, to compare side by side with the page. `--ez dark true` for dark, `--ez still true` for no motion,
 * `--ei page 1` for the second four.
 */
class AvatarGalleryActivity : ComponentActivity() {
  private val agents = listOf("general", "planner", "study", "fitness", "money", "cooking", "travel", "reading")

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val dark = intent.getBooleanExtra("dark", false)
    val still = intent.getBooleanExtra("still", false)
    val page = intent.getIntExtra("page", 0)
    val bg = if (dark) Color(0xFF0F0F16) else Color(0xFFF3F3F7)
    val card = if (dark) Color(0xFF1A1A24) else Color.White
    setContent {
      CompositionLocalProvider(LocalMotion provides MotionSettings().reducedIf(still)) {
        Column(Modifier.fillMaxSize().background(bg).safeDrawingPadding().padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          agents.drop(page * 4).take(4).forEach { id ->
            Row(Modifier.background(card, RoundedCornerShape(16.dp)).padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              listOf(112, 40, 28, 20).forEach { AgentAvatar(id, null, AvatarState.Idle, it.dp) }
            }
          }
          Row(Modifier.background(card, RoundedCornerShape(16.dp)).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AvatarState.entries.forEach { AgentAvatar("general", "sparkles", it, 40.dp) }
          }
        }
      }
    }
  }
}
