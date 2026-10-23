package dev.medra.app.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AskCard
import dev.medra.app.data.CardAnswer
import dev.medra.app.data.CardOption
import dev.medra.app.data.CardQuestion
import dev.medra.app.data.PlanChoice
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.Glyph
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.actions.actionSettings
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.feedback.TimelineItem
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.EaseEmphasized
import dev.medra.app.ui.motion.ElasticEase
import dev.medra.app.ui.motion.LocalContainerMotion
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MedraEase
import dev.medra.app.ui.motion.press
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A card a tool put to the person: a question card or a plan. While it waits it sits on a raised tone with its answers;
 * once answered it folds into one line that says what was chosen and opens again on a tap, so the conversation reads the
 * same when it opens again.
 */
@Composable
fun ExchangeCard(exchange: Exchange, onAnswer: (CardAnswer) -> Unit, modifier: Modifier = Modifier) {
  when (val card = exchange.card) {
    is AskCard.Questions -> QuestionCard(card, exchange, onAnswer, modifier)
    is AskCard.Plan -> PlanCard(card, exchange, onAnswer, modifier)
    is AskCard.Phone -> PhoneActionCard(card, exchange, modifier)
  }
}

/** The card's ground: a raised tone while it waits, nothing once it is answered, so only its line stays. */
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

/**
 * An answered card as one line (its end fades when it runs past), which opens to all of it on a tap (as the steps of an answer do). It starts folded, here
 * and when the conversation opens again.
 */
@Composable
private fun FoldedLine(line: String, key: String, quiet: Boolean = false, details: @Composable () -> Unit) {
  val motion = LocalMotion.current
  val colors = MaterialTheme.colorScheme
  var open by rememberSaveable(key) { mutableStateOf(false) }
  val turn by animateFloatAsState(if (open) 90f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.disclosureOpenMillis, 0, EaseEmphasized), label = "fold chevron")
  val more = stringResource(if (open) R.string.card_show_less else R.string.card_show_all)
  Column {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 40.dp).pressTone(RoundedCornerShape(10.dp), role = Role.Button) { open = !open }.semantics { stateDescription = more },
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      FadingText(line, Modifier.weight(1f, fill = false), MaterialTheme.typography.bodyMedium, if (quiet) colors.outline else colors.onSurfaceVariant)
      lucide("chevron-right")?.let { Icon(it, null, Modifier.size(14.dp).rotate(turn), tint = colors.outline) }
    }
    Disclosure(open) {
      Column(Modifier.padding(top = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { details() }
    }
  }
}

/**
 * Up to four questions, one at a time (Claude Code's AskUserQuestion). The headers sit on top as steps that say which are
 * answered; the question shows its options as chips that wrap, the recommended one with a quiet mark, and the line of the
 * option last tapped (or of the recommended one) under them. Choosing in a question with one answer moves on by itself;
 * with several, the chips take a check and Next moves on. "Other" opens a tray for the person's own words. The last step
 * sums the answers up with Send. "Make it your way" is always there, quietly. Answered, the card is one line.
 */
@Composable
fun QuestionCard(card: AskCard.Questions, exchange: Exchange, onAnswer: (CardAnswer) -> Unit, modifier: Modifier = Modifier) {
  val waiting = exchange.pending
  val flow = remember(exchange.id) { QuestionFlow(card.questions) }
  CardGround(waiting, modifier) {
    AnimatedVisibility(waiting, enter = disclosureIn(), exit = disclosureOut()) {
      AskingFlow(card, flow, onAnswer)
    }
    if (!waiting) AnsweredQuestions(card, exchange)
  }
}

@Composable
private fun AnsweredQuestions(card: AskCard.Questions, exchange: Exchange) {
  val colors = MaterialTheme.colorScheme
  val answer = exchange.answer as? CardAnswer.Questions
  val yourWay = stringResource(R.string.ask_your_way)
  val line = when {
    answer != null -> listOf(answersLine(answer.answers), if (answer.yourWay) yourWay else "").filter { it.isNotBlank() }.joinToString(" · ")
    else -> stringResource(R.string.ask_no_answer)
  }
  FoldedLine(line, exchange.id, quiet = answer == null) {
    card.questions.forEach { q ->
      val said = answerLine(answer?.answers?.firstOrNull { it.header == q.header })
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(q.question, style = MaterialTheme.typography.bodySmall, color = colors.outline)
        Text(
          said.ifBlank { if (answer?.yourWay == true) yourWay else stringResource(R.string.ask_no_answer) },
          style = MaterialTheme.typography.bodyMedium,
          color = if (said.isBlank()) colors.outline else colors.onSurface,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskingFlow(card: AskCard.Questions, flow: QuestionFlow, onAnswer: (CardAnswer) -> Unit) {
  val motion = LocalMotion.current
  val settings = LocalChatSettings.current
  val scope = rememberCoroutineScope()
  val mark = card.mark.ifBlank { stringResource(R.string.ask_recommended) }
  Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    if (flow.hasSummary) Steps(flow)
    AnimatedContent(
      flow.step,
      transitionSpec = {
        if (motion.reduced) {
          EnterTransition.None togetherWith ExitTransition.None
        } else {
          val way = if (targetState > initialState) 1 else -1
          (slideInHorizontally(tween(motion.openMillis, easing = MedraEase)) { it / 8 * way } + fadeIn(tween(motion.openMillis / 2, motion.closeMillis / 2))) togetherWith
            (slideOutHorizontally(tween(motion.closeMillis, easing = MedraEase)) { -it / 8 * way } + fadeOut(tween(motion.closeMillis / 2))) using
            SizeTransform(clip = false) { _, _ -> tween(motion.openMillis, easing = MedraEase) }
        }
      },
      label = "question step",
    ) { step ->
      if (flow.hasSummary && step == card.questions.size) {
        Summary(card, flow)
      } else {
        QuestionStep(card.questions[step], step, flow, mark, card.previews) {
          scope.launch {
            delay(settings.askAdvanceMillis.toLong())
            if (flow.step == step) flow.next()
          }
        }
      }
    }
    FlowRow(
      Modifier.fillMaxWidth().offset(x = (-8).dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalArrangement = Arrangement.spacedBy(4.dp),
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (flow.step > 0) MedraButton({ flow.back() }, icon = "arrow-left", description = stringResource(R.string.ask_back), variant = ButtonVariant.Ghost, size = ButtonSize.Icon)
        if (flow.step == flow.lastStep) {
          MedraButton({ onAnswer(flow.answer(false)) }, label = stringResource(R.string.ask_send), variant = ButtonVariant.Solid, size = ButtonSize.Sm, enabled = flow.allAnswered)
        } else {
          MedraButton({ flow.next() }, label = stringResource(R.string.ask_next), variant = ButtonVariant.Solid, size = ButtonSize.Sm, enabled = flow.canGoOn)
        }
      }
      QuietAction(stringResource(R.string.ask_your_way), "sparkles") { onAnswer(flow.answer(true)) }
    }
  }
}

/**
 * The questions' headers as steps: the one shown takes a tone, the answered ones a check. Each one goes to its question.
 * The summary has no step of its own: it comes after the last question, so the steps stay on one line.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Steps(flow: QuestionFlow) {
  val count = flow.questions.size
  FlowRow(Modifier.offset(x = (-6).dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    flow.questions.forEachIndexed { i, q ->
      val of = stringResource(R.string.ask_step_of, i + 1, count)
      val done = stringResource(R.string.ask_step_answered)
      Step(q.header, current = flow.step == i, answered = flow.answered(i), description = if (flow.answered(i)) "$of, $done" else of) { flow.goTo(i) }
    }
  }
}

@Composable
private fun Step(label: String, current: Boolean, answered: Boolean, description: String?, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val shape = CircleShape
  val ground by animateColorAsState(if (current) colors.surfaceContainer else colors.surfaceContainer.copy(alpha = 0f), motion.press(), label = "step tone")
  val ink by animateColorAsState(
    when {
      current -> colors.onSurface
      answered -> colors.onSurfaceVariant
      else -> colors.outline
    },
    motion.press(),
    label = "step ink",
  )
  Row(
    Modifier.clip(shape).background(ground).pressTone(shape, role = Role.Tab, onClick = onClick).semantics {
      selected = current
      if (description != null) stateDescription = description
    }.heightIn(min = 32.dp).padding(horizontal = 9.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (answered) Glyph("check", ink, size = 12.dp)
    Text(label, style = MaterialTheme.typography.labelMedium, color = ink)
  }
}

/** One question: its words, its options as chips, the line of the option in view, and a tray for "Other". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionStep(q: CardQuestion, i: Int, flow: QuestionFlow, mark: String, previews: Boolean, advance: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      if (!flow.hasSummary) Text(q.header, style = MaterialTheme.typography.labelSmall, color = colors.outline)
      Text(q.question, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
      if (q.multiSelect) Text(stringResource(R.string.ask_pick_many), style = MaterialTheme.typography.labelSmall, color = colors.outline)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      q.options.forEach { option ->
        Chip(option.label, chosen = option.label in flow.chosen(i), check = q.multiSelect, recommended = option.recommended, mark = mark, description = option.description) {
          if (flow.pick(i, option.label)) advance()
        }
      }
      Chip(stringResource(R.string.ask_other), chosen = flow.other(i), check = q.multiSelect, recommended = false, mark = mark, description = "") { flow.toggleOther(i) }
    }
    val shown = q.options.firstOrNull { it.label == flow.shown(i) } ?: q.options.firstOrNull { it.recommended }.takeIf { flow.shown(i) == null && !flow.other(i) }
    shown?.let { OptionLine(it, recommendedAtRest = flow.shown(i) == null, previews = previews) }
    AnimatedVisibility(flow.other(i), enter = disclosureIn(), exit = disclosureOut()) {
      Tray(flow.words(i), { flow.write(i, it) }, stringResource(R.string.ask_other_hint), singleLine = false)
    }
  }
}

/** The answers before they are sent, one line each; a tap goes back to that question. */
@Composable
private fun Summary(card: AskCard.Questions, flow: QuestionFlow) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(R.string.ask_summary), Modifier.semantics { heading() }.padding(bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
    card.questions.forEachIndexed { i, q ->
      val said = answerLine(flow.answer(false).answers.firstOrNull { it.header == q.header })
      Column(
        Modifier.fillMaxWidth().pressTone(RoundedCornerShape(10.dp), role = Role.Button) { flow.goTo(i) }.padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(q.header, style = MaterialTheme.typography.labelSmall, color = colors.outline)
        Text(said.ifBlank { stringResource(R.string.ask_unanswered) }, style = MaterialTheme.typography.bodyMedium, color = if (said.isBlank()) colors.outline else colors.onSurface)
      }
    }
    // Send waits for every answer: say which are missing, so a grey button is never a mystery.
    val missing = flow.missing
    if (missing.isNotEmpty()) {
      Text(stringResource(R.string.ask_missing, missing.joinToString(", ")), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
  }
}

/** An action that is always there but does not ask for the eye: small, in the quiet ink, with its icon. */
@Composable
private fun QuietAction(label: String, icon: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.clip(CircleShape).pressTone(CircleShape, role = Role.Button, onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Glyph(icon, colors.outline, size = 14.dp)
    Text(label, style = MaterialTheme.typography.labelMedium, color = colors.outline)
  }
}

/**
 * One option a person can tap: chosen is the fill tone, not an outline (docs/DESIGN.md). With several answers a chosen
 * chip also takes a check; the recommended one has a quiet mark. A long label wraps rather than being cut.
 */
@Composable
private fun Chip(label: String, chosen: Boolean, check: Boolean, recommended: Boolean, mark: String, description: String, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val shape = RoundedCornerShape(18.dp)
  val ground by animateColorAsState(if (chosen) colors.primary else colors.surfaceContainer, motion.press(), label = "chip tone")
  val ink by animateColorAsState(if (chosen) colors.onPrimary else colors.onSurface, motion.press(), label = "chip ink")
  val spoken = listOf(label, if (recommended) mark else "", description).filter { it.isNotBlank() }.joinToString(", ")
  Row(
    Modifier.clip(shape).background(ground).semantics(mergeDescendants = true) {
      selected = chosen
      contentDescription = spoken
    }.pressTone(shape, role = if (check) Role.Checkbox else Role.RadioButton, onClick = onClick).heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    AnimatedVisibility(check && chosen, enter = fadeIn(motion.press()), exit = fadeOut(motion.press())) { Glyph("check", ink, size = 14.dp) }
    Text(label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = ink)
    if (recommended) Glyph("sparkle", ink.copy(alpha = 0.55f), size = 12.dp)
  }
}

/** The line of the option last tapped, or of the recommended one at rest, and its sketch when previews are on. */
@Composable
private fun OptionLine(option: CardOption, recommendedAtRest: Boolean, previews: Boolean) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (option.description.isNotBlank()) {
      val line = if (recommendedAtRest) stringResource(R.string.ask_recommended_line, option.description) else option.description
      Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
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
      Modifier.fillMaxWidth().semantics { contentDescription = hint },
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
 * The plan a planner wrote, before anything is built, short enough to scan: the app's name, what it is for, its look and a
 * few key points ([planDigest]). What it keeps, the decisions and what the planner chose on its own are under "Show all",
 * where the plan can also be edited. Three answers: "Make it", "Make it and show me each step", and "Keep planning", which
 * opens a tray for what to change. Answered, it is one line that opens to the plan.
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
    if (waiting) {
      PlanBody(card.name, text, card.assumed, exchange.id, edit = { text = it })
      AnimatedVisibility(!replanning, enter = disclosureIn(), exit = disclosureOut()) {
        FlowRow(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          MedraButton({ onAnswer(CardAnswer.Plan(PlanChoice.Build, text)) }, label = stringResource(R.string.plan_build), variant = ButtonVariant.Solid, size = ButtonSize.Sm)
          MedraButton({ onAnswer(CardAnswer.Plan(PlanChoice.BuildSteps, text)) }, label = stringResource(R.string.plan_build_steps), variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
          MedraButton({ replanning = true }, label = stringResource(R.string.plan_replan), variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
        }
      }
      AnimatedVisibility(replanning, enter = disclosureIn(), exit = disclosureOut()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Tray(note, { note = it }, stringResource(R.string.plan_replan_hint), singleLine = false)
          Row(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MedraButton({ onAnswer(CardAnswer.Plan(PlanChoice.Replan, text, note.trim())) }, label = stringResource(R.string.ask_send), variant = ButtonVariant.Solid, size = ButtonSize.Sm, enabled = note.isNotBlank())
            MedraButton({ replanning = false }, label = stringResource(R.string.ask_back), variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
          }
        }
      }
    } else {
      val said = answer?.let { planAnswerLine(it) } ?: stringResource(R.string.ask_no_answer)
      val line = listOf(stringResource(R.string.plan_title), card.name, said).filter { it.isNotBlank() }.joinToString(" · ")
      FoldedLine(line, exchange.id, quiet = answer == null) {
        PlanBody(null, answer?.plan ?: card.plan, card.assumed, exchange.id + ":answered", edit = null)
      }
    }
  }
}

/** The plan's short view and, under "Show all", all of it. [edit] is there while the plan can still change. */
@Composable
private fun PlanBody(name: String?, plan: String, assumed: List<String>, key: String, edit: ((String) -> Unit)?) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  val chat = LocalChatSettings.current
  val digest = remember(plan, chat.planPoints) { planDigest(plan, chat.planPoints) }
  var all by rememberSaveable(key) { mutableStateOf(false) }
  var editing by rememberSaveable(key) { mutableStateOf(false) }
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (name != null) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.plan_title), style = MaterialTheme.typography.labelSmall, color = colors.outline)
        if (name.isNotBlank()) Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
      }
    }
    if (digest.summary.isNotBlank()) Text(digest.summary, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
    if (digest.look.isNotBlank()) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.plan_look), style = MaterialTheme.typography.labelSmall, color = colors.outline)
        Text(digest.look, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
    }
    if (digest.points.isNotEmpty()) Points(digest.points)
    if (digest.more || assumed.isNotEmpty() || edit != null) {
      val turn by animateFloatAsState(if (all) 90f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.disclosureOpenMillis, 0, EaseEmphasized), label = "plan chevron")
      Column {
        Row(
          Modifier.offset(x = (-8).dp).clip(CircleShape).pressTone(CircleShape, role = Role.Button) { all = !all }.heightIn(min = 36.dp).padding(horizontal = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(stringResource(if (all) R.string.card_show_less else R.string.card_show_all), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
          lucide("chevron-right")?.let { Icon(it, null, Modifier.size(14.dp).rotate(turn), tint = colors.outline) }
        }
        Disclosure(all) {
          Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (editing && edit != null) {
              Tray(plan, edit, plan, singleLine = false)
            } else {
              digest.sections.forEach { Section(it) }
            }
            if (assumed.isNotEmpty()) {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.plan_assumed), style = MaterialTheme.typography.labelSmall, color = colors.outline)
                assumed.forEach { Item(it) }
              }
            }
            if (edit != null) {
              Box(Modifier.offset(x = (-8).dp)) {
                QuietAction(stringResource(if (editing) R.string.plan_edit_done else R.string.plan_edit), if (editing) "check" else "pencil") { editing = !editing }
              }
            }
          }
        }
      }
    }
  }
}

/** The key points, each on its own lines with a small mark before it. */
@Composable
private fun Points(points: List<String>) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    points.forEach { point ->
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.padding(top = 9.dp).size(4.dp).background(colors.outline, CircleShape))
        Text(point, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      }
    }
  }
}

/** A part of the plan as the planner wrote it, under its label. */
@Composable
private fun Section(section: PlanSection) {
  val colors = MaterialTheme.colorScheme
  Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
    if (section.label.isNotBlank()) Text(section.label, style = MaterialTheme.typography.labelSmall, color = colors.outline)
    if (section.text.isNotBlank()) Text(section.text.replaceFirstChar { it.titlecase() }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    section.items.forEach { Item(it) }
  }
}

/** One item of a list in the plan, after a quiet dash. */
@Composable
private fun Item(text: String) {
  val colors = MaterialTheme.colorScheme
  Text(
    buildAnnotatedString {
      withStyle(SpanStyle(color = colors.outline, fontWeight = FontWeight.Medium)) { append("– ") }
      append(text)
    },
    style = MaterialTheme.typography.bodySmall,
    color = colors.onSurfaceVariant,
  )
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

/**
 * An app being made, while it works: the last steps its planner and builder finished, each a quiet line, and the one it
 * is on, shimmering, so several minutes of building show what they are doing. Above them, how many steps came before.
 * With [all], every step, as "Make it and show me each step" asks.
 */
@Composable
fun BuildProgress(steps: List<ChatStep>, all: Boolean, recent: Int, modifier: Modifier = Modifier) {
  val (before, shown) = buildProgress(steps, recent, all)
  if (shown.isEmpty()) return
  Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (before > 0) {
      Text(
        androidx.compose.ui.res.pluralStringResource(R.plurals.build_steps_before, before, before),
        Modifier.padding(start = 30.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.outline,
      )
    }
    OpenSteps(shown)
  }
}
