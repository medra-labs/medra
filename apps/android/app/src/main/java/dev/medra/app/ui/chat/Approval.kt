package dev.medra.app.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import dev.medra.app.ui.components.AppCard
import dev.medra.app.ui.render.lucide
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.data.AssistantEvent
import dev.medra.app.data.AskReply
import dev.medra.app.data.askReplies
import dev.medra.app.data.keptWords
import androidx.compose.ui.platform.testTag
import dev.medra.app.ui.actions.ActionButtonFace
import dev.medra.app.ui.actions.ActionLabels
import dev.medra.app.ui.actions.ActionPhase
import dev.medra.app.ui.actions.ActionVariant
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.ConfirmButton
import dev.medra.app.ui.actions.ConfirmTone
import dev.medra.app.ui.actions.ConfirmVariant
import dev.medra.app.ui.actions.Glyph
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.RetryTrack
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.actions.actionSettings
import dev.medra.app.ui.actions.asksAgain
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.motion.ElasticEase
import kotlinx.coroutines.delay

/**
 * A change the assistant proposes and the person decides on before anything runs (elastic-ui's ChatProposal): what it
 * would do, the details it would do it with, and the answers. A call that reaches out of the phone, or writes what cannot
 * be undone, is confirmed again in its own square (a ConfirmButton) instead of with one press. Once answered it quiets
 * into a line, shimmering while what was allowed still runs, so what was decided stays in the thread. The backend's approval
 * has no way to edit the details first, so there is no Edit.
 *
 * Which answers it has is [askReplies], the one rule for every question: when the yes can be kept for what the call
 * reaches (an app) there are three, as Claude Code asks: just this time, always there ("Siempre en Agua", the words the
 * server sent), or no; the first time a phone action comes up, "Siempre", "Solo esta vez" and "Nunca". A kept answer stays
 * on the line once answered.
 */
@Composable
fun Proposal(ask: AssistantEvent.Ask?, answered: Answered?, working: Boolean, onAnswer: (AskReply) -> Unit, modifier: Modifier = Modifier) {
  val look = actionSettings()
  val colors = MaterialTheme.colorScheme
  // The card keeps its words while it folds away.
  var last by remember { mutableStateOf(ask) }
  if (ask != null) last = ask
  val title = ask?.title ?: answered?.title ?: last?.title ?: return
  val deciding = ask != null
  val details = remember(last?.detail) { detailsOf(last?.detail.orEmpty()) }
  val again = asksAgain(last?.effect, last?.undoable, look)
  val fill by animateColorAsState(if (deciding) colors.surfaceVariant else colors.surfaceVariant.copy(alpha = 0f), tween(look.widthMillis, easing = ElasticEase.Emphasized), label = "proposal")
  val pad by animateDpAsState(if (deciding) 16.dp else 0.dp, tween(look.widthMillis, easing = ElasticEase.Emphasized), label = "proposal pad")
  Column(modifier.fillMaxWidth().background(fill, RoundedCornerShape(22.dp)).padding(horizontal = pad, vertical = pad * 0.75f)) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      // What is being allowed shimmers while it runs; the label turns into the next as it goes. The title wraps and the
      // answer beside it ("Siempre") keeps its width, so a long title never squeezes the answer into a column of letters.
      StatusText(
        title,
        modifier = Modifier.weight(1f, fill = false),
        working = answered?.allowed == true && working,
        style = if (deciding) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
        color = if (deciding) colors.onSurface else colors.onSurfaceVariant,
      )
      AnimatedVisibility(answered != null && (!answered.allowed || answered.kept != null), enter = fadeIn(tween(look.arriveMillis, easing = ElasticEase.Soft)), exit = fadeOut(tween(look.disclosureLeaveMillis))) {
        Text(answered?.kept ?: stringResource(R.string.not_now), style = MaterialTheme.typography.labelMedium, color = colors.outline)
      }
    }
    AnimatedVisibility(deciding && details.isNotEmpty(), enter = disclosureIn(), exit = disclosureOut()) {
      Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        details.forEach { detail ->
          Column {
            if (detail.key.isNotEmpty()) Text(detail.key, style = MaterialTheme.typography.labelSmall, color = colors.outline)
            Text(detail.value, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 4)
          }
        }
      }
    }
    // The decision leaves as soon as it is made, and the line is what stays.
    AnimatedVisibility(deciding, enter = disclosureIn(), exit = disclosureOut()) {
      last?.let { Replies(it, again, onAnswer, Modifier.padding(top = 8.dp)) }
    }
  }
}

/**
 * The two answers of a question, quiet ones in a row (ChatProposal's actions): the yes with a check, the no with a cross,
 * both ghost so nothing shouts at rest. When the yes must be confirmed twice it is a ConfirmButton in the danger tone,
 * which asks again in its own square.
 */
@Composable
private fun Answers(yes: String, no: String, confirmTwice: Boolean, onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
  // Their own padding: the first sits flush with the card's text, as the reference's actions do.
  Row(modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
    if (confirmTwice) {
      ConfirmButton(
        label = yes,
        confirmLabel = yes,
        cancelLabel = no,
        tone = ConfirmTone.Danger,
        variant = ConfirmVariant.Ghost,
        size = actionSettings().smallSize,
        glyph = { _, color, m -> Glyph("check", color, m, size = 18.dp) },
        onConfirm = { onAnswer(true) },
      )
    } else {
      MedraButton({ onAnswer(true) }, label = yes, icon = "check", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
    }
    MedraButton({ onAnswer(false) }, label = no, icon = "x", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
  }
}

/**
 * The answers of a question, in [askReplies]' order: quiet ones that wrap onto a second line when the words do not fit in
 * one. When there are two, they are the plain yes and no; with a kept one among them, "Solo esta vez" and "No" say which
 * is not kept. A yes that must be confirmed twice asks again in its own square, as [Answers] does for a risky call.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Replies(ask: AssistantEvent.Ask, confirmTwice: Boolean, onReply: (AskReply) -> Unit, modifier: Modifier = Modifier) {
  val size = actionSettings().smallSize
  val replies = askReplies(ask)
  val kept = replies.any { it == AskReply.Always || it == AskReply.Never }
  val no = stringResource(if (kept) R.string.ask_no else R.string.not_now)
  FlowRow(modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    for (reply in replies) {
      val label = when (reply) {
        AskReply.Once -> stringResource(if (kept) R.string.ask_once else R.string.allow)
        AskReply.No -> no
        else -> keptWords(ask, reply).orEmpty()
      }
      val icon = when (reply) {
        AskReply.Once -> "check"
        AskReply.Always -> "check-check"
        AskReply.Never -> "ban"
        AskReply.No -> "x"
      }
      val tag = Modifier.testTag("ask-reply-${reply.name.lowercase()}")
      if (confirmTwice && reply.allow) {
        ConfirmButton(label = label, confirmLabel = label, cancelLabel = no, tone = ConfirmTone.Danger, variant = ConfirmVariant.Ghost, size = size, glyph = { _, color, m -> Glyph(icon, color, m, size = 18.dp) }, onConfirm = { onReply(reply) }, modifier = tag)
      } else {
        MedraButton({ onReply(reply) }, label = label, icon = icon, variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = tag)
      }
    }
  }
}

/**
 * An offer at the end of an answer (docs/DESIGN.md, Conversation): a skill, a mini-app or a connection, saying why, what it
 * reads and keeps (small facts) and what it unlocks, with "Make it" and "Not now". While it is made the yes shimmers; made,
 * it quiets into a line, and an app's line opens the app. Turned down, it folds away and is not offered again. A connection
 * reaches out of the phone, so making it is asked again in its own square.
 */
@Composable
fun OfferCard(offer: ChatOffer, onAnswer: (Boolean) -> Unit, modifier: Modifier = Modifier) {
  val look = actionSettings()
  val colors = MaterialTheme.colorScheme
  val offered = offer.state == OfferState.Offered
  val fill by animateColorAsState(if (offered) colors.surfaceVariant else colors.surfaceVariant.copy(alpha = 0f), tween(look.widthMillis, easing = ElasticEase.Emphasized), label = "offer")
  val pad by animateDpAsState(if (offered) 16.dp else 0.dp, tween(look.widthMillis, easing = ElasticEase.Emphasized), label = "offer pad")
  AnimatedVisibility(offer.state != OfferState.Declined, modifier, enter = disclosureIn(), exit = disclosureOut()) {
    Column(Modifier.fillMaxWidth().background(fill, RoundedCornerShape(22.dp)).padding(horizontal = pad, vertical = pad * 0.75f)) {
      val made = offer.made
      if (made != null && !offered) {
        AppCard(made, appCardLine(ChatApp(made)))
      } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(offer.title, style = if (offered) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, color = if (offered) colors.onSurface else colors.onSurfaceVariant)
          AnimatedVisibility(!offered, enter = fadeIn(tween(look.arriveMillis, easing = ElasticEase.Soft))) {
            Text(stringResource(R.string.offer_made), style = MaterialTheme.typography.labelMedium, color = colors.outline)
          }
        }
      }
      AnimatedVisibility(offered, enter = disclosureIn(), exit = disclosureOut()) {
        Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (offer.why.isNotBlank()) Text(offer.why, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
          OfferFacts(offer)
          if (offer.unlocks.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(stringResource(R.string.offer_unlocks_title), style = MaterialTheme.typography.labelSmall, color = colors.outline)
              offer.unlocks.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface) }
            }
          }
          if (offer.failed) StatusText(stringResource(R.string.offer_make_failed), error = true, style = MaterialTheme.typography.labelSmall)
          if (offer.making) {
            StatusText(stringResource(R.string.offer_making), working = true, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(vertical = 10.dp))
          } else {
            Answers(stringResource(R.string.make_it), stringResource(R.string.not_now), offer.external, onAnswer)
          }
        }
      }
    }
  }
}

/** What an offer reads and what it keeps, as small facts in a row that wraps: an icon and a few words each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OfferFacts(offer: ChatOffer) {
  val facts = offer.reads.map { "file-text" to it } + offer.keeps.map { "lock" to it }
  if (facts.isEmpty()) return
  val colors = MaterialTheme.colorScheme
  FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    facts.forEach { (icon, text) ->
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        lucide(icon)?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant) }
        Text(text, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
      }
    }
  }
}

/**
 * What went wrong, in plain words, and a way to send the message again when that can help. The retry is an action button:
 * it gathers round while the answer is written again, and widens into what came of it, "Sent" or "Not sent", before the
 * line goes away or offers itself once more. The turn it retries is replaced by a new one, so this line keeps the message
 * and the button's phase itself, and follows [working] to know when the second try is over.
 */
@Composable
fun FailureLine(message: String?, working: Boolean, canRetry: Boolean, onRetry: () -> Unit, modifier: Modifier = Modifier) {
  val look = actionSettings()
  var track by remember { mutableStateOf(RetryTrack()) }
  var seen by remember { mutableStateOf(message) }
  var retriable by remember { mutableStateOf(canRetry) }
  if (message != null) seen = message
  if (canRetry) retriable = true
  val phase = track.phase
  // The second try is over when the turn stops working after it started working.
  LaunchedEffect(working, message) { track = track.observe(working, failed = message != null) }
  LaunchedEffect(phase) {
    if (phase == ActionPhase.Done || phase == ActionPhase.Failed) {
      delay(look.resultMillis.toLong())
      track = track.read()
    }
  }
  val present = message != null || phase != ActionPhase.Rest
  val visible = remember { MutableTransitionState(false) }
  visible.targetState = present
  if (!visible.currentState && !visible.targetState) return
  AnimatedVisibility(visible, modifier, enter = disclosureIn(), exit = disclosureOut()) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      // Once it was sent the old message has nothing left to say.
      AnimatedVisibility(phase != ActionPhase.Done, enter = disclosureIn(), exit = disclosureOut()) {
        StatusText(seen.orEmpty(), error = true, style = MaterialTheme.typography.labelSmall)
      }
      if (retriable) {
        val labels = ActionLabels(stringResource(R.string.retry), stringResource(R.string.retrying), stringResource(R.string.retry_done), stringResource(R.string.retry_failed))
        ActionButtonFace(
          phase,
          labels,
          icon = "rotate-ccw",
          onClick = {
            if (phase == ActionPhase.Rest) {
              track = track.press()
              onRetry()
            }
          },
          modifier = Modifier.offset(x = (-4).dp),
          variant = ActionVariant.Ghost,
        )
      }
    }
  }
}
