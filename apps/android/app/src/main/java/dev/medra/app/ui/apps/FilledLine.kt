package dev.medra.app.ui.apps

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.actions.StatusText
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** What the bottom of an app routines fill shows over its screen, besides what its own part draws. */
enum class FilledLine { None, Making, Notice, Retry, AskOutside }

/**
 * The one rule for that line, by what is happening: the question when a refresh by hand came outside every routine's window,
 * then the shimmer while it is written, then what came of the last refresh, then Reintentar when the latest run failed (the
 * part says that it failed; the phone only adds the button). Nothing otherwise.
 */
fun filledLine(state: AppPageState): FilledLine = when {
  state.detail?.live?.filled != true -> FilledLine.None
  state.outside != null -> FilledLine.AskOutside
  state.making -> FilledLine.Making
  state.notice != null -> FilledLine.Notice
  state.detail.live.failed -> FilledLine.Retry
  else -> FilledLine.None
}

/** When it is written next, in words: "a las 07:30", or "mañana a las 07:30" when [next] is another day. Null without one. */
fun nextTimeText(next: String?, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault(), at: (String) -> String, tomorrow: (String) -> String): String? {
  val time = next?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone) }.getOrNull() } ?: return null
  val hhmm = "%02d:%02d".format(time.hour, time.minute)
  return if (time.toLocalDate() == today) at(hhmm) else tomorrow(hhmm)
}

/**
 * The quiet line at the bottom of an app routines fill ([filledLine]): a refresh asked outside every routine's window asks
 * whether to write it about now or wait for its next time; a refresh at work shimmers; a failed run offers Reintentar.
 */
@Composable
fun FilledAppLine(state: AppPageState, onRefresh: (outside: Boolean) -> Unit, onWait: () -> Unit, modifier: Modifier = Modifier, onNoticeGone: (() -> Unit)? = null) {
  val colors = MaterialTheme.colorScheme
  val line = filledLine(state)
  // What came of a refresh is said for a moment and goes, so the line never stays over the screen.
  val noticeMillis = LocalAppsSettings.current.noticeMillis
  androidx.compose.runtime.LaunchedEffect(state.notice) { if (state.notice != null && onNoticeGone != null) { kotlinx.coroutines.delay(noticeMillis); onNoticeGone() } }
  AnimatedVisibility(line != FilledLine.None, modifier, enter = disclosureIn(), exit = disclosureOut()) {
    Column(
      Modifier.fillMaxWidth().padding(16.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 10.dp).testTag("filled-line"),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      when (line) {
        FilledLine.AskOutside -> {
          val at = stringResource(R.string.filled_next_at)
          val tomorrow = stringResource(R.string.filled_next_tomorrow)
          val next = nextTimeText(state.outside?.next, at = { at.format(it) }, tomorrow = { tomorrow.format(it) })
          Text(stringResource(R.string.filled_outside_title), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
          next?.let { Text(stringResource(R.string.filled_outside_next, it), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant) }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MedraButton({ onRefresh(true) }, label = stringResource(R.string.filled_write_now), size = ButtonSize.Sm)
            MedraButton(onWait, label = stringResource(R.string.filled_wait), variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
          }
        }
        FilledLine.Making -> StatusText(stringResource(R.string.filled_writing), working = true, style = MaterialTheme.typography.labelMedium)
        FilledLine.Notice -> state.notice?.let { StatusText(it.text, error = it.error, style = MaterialTheme.typography.labelMedium) }
        FilledLine.Retry -> MedraButton({ onRefresh(false) }, label = stringResource(R.string.filled_retry), icon = "rotate-ccw", variant = ButtonVariant.Tonal, size = ButtonSize.Sm)
        FilledLine.None -> Unit
      }
    }
  }
}
