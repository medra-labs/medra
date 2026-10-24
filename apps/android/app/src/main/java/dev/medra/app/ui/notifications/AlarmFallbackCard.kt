package dev.medra.app.ui.notifications

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.medra.app.R
import dev.medra.app.alarm.AlarmFallback
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.MedraSwitch
import dev.medra.app.ui.render.Meta
import java.text.DateFormat
import java.util.Date

/**
 * The phone's alarm when the house does not wake the person (alarm/AlarmFallback.kt): its switch, the next time it would
 * ring, and what Android still has to allow (exact alarms, full screen), each with its system screen. Read again whenever
 * the screen comes back, so allowing something in the system's settings shows at once.
 */
@Composable
fun AlarmFallbackCard(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  var on by remember { mutableStateOf(AlarmFallback.isOn(context)) }
  var exact by remember { mutableStateOf(AlarmFallback.canExact(context)) }
  var full by remember { mutableStateOf(AlarmFallback.canFullScreen(context)) }
  var next by remember { mutableStateOf(AlarmFallback.kept(context)?.atMillis) }
  LifecycleResumeEffect(Unit) {
    exact = AlarmFallback.canExact(context)
    full = AlarmFallback.canFullScreen(context)
    next = AlarmFallback.kept(context)?.atMillis
    if (exact) AlarmFallback.rearmAll(context)
    onPauseOrDispose {}
  }
  val colors = MaterialTheme.colorScheme
  val title = stringResource(R.string.alarm_fallback_title)
  Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surfaceVariant).padding(16.dp).testTag("alarm-fallback"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium))
        Text(stringResource(R.string.alarm_fallback_hint), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
      MedraSwitch(on, { value ->
        on = value
        AlarmFallback.setOn(context, value)
        if (!value) next = null
      }, Modifier.testTag("alarm-fallback-switch").semantics { contentDescription = title })
    }
    if (!on) return@Column
    next?.takeIf { it > System.currentTimeMillis() }?.let {
      Meta(stringResource(R.string.alarm_fallback_next, DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))))
    }
    val exactScreen = AlarmFallback.exactSettings(context)
    if (!exact && exactScreen != null) {
      Meta(stringResource(R.string.alarm_fallback_exact))
      MedraButton(onClick = { runCatching { context.startActivity(exactScreen) } }, label = stringResource(R.string.alarm_fallback_exact_allow), size = ButtonSize.Sm, modifier = Modifier.testTag("alarm-fallback-exact"))
    }
    val fullScreen = AlarmFallback.fullScreenSettings(context)
    if (!full && fullScreen != null) {
      Meta(stringResource(R.string.alarm_fallback_full))
      MedraButton(onClick = { runCatching { context.startActivity(fullScreen) } }, label = stringResource(R.string.alarm_fallback_full_allow), size = ButtonSize.Sm, modifier = Modifier.testTag("alarm-fallback-full"))
    }
  }
}
