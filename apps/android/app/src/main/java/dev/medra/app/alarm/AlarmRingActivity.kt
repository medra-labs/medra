package dev.medra.app.alarm

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.theme.MedraTheme
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** The ring over the lock screen: the time, why it rings, Parar and Posponer. It closes when the ring ends. */
class AlarmRingActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    if (Build.VERSION.SDK_INT >= 27) {
      setShowWhenLocked(true)
      setTurnScreenOn(true)
    } else {
      @Suppress("DEPRECATION")
      window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
    }
    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    setContent {
      MedraTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
          val night by AlarmRing.ringing.collectAsState()
          val seen = remember { booleanArrayOf(false) }
          LaunchedEffect(night) {
            if (night != null) seen[0] = true
            if (night == null && seen[0]) finish()
          }
          AlarmRingScreen(
            onStop = { AlarmRing.stop(this@AlarmRingActivity); finish() },
            onSnooze = { AlarmRing.snooze(this@AlarmRingActivity); finish() },
            words = night?.let { AlarmRing.words(this@AlarmRingActivity, it) },
          )
        }
      }
    }
  }
}

@Composable
fun AlarmRingScreen(onStop: () -> Unit, onSnooze: () -> Unit, now: LocalTime = LocalTime.now(), words: Pair<String, String>? = null) {
  Column(
    Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 48.dp).testTag("alarm-ring"),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(now.format(DateTimeFormatter.ofPattern("HH:mm")), style = MaterialTheme.typography.displayLarge)
    Text(words?.first ?: stringResource(R.string.alarm_ring_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    Text(words?.second ?: stringResource(R.string.alarm_ring_text), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    MedraButton(onClick = onStop, modifier = Modifier.fillMaxWidth().padding(top = 24.dp).testTag("alarm-stop"), label = stringResource(R.string.alarm_stop), size = ButtonSize.Lg)
    MedraButton(onClick = onSnooze, modifier = Modifier.fillMaxWidth().testTag("alarm-snooze"), label = stringResource(R.string.alarm_snooze, AlarmFallback.settings.snoozeMinutes), variant = ButtonVariant.Tonal, size = ButtonSize.Lg)
  }
}
