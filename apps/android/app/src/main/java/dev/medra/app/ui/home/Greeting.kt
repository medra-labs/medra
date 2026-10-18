package dev.medra.app.ui.home

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import dev.medra.app.R
import dev.medra.app.ui.components.TextMorph
import java.time.LocalDateTime
import kotlinx.coroutines.delay

/** The greeting that opens the home screen, by the hour of the day. */
@StringRes
fun greetingFor(hour: Int): Int =
  when (hour) {
    in 5..11 -> R.string.good_morning
    in 12..19 -> R.string.good_afternoon
    else -> R.string.good_evening
  }

/** How long until the hour changes, which is when the greeting may. A moment is added so the clock has certainly passed it. */
internal fun millisToNextHour(now: LocalDateTime): Long {
  val next = now.truncatedTo(java.time.temporal.ChronoUnit.HOURS).plusHours(1)
  return java.time.Duration.between(now, next).toMillis() + 500
}

/**
 * The greeting, which turns into the next one when the hour moves on while the home is open ("Good morning" into "Good
 * afternoon"): it is a value the person follows, so it morphs rather than being replaced.
 */
@Composable
fun Greeting(modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.headlineMedium, now: () -> LocalDateTime = LocalDateTime::now) {
  var hour by remember { mutableIntStateOf(now().hour) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(millisToNextHour(now()))
      hour = now().hour
    }
  }
  TextMorph(stringResource(greetingFor(hour)), style, modifier)
}
