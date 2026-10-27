package dev.medra.app.ui.chat

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.drawable.toBitmap
import dev.medra.app.R
import dev.medra.app.data.AskCard
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.CardAnswer
import dev.medra.app.phone.screen.SCREEN_STOPPED
import dev.medra.app.phone.screen.ScreenRuns
import dev.medra.app.phone.screen.isScreenStep
import dev.medra.app.phone.screen.namesRun
import dev.medra.app.phone.screen.screenPackage
import dev.medra.app.settings.ScreenDriverSettings
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import kotlinx.serialization.json.JsonObject

/** The steps an agent took on the phone screen in [turn], in order: the cards of its screen actions. */
internal fun screenSteps(turn: ChatTurn): List<Exchange> =
  turn.exchanges.filter { (it.card as? AskCard.Phone)?.action?.kind?.let(::isScreenStep) == true }

/** One step of a run on the screen as its block shows it: its few words, the picture after it, and how it went. */
data class ScreenStepView(val id: String, val line: String, val shot: String?, val failed: Boolean, val working: Boolean)

/** How a run on the screen ended, for its block's second line. */
sealed interface ScreenRunEnd {
  data object Working : ScreenRunEnd
  data object Finished : ScreenRunEnd
  /** The last step did not happen and nothing said why the run stopped. */
  data object Unfinished : ScreenRunEnd
  /** It stopped before its end: the person's Parar ([SCREEN_STOPPED]) or the server's own reason. */
  data class Stopped(val stop: AssistantEvent.ScreenStop) : ScreenRunEnd
}

/** A run on the screen as its block shows it: its steps, the app last in front, and how it ended. */
data class ScreenRunView(val steps: List<ScreenStepView>, val pkg: String?, val end: ScreenRunEnd)

/** The stops that name the app that came up, which the run may not use. */
private val APP_STOPS = setOf("not_granted", "never", "excluded")

/** The turn's run on the screen, or null when its agent did not use the screen. */
internal fun screenRunOf(turn: ChatTurn): ScreenRunView? {
  val exchanges = screenSteps(turn)
  if (exchanges.isEmpty()) return null
  val steps = exchanges.map { e ->
    val action = (e.card as AskCard.Phone).action
    val result = (e.answer as? CardAnswer.Phone)?.result
    ScreenStepView(e.id, action.line.ifBlank { action.title }, result?.shot, failed = (result != null && !result.done) || (result == null && !e.pending), working = e.pending && turn.working)
  }
  // The block is named by the app the run used: an app it was stopped at for not being its own is said in the end line instead.
  val stoppedAt = turn.screenStop?.takeIf { it.why in APP_STOPS }?.pkg
  val pkg = exchanges.asReversed().mapNotNull { e -> (e.answer as? CardAnswer.Phone)?.result?.screen?.let { screenPackage(JsonObject(mapOf("screen" to it))) } }
    .firstOrNull { it != stoppedAt && namesRun(it) } ?: turn.screenStop?.pkg?.takeIf { it != stoppedAt && namesRun(it) }
  val end = when {
    turn.screenStop != null -> ScreenRunEnd.Stopped(turn.screenStop)
    turn.working -> ScreenRunEnd.Working
    steps.last().failed -> ScreenRunEnd.Unfinished
    else -> ScreenRunEnd.Finished
  }
  return ScreenRunView(steps, pkg, end)
}

/** The steps the block shows: all of them when opened, else the latest [shown]. */
internal fun stepsShown(steps: List<ScreenStepView>, shown: Int, all: Boolean): List<ScreenStepView> =
  if (all) steps else steps.takeLast(shown.coerceAtLeast(1))

@Composable
private fun endWords(end: ScreenRunEnd, app: String): String? = endWordsOf(end, end.let { (it as? ScreenRunEnd.Stopped)?.stop?.pkg }?.let { ScreenRuns.appName(LocalContext.current, it) ?: it } ?: app)

@Composable
private fun endWordsOf(end: ScreenRunEnd, app: String): String? = when (end) {
  ScreenRunEnd.Working -> null
  ScreenRunEnd.Finished -> stringResource(R.string.screen_run_done)
  ScreenRunEnd.Unfinished -> stringResource(R.string.screen_run_unfinished)
  is ScreenRunEnd.Stopped -> when (end.stop.why) {
    SCREEN_STOPPED -> stringResource(R.string.screen_run_stopped)
    "checker" -> stringResource(R.string.screen_run_checker, end.stop.field?.let { "«$it»" } ?: "—")
    "not_granted" -> stringResource(R.string.screen_run_not_granted, app)
    "never" -> stringResource(R.string.screen_run_never, app)
    "excluded" -> stringResource(R.string.screen_run_excluded, app)
    "steps" -> stringResource(R.string.screen_run_steps)
    else -> stringResource(R.string.screen_run_other)
  }
}

/** A base64 JPEG as a picture, or null when it cannot be read. */
private fun picture(base64: String): ImageBitmap? = runCatching {
  val bytes = java.util.Base64.getDecoder().decode(base64)
  BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

/**
 * An agent's run on the phone screen, one block per turn: the app it used with how it went, then its steps one line each
 * with a small picture of the screen after the step when one came back, the latest few and "Ver todo" for the rest. A
 * picture opens larger on a tap.
 */
@Composable
internal fun ScreenRunBlock(run: ScreenRunView, modifier: Modifier = Modifier, settings: ScreenDriverSettings = ScreenDriverSettings()) {
  val colors = MaterialTheme.colorScheme
  val context = LocalContext.current
  val name = remember(run.pkg) { ScreenRuns.appName(context, run.pkg) } ?: run.pkg ?: stringResource(R.string.screen_run_phone)
  val icon = remember(run.pkg) { run.pkg?.let { runCatching { context.packageManager.getApplicationIcon(it).toBitmap(96, 96).asImageBitmap() }.getOrNull() } }
  var all by rememberSaveable(run.steps.firstOrNull()?.id) { mutableStateOf(false) }
  var opened by remember { mutableStateOf<ImageBitmap?>(null) }
  val shape = RoundedCornerShape(22.dp)
  val working = run.end == ScreenRunEnd.Working
  Column(
    modifier.fillMaxWidth().testTag("screen-run").clip(shape).background(colors.surfaceVariant.copy(alpha = 0.6f), shape).padding(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      if (icon != null) Image(icon, null, Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)))
      else Box(Modifier.size(40.dp).background(colors.surface, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
        lucide("smartphone")?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val said = endWords(run.end, name)
        if (working) StatusText(run.steps.last().line, working = true)
        else if (said != null) StatusText(said, error = run.end !is ScreenRunEnd.Finished && (run.end as? ScreenRunEnd.Stopped)?.stop?.why != SCREEN_STOPPED)
      }
    }
    val shown = stepsShown(run.steps, settings.runStepsShown, all)
    shown.forEach { step -> StepRow(step, settings) { opened = it } }
    if (run.steps.size > settings.runStepsShown) {
      Text(
        if (all) stringResource(R.string.screen_run_fewer) else stringResource(R.string.screen_run_all, run.steps.size),
        style = MaterialTheme.typography.labelMedium,
        color = colors.onSurfaceVariant,
        modifier = Modifier.heightIn(min = 40.dp).pressTone(RoundedCornerShape(10.dp), role = Role.Button) { all = !all }.padding(horizontal = 4.dp, vertical = 10.dp),
      )
    }
  }
  opened?.let { shot ->
    Dialog(onDismissRequest = { opened = null }) {
      Image(shot, null, Modifier.width(settings.shotOpenWidthDp.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp)) { opened = null }, contentScale = ContentScale.FillWidth)
    }
  }
}

@Composable
private fun StepRow(step: ScreenStepView, settings: ScreenDriverSettings, open: (ImageBitmap) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val shot = remember(step.shot) { step.shot?.let(::picture) }
  val described = stringResource(R.string.screen_run_shot, step.line)
  Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) {
      if (shot != null) {
        val w = settings.thumbWidthDp.dp
        Image(
          shot,
          described,
          Modifier.width(w).heightIn(max = w * 2.4f).clip(RoundedCornerShape(4.dp)).pressTone(RoundedCornerShape(4.dp), role = Role.Button) { open(shot) }.semantics { contentDescription = described },
          contentScale = ContentScale.FillWidth,
        )
      } else {
        Box(Modifier.size(6.dp).background(if (step.failed) colors.error else colors.outline, RoundedCornerShape(3.dp)))
      }
    }
    Text(
      step.line,
      style = MaterialTheme.typography.bodyMedium,
      color = if (step.failed) colors.error else colors.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
  }
}
