package dev.medra.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AskCard
import dev.medra.app.data.CardAnswer
import dev.medra.app.data.CardOption
import dev.medra.app.data.CardQuestion
import dev.medra.app.data.PlanChoice
import dev.medra.app.data.QuestionAnswer
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.actions.actionSettings
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.feedback.TimelineItem
import dev.medra.app.ui.motion.ElasticEase
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone

/**
 * A card a tool put to the person: a question card or a plan. While it waits it sits on a raised tone with its answers;
 * once answered it quiets into lines that say what was chosen, as a permission question does (Proposal), so the
 * conversation reads the same when it opens again.
 */
@Composable
fun ExchangeCard(exchange: Exchange, onAnswer: (CardAnswer) -> Unit, modifier: Modifier = Modifier) {
  when (val card = exchange.card) {
    is AskCard.Questions -> QuestionCard(card, exchange, onAnswer, modifier)
    is AskCard.Plan -> PlanCard(card, exchange, onAnswer, modifier)
  }
}

/** The card's ground: a raised tone while it waits, nothing once it is answered, so only its lines stay. */
@Composable
private fun CardGround(waiting: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
  val look = actionSettings()
  val colors = MaterialTheme.colorScheme
  val fill by animateColorAsState(if (waiting) colors.surfaceVariant else colors.surfaceVariant.copy(alpha = 0f), tween(look.widthMillis, easing = ElasticEase.Emphasized), label = "card")
  val pad by animateDpAsState(if (waiting) 16.dp else 0.dp, tween(look.widthMillis, easing = ElasticEase.Emphasized), label = "card pad")
  Column(modifier.fillMaxWidth().background(fill, RoundedCornerShape(22.dp)).padding(horizontal = pad, vertical = pad * 0.75f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    content()
  }
}

/** What the person has picked in one question while the card waits. */
private class Picking {
  val chosen = mutableStateListOf<String>()
  var other by mutableStateOf(false)
  var words by mutableStateOf("")
  /** The option whose line shows under the chips: the last one tapped. */
  var shown by mutableStateOf<String?>(null)

  fun answered(): Boolean = chosen.isNotEmpty() || (other && words.isNotBlank())
}

/** The answer a card's picks make, question by question. */
internal fun answerOf(questions: List<CardQuestion>, chosen: Map<String, List<String>>, words: Map<String, String>, yourWay: Boolean): CardAnswer.Questions =
  CardAnswer.Questions(
    questions.mapNotNull { q ->
      val labels = chosen[q.header].orEmpty()
      val own = words[q.header].orEmpty().trim()
      if (labels.isEmpty() && own.isEmpty()) null else QuestionAnswer(q.header, labels, own)
    },
    yourWay,
  )

/** A question's answer as one line: the labels chosen and the person's own words. */
internal fun answerLine(answer: QuestionAnswer?): String = answer?.let { listOf(it.chosen.joinToString(", "), it.other).filter { s -> s.isNotBlank() }.joinToString(" · ") }.orEmpty()

/**
 * Up to four questions at once (Claude Code's AskUserQuestion). Each is its header, the question and its options as chips;
 * the recommended one comes first with its mark, a chosen chip takes the fill tone, and "Other" opens a tray for the
 * person's own words. Send is there once every question has an answer; "Make it your way" sends what was picked and
 * leaves the rest to the agent.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuestionCard(card: AskCard.Questions, exchange: Exchange, onAnswer: (CardAnswer) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val waiting = exchange.pending
  val picks = remember(exchange.id) { card.questions.associate { it.header to Picking() } }
  val answer = exchange.answer as? CardAnswer.Questions
  val mark = card.mark.ifBlank { stringResource(R.string.ask_recommended) }
  fun send(yourWay: Boolean) {
    onAnswer(answerOf(card.questions, picks.mapValues { it.value.chosen.toList() }, picks.mapValues { if (it.value.other) it.value.words else "" }, yourWay))
  }
  CardGround(waiting, modifier) {
    card.questions.forEach { q ->
      val pick = picks.getValue(q.header)
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(q.header, style = MaterialTheme.typography.labelSmall, color = colors.outline)
        Text(q.question, style = if (waiting) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, color = if (waiting) colors.onSurface else colors.onSurfaceVariant)
        AnimatedVisibility(waiting, enter = disclosureIn(), exit = disclosureOut()) {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              q.options.forEach { option ->
                Chip(option.label, if (option.recommended) mark else null, option.label in pick.chosen) {
                  if (q.multiSelect) {
                    if (option.label in pick.chosen) pick.chosen.remove(option.label) else pick.chosen.add(option.label)
                  } else {
                    pick.chosen.clear()
                    pick.chosen.add(option.label)
                    pick.other = false
                  }
                  pick.shown = option.label
                }
              }
              Chip(stringResource(R.string.ask_other), null, pick.other) {
                pick.other = !pick.other
                if (pick.other && !q.multiSelect) pick.chosen.clear()
                pick.shown = null
              }
            }
            val shown = q.options.firstOrNull { it.label == pick.shown } ?: q.options.firstOrNull { it.recommended }.takeIf { pick.shown == null && !pick.other }
            shown?.let { OptionLine(it, card.previews) }
            AnimatedVisibility(pick.other, enter = disclosureIn(), exit = disclosureOut()) {
              Tray(pick.words, { pick.words = it }, stringResource(R.string.ask_other_hint), singleLine = false)
            }
          }
        }
        if (!waiting) {
          val line = answerLine(answer?.answers?.firstOrNull { it.header == q.header })
          when {
            line.isNotBlank() -> Text(line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
            answer?.yourWay == true -> Text(stringResource(R.string.ask_your_way), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
            exchange.unanswered -> Text(stringResource(R.string.ask_no_answer), style = MaterialTheme.typography.labelMedium, color = colors.outline)
          }
        }
      }
    }
    AnimatedVisibility(waiting, enter = disclosureIn(), exit = disclosureOut()) {
      FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MedraButton({ send(false) }, label = stringResource(R.string.ask_send), variant = ButtonVariant.Solid, size = ButtonSize.Sm, enabled = picks.values.all { it.answered() })
        MedraButton({ send(true) }, label = stringResource(R.string.ask_your_way), icon = "sparkles", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
      }
    }
  }
}

/** One option a person can tap: chosen is the fill tone, not an outline (docs/DESIGN.md). */
@Composable
private fun Chip(label: String, mark: String?, chosen: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val ground by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, motion.press(), label = "chip tone")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, motion.press(), label = "chip ink")
  val text = buildAnnotatedString {
    append(label)
    if (mark != null) withStyle(SpanStyle(color = ink.copy(alpha = 0.6f))) { append(" $mark") }
  }
  Text(
    text,
    style = MaterialTheme.typography.labelLarge,
    color = ink,
    modifier = Modifier.background(ground, CircleShape).semantics { selected = chosen }.pressTone(CircleShape, role = Role.Checkbox, onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
  )
}

/** The line of the option last tapped (or the recommended one), and its sketch when previews are on. */
@Composable
private fun OptionLine(option: CardOption, previews: Boolean) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (option.description.isNotBlank()) Text(option.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    val sketch = option.preview
    if (previews && sketch != null) {
      Text(
        sketch,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        color = colors.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().background(colors.surfaceContainer, RoundedCornerShape(14.dp)).padding(12.dp),
      )
    }
  }
}

/** A field: a tray a tone off its surroundings, no line at rest (docs/DESIGN.md). */
@Composable
private fun Tray(value: String, onChange: (String) -> Unit, hint: String, singleLine: Boolean = true, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val tray by animateColorAsState(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, motion.press(), label = "tray")
  Box(modifier.fillMaxWidth().background(tray, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp)) {
    if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyMedium, color = colors.outline)
    BasicTextField(
      value,
      onChange,
      Modifier.fillMaxWidth(),
      textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      singleLine = singleLine,
      interactionSource = source,
    )
  }
}

/** What the person said to a plan, as the quiet line it leaves. */
@Composable
internal fun planAnswerLine(answer: CardAnswer.Plan): String = when (answer.choice) {
  PlanChoice.Build -> stringResource(R.string.plan_build)
  PlanChoice.BuildSteps -> stringResource(R.string.plan_build_steps)
  PlanChoice.Replan -> listOf(stringResource(R.string.plan_replan), answer.note).filter { it.isNotBlank() }.joinToString(": ")
}

/**
 * The plan a planner wrote, before anything is built: its name, its lines (which the person may edit in place), the big
 * choices it made on its own, and three answers. "Keep planning" opens a tray for what to change and sends it back to the
 * planner. Answered, it quiets into the plan's lines and what was said to it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlanCard(card: AskCard.Plan, exchange: Exchange, onAnswer: (CardAnswer) -> Unit, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val waiting = exchange.pending
  var text by rememberSaveable(exchange.id) { mutableStateOf(card.plan) }
  var replanning by rememberSaveable(exchange.id) { mutableStateOf(false) }
  var note by rememberSaveable(exchange.id) { mutableStateOf("") }
  val answer = exchange.answer as? CardAnswer.Plan
  CardGround(waiting, modifier) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(stringResource(R.string.plan_title), style = MaterialTheme.typography.labelSmall, color = colors.outline)
      if (card.name.isNotBlank()) Text(card.name, style = if (waiting) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, color = if (waiting) colors.onSurface else colors.onSurfaceVariant)
    }
    if (waiting) {
      Tray(text, { text = it }, card.plan, singleLine = false)
    } else {
      Text(answer?.plan ?: card.plan, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    }
    if (card.assumed.isNotEmpty() && waiting) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.plan_assumed), style = MaterialTheme.typography.labelSmall, color = colors.outline)
        card.assumed.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
      }
    }
    AnimatedVisibility(waiting && !replanning, enter = disclosureIn(), exit = disclosureOut()) {
      FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MedraButton({ onAnswer(CardAnswer.Plan(PlanChoice.Build, text)) }, label = stringResource(R.string.plan_build), icon = "check", variant = ButtonVariant.Solid, size = ButtonSize.Sm)
        MedraButton({ onAnswer(CardAnswer.Plan(PlanChoice.BuildSteps, text)) }, label = stringResource(R.string.plan_build_steps), icon = "eye", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
        MedraButton({ replanning = true }, label = stringResource(R.string.plan_replan), icon = "repeat", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
      }
    }
    AnimatedVisibility(waiting && replanning, enter = disclosureIn(), exit = disclosureOut()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Tray(note, { note = it }, stringResource(R.string.plan_replan_hint), singleLine = false)
        Row(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          MedraButton({ onAnswer(CardAnswer.Plan(PlanChoice.Replan, text, note.trim())) }, label = stringResource(R.string.ask_send), variant = ButtonVariant.Solid, size = ButtonSize.Sm, enabled = note.isNotBlank())
          MedraButton({ replanning = false }, label = stringResource(R.string.ask_back), variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
        }
      }
    }
    if (!waiting) {
      val line = answer?.let { planAnswerLine(it) } ?: if (exchange.unanswered) stringResource(R.string.ask_no_answer) else null
      line?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = colors.outline) }
    }
  }
}

/**
 * The builder's steps open under the plan, as they run, when the person asked to see each one ("Make it and show me each
 * step"). The step running shimmers; the ones done are plain.
 */
@Composable
fun OpenSteps(steps: List<ChatStep>, modifier: Modifier = Modifier) {
  if (steps.isEmpty()) return
  val colors = MaterialTheme.colorScheme
  Column(modifier.padding(start = 2.dp)) {
    steps.forEachIndexed { i, step ->
      TimelineItem(last = i == steps.lastIndex, current = step.state == StepState.Working) {
        StatusText(step.label, working = step.state == StepState.Working, error = step.state == StepState.Error, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
    }
  }
}
