package dev.medra.app.ui.chat

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import dev.medra.app.R
import dev.medra.app.contract.Tone
import dev.medra.app.data.ChangeDiff
import dev.medra.app.data.ChangesClient
import dev.medra.app.data.ChangesSource
import dev.medra.app.data.ChatCard
import dev.medra.app.data.AskCard
import dev.medra.app.data.CardAnswer
import dev.medra.app.phone.PhoneKind
import dev.medra.app.phone.PhoneResult
import dev.medra.app.ui.actions.StatusText
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.agents.LocalOpenConnections
import dev.medra.app.ui.render.toneColor
import dev.medra.app.data.Source
import dev.medra.app.ui.apps.LocalOpenApp
import dev.medra.app.ui.apps.MiniAppIcon
import dev.medra.app.ui.apps.appOriginKey
import dev.medra.app.ui.components.FadingText
import dev.medra.app.ui.memory.LocalOpenNote
import dev.medra.app.ui.motion.Disclosure
import dev.medra.app.ui.motion.EaseEmphasized
import dev.medra.app.ui.motion.LocalContainerMotion
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.opensFrom
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.motion.tweenOrSnap
import dev.medra.app.ui.render.lucide
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * What an agent did in a turn besides an app, as a card under the answer, in the same calm surface as the app card: a note
 * (its name and first line), a reminder (its app and when, and a tap opens the app) and a search (where the answer came
 * from, opening to its pages). Each kind is drawn by one branch here, so a new kind fails to compile until it has a face.
 */
@Composable
fun ChatCardView(card: ChatCard, modifier: Modifier = Modifier) {
  when (card) {
    is ChatCard.Note -> NoteCard(card, modifier)
    is ChatCard.ReminderSet -> ReminderCard(card, modifier)
    is ChatCard.Search -> SearchCard(card, modifier)
    is ChatCard.Notice -> NoticeCard(card, modifier)
    is ChatCard.ModelSwitch -> ModelLine(card, modifier)
    is ChatCard.ConnectorCall -> ConnectorCallCard(card, modifier)
    is ChatCard.ConnectorOffer -> ConnectorOfferCard(card, modifier)
    is ChatCard.Change -> ChangeCard(card, modifier)
  }
}

/**
 * A call to a connector's tool, as one line ("Google Calendar · List events") that opens in place to what the agent asked
 * and what came back, cut where the server cut it for the card. A call that did not work says so in its line.
 */
@Composable
private fun ConnectorCallCard(card: ChatCard.ConnectorCall, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  var open by rememberSaveable(card.connector, card.tool, card.answer) { mutableStateOf(false) }
  val turn by animateFloatAsState(if (open) 90f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.disclosureOpenMillis, 0, EaseEmphasized), label = "chevron")
  val line = if (card.failed) stringResource(R.string.connector_card_failed) else card.answer.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
  Column(modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceVariant.copy(alpha = 0.6f), cardShape)) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 64.dp).pressTone(cardShape, role = Role.Button) { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      IconTile("plug")
      // The tool is the title and the service leads the line, so neither is cut on a narrow phone.
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FadingText(card.tool, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = colors.onSurface)
        Text(
          if (line.isBlank()) card.connector else stringResource(R.string.connector_card_line, card.connector, line),
          style = MaterialTheme.typography.bodyMedium,
          color = if (card.failed) toneColor(Tone.Danger) else colors.onSurfaceVariant,
        )
      }
      lucide("chevron-right")?.let { Icon(it, null, Modifier.size(18.dp).rotate(turn), tint = colors.outline) }
    }
    Disclosure(open) {
      Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (card.asked.isNotEmpty()) {
          Text(stringResource(R.string.connector_card_asked), style = MaterialTheme.typography.labelSmall, color = colors.outline)
          Text(card.asked.joinToString("\n"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
        }
        Text(stringResource(R.string.connector_card_answer), style = MaterialTheme.typography.labelSmall, color = colors.outline)
        Text(
          card.answer.ifBlank { "—" },
          Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp)).padding(10.dp),
          style = MaterialTheme.typography.bodySmall,
          color = colors.onSurface,
        )
        if (card.cut) Text(stringResource(R.string.connector_card_cut), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
      }
    }
  }
}

/**
 * An agent suggests a connection (docs/DESIGN.md, an offer can be a connection): what it is, why it would help here and
 * what it unlocks, with "Añadir", which opens Connections at that service, and "Ahora no". It connects nothing by itself.
 */
@Composable
private fun ConnectorOfferCard(card: ChatCard.ConnectorOffer, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  val open = LocalOpenConnections.current
  val language = (ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()).language
  var dismissed by rememberSaveable(card.id) { mutableStateOf(false) }
  if (dismissed) return
  val about = card.about[language] ?: card.about["en"] ?: card.about.values.firstOrNull().orEmpty()
  Column(modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceVariant, cardShape).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      IconTile("plug")
      Text(card.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
    }
    if (card.why.isNotBlank()) Text(card.why, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
    if (about.isNotBlank()) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.offer_unlocks_title), style = MaterialTheme.typography.labelSmall, color = colors.outline)
        Text(about, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
      }
    }
    Row(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      MedraButton({ open(card.id) }, label = stringResource(R.string.connector_offer_add), icon = "plus", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
      MedraButton({ dismissed = true }, label = stringResource(R.string.not_now), icon = "x", variant = ButtonVariant.Ghost, size = ButtonSize.Sm)
    }
  }
}

/** The icon of a change card, by its kind: an agent, a skill, a routine (what it fills or reads), or instructions. */
fun changeIcon(kind: String): String = when {
  kind == "new_agent" -> "user-plus"
  kind == "routine_edit" -> "alarm-clock"
  kind.endsWith("skill") || kind == "skill_edit" -> "book-open"
  else -> "file-pen-line"
}

/** What a change is called, in the person's words, by its kind. */
@Composable
fun changeTitle(kind: String, name: String): String =
  when (kind) {
    "new_agent" -> stringResource(R.string.change_new_agent, name)
    "agent_instructions" -> stringResource(R.string.change_agent_instructions, name)
    "new_skill" -> stringResource(R.string.change_new_skill, name)
    "routine_edit" -> stringResource(R.string.change_routine_edit, name)
    else -> stringResource(R.string.change_skill_edit, name)
  }

/**
 * A change an agent proposed or made to an agent or a skill, where it came up: what it is, why, what it takes out and puts
 * in (folded), and what can be done now. The state comes from the server when the card is shown, so a change approved from
 * the home reads as made here too; every answer shows what the server kept.
 */
@Composable
private fun ChangeCard(card: ChatCard.Change, modifier: Modifier, source: ChangesSource = remember { ChangesClient() }) {
  val colors = MaterialTheme.colorScheme
  val scope = rememberCoroutineScope()
  var state by rememberSaveable(card.id) { mutableStateOf(card.state) }
  var busy by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  var open by rememberSaveable(card.id + ":diff") { mutableStateOf(false) }
  // The server names it in the person's language, a shipped skill by its own title; until it answers, the phone's words.
  var said by rememberSaveable(card.id + ":title") { mutableStateOf<String?>(null) }
  LaunchedEffect(card.id) { source.change(card.id)?.let { state = it.state; said = it.title.takeIf { t -> t.isNotBlank() } } }
  fun act(action: String) {
    busy = true
    scope.launch {
      val kept = source.act(card.id, action)
      failed = kept == null
      kept?.let { state = it.state }
      busy = false
    }
  }
  Column(modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceVariant, cardShape).padding(16.dp).testTag("change:${card.id}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      IconTile(changeIcon(card.kind))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(said ?: changeTitle(card.kind, card.name), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
        Text(
          stringResource(changeStateText(state)),
          Modifier.testTag("change-state:${card.id}"),
          style = MaterialTheme.typography.bodySmall,
          color = if (state == "proposed") toneColor(Tone.Warn) else colors.onSurfaceVariant,
        )
      }
    }
    if (card.why.isNotBlank()) Text(card.why, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
    if (card.diff.added.isNotEmpty() || card.diff.removed.isNotEmpty()) {
      Text(
        stringResource(if (open) R.string.change_hide_diff else R.string.change_show_diff),
        Modifier.clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { open = !open }.padding(horizontal = 4.dp, vertical = 6.dp),
        style = MaterialTheme.typography.labelLarge,
        color = colors.primary,
      )
      Disclosure(open) { DiffLines(card.diff) }
    }
    if (failed) Text(stringResource(R.string.change_failed), style = MaterialTheme.typography.bodySmall, color = toneColor(Tone.Danger))
    Row(Modifier.offset(x = (-8).dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      when (state) {
        "proposed" -> {
          MedraButton({ act("approve") }, label = stringResource(R.string.change_approve), icon = "check", variant = ButtonVariant.Solid, size = ButtonSize.Sm, enabled = !busy)
          MedraButton({ act("decline") }, label = stringResource(R.string.change_decline), icon = "x", variant = ButtonVariant.Ghost, size = ButtonSize.Sm, enabled = !busy)
        }
        "applied" -> MedraButton({ act("undo") }, label = stringResource(R.string.change_undo), icon = "undo-2", variant = ButtonVariant.Ghost, size = ButtonSize.Sm, enabled = !busy)
        else -> Unit
      }
    }
  }
}

/** The state of a change in words. */
fun changeStateText(state: String): Int =
  when (state) {
    "proposed" -> R.string.change_state_proposed
    "applied" -> R.string.change_state_applied
    "declined" -> R.string.change_state_declined
    else -> R.string.change_state_undone
  }

/** What a change takes out (struck through, quiet) and puts in, a line each, and how many more lines it changes. */
@Composable
private fun DiffLines(diff: ChangeDiff) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().background(colors.surface, RoundedCornerShape(12.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    for (line in diff.removed) Text("− $line", style = MaterialTheme.typography.bodySmall.copy(textDecoration = TextDecoration.LineThrough), color = colors.onSurfaceVariant)
    for (line in diff.added) Text("+ $line", style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
    if (diff.more > 0) Text(pluralStringResource(R.plurals.change_more, diff.more, diff.more), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
  }
}

/** One quiet line, not a card: the answer came from another model than the chosen one, and why. */
@Composable
private fun ModelLine(card: ChatCard.ModelSwitch, modifier: Modifier) {
  val why = when (card.reason) {
    "timeout" -> stringResource(R.string.model_why_timeout)
    "connection" -> stringResource(R.string.model_why_connection)
    "rate_limit" -> stringResource(R.string.model_why_rate_limit)
    "server", "missing", "refused" -> stringResource(R.string.model_why_failed)
    "auth" -> stringResource(R.string.model_why_auth)
    "leaked_markup", "invalid_calls" -> stringResource(R.string.model_why_misbehaved)
    else -> stringResource(R.string.model_why_failed)
  }
  androidx.compose.material3.Text(
    stringResource(R.string.model_switched, card.to, card.from, why),
    modifier.padding(horizontal = 4.dp),
    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
    color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

/** A notification the agent sent: its title and line, and whether it went to the phone or why it was held. */
@Composable
private fun NoticeCard(card: ChatCard.Notice, modifier: Modifier) {
  val status = if (card.sent) stringResource(R.string.notice_card_sent) else listOfNotNull(stringResource(R.string.notice_card_held), heldWhy(card.reason)).joinToString(": ")
  CardRow(modifier, onClick = null) {
    IconTile(if (card.sent) "bell" else "bell-off")
    TwoLines(card.title, listOf(status, card.line).filter { it.isNotBlank() }.joinToString(" · "), Modifier.weight(1f))
  }
}

/** Why a notification was held, in the person's words; null for a reason this phone does not know. */
@Composable
private fun heldWhy(reason: String?): String? =
  when (reason) {
    "off" -> stringResource(R.string.notice_held_off)
    "not_granted" -> stringResource(R.string.notice_held_not_granted)
    "muted" -> stringResource(R.string.notice_held_muted)
    "quiet" -> stringResource(R.string.notice_held_quiet)
    "cap" -> stringResource(R.string.notice_held_cap)
    "no_agent" -> stringResource(R.string.notice_held_no_agent)
    else -> null
  }

/** The face of each kind of phone action (phone/PhoneActions.kt); a kind this phone does not know has the phone's. */
internal fun phoneIcon(kind: String, params: kotlinx.serialization.json.JsonObject): String = when (PhoneKind.of(kind)) {
  PhoneKind.OpenApp -> "app-window"
  PhoneKind.Alarm -> "alarm-clock"
  PhoneKind.Timer -> "timer"
  PhoneKind.Event -> "calendar-plus"
  PhoneKind.Map -> if ((params["directions"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true") "navigation" else "map-pin"
  PhoneKind.Share -> "share-2"
  PhoneKind.Dial -> "phone"
  PhoneKind.Email -> "mail"
  PhoneKind.Sms -> "message-square"
  PhoneKind.Url -> "external-link"
  PhoneKind.Settings -> "settings"
  null -> dev.medra.app.phone.Capability.of(kind)?.icon ?: "smartphone"
}

/** Where a phone action stands, as its card says it. */
sealed interface PhoneStage {
  /** It is being done now. */
  data object Working : PhoneStage
  /** Its turn moved on and it waits on the server for the phone, until [until]: it is done when Medra can. */
  data class Waiting(val until: OffsetDateTime) : PhoneStage
  /** Its time passed before the phone could do it. */
  data object Expired : PhoneStage
  /** It was not done, and nothing says it still may be. */
  data object NotDone : PhoneStage
  /** The phone did it (or tried): [late] when it did it from the queue, after the turn. */
  data class Ended(val result: PhoneResult, val late: Boolean) : PhoneStage
}

/**
 * The stage of a phone action's card at [now], the one rule for every way its answer comes: done or tried here or from the
 * queue (`late`), dropped by the server (`expired`), waiting in the queue after its turn ended, or never done.
 */
internal fun phoneStage(exchange: Exchange, now: OffsetDateTime): PhoneStage {
  (exchange.answer as? CardAnswer.Phone)?.result?.let { return PhoneStage.Ended(it, exchange.late) }
  if (exchange.expired) return PhoneStage.Expired
  if (!exchange.unanswered) return PhoneStage.Working
  val until = (exchange.card as? AskCard.Phone)?.action?.until?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: return PhoneStage.NotDone
  return if (until.isBefore(now)) PhoneStage.Expired else PhoneStage.Waiting(until)
}

/** The face of a phone action by its server tool (`phone_alarm`), for the list of an agent's actions. */
internal fun toolIcon(tool: String): String = PhoneKind.ofTool(tool)?.let { phoneIcon(it.wire, kotlinx.serialization.json.JsonObject(emptyMap())) } ?: "smartphone"

/** What came of a phone action, in the person's words: where it showed, why it did not, or that it waits. Null while it is being done. */
@Composable
internal fun phoneOutcome(exchange: Exchange, now: OffsetDateTime = OffsetDateTime.now()): String? =
  when (val stage = phoneStage(exchange, now)) {
    PhoneStage.Working -> null
    is PhoneStage.Waiting -> stringResource(R.string.phone_waiting, stage.until.atZoneSameInstant(ZoneId.systemDefault()).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")))
    PhoneStage.Expired -> stringResource(R.string.phone_expired)
    PhoneStage.NotDone -> stringResource(R.string.phone_not_done)
    is PhoneStage.Ended -> {
      val result = stage.result
      val capability = (exchange.card as? AskCard.Phone)?.action?.kind?.let { dev.medra.app.phone.Capability.of(it) }
      val said = if (capability != null) {
        // A reading or a voice opens no app: the card says it was done, or why not in the contract's words.
        when {
          result.done -> stringResource(R.string.phone_cap_done)
          result.why == dev.medra.app.phone.CapError.CANCELLED -> stringResource(R.string.phone_cap_cancelled)
          result.why == dev.medra.app.phone.CapError.UNAVAILABLE -> stringResource(R.string.phone_cap_unavailable)
          result.why == dev.medra.app.phone.CapError.DENIED -> stringResource(R.string.phone_cap_denied)
          else -> stringResource(R.string.phone_failed)
        }
      } else if (result.done) {
        result.app?.let { stringResource(R.string.phone_done_in, it) } ?: stringResource(R.string.phone_done)
      } else {
        when (result.why) {
          PhoneResult.NO_APP -> stringResource(R.string.phone_no_app)
          PhoneResult.NO_MATCH -> stringResource(R.string.phone_no_match, result.name.orEmpty())
          PhoneResult.SEVERAL -> stringResource(R.string.phone_several, result.candidates.joinToString(", "))
          PhoneResult.NOT_SHOWN -> stringResource(R.string.phone_not_shown)
          else -> stringResource(R.string.phone_failed)
        }
      }
      if (stage.late) stringResource(R.string.phone_later, said) else said
    }
  }

/**
 * Something an agent asked the phone to do: the action in one line, and under it that it is being done, where it showed,
 * or why it did not. The person allowed it already (when it asks), so it has nothing to answer.
 */
@Composable
internal fun PhoneActionCard(card: AskCard.Phone, exchange: Exchange, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val outcome = phoneOutcome(exchange)
  val stage = phoneStage(exchange, OffsetDateTime.now())
  val failed = stage == PhoneStage.Expired || stage == PhoneStage.NotDone || (stage as? PhoneStage.Ended)?.result?.done == false
  CardRow(modifier.testTag("phone-action"), onClick = null) {
    IconTile(phoneIcon(card.action.kind, card.action.params))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(card.action.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = colors.onSurface)
      StatusText(outcome ?: stringResource(R.string.phone_working), working = outcome == null, error = failed)
    }
  }
}

private val cardShape = RoundedCornerShape(22.dp)

/** The card's frame, as the app card's: a surface tone, a press tone when it does something, and room for a 40 dp face. */
@Composable
private fun CardRow(modifier: Modifier, onClick: (() -> Unit)?, label: String? = null, content: @Composable RowScope.() -> Unit) {
  val colors = MaterialTheme.colorScheme
  Row(
    modifier
      .fillMaxWidth()
      .heightIn(min = 64.dp)
      .clip(cardShape)
      .background(colors.surfaceVariant.copy(alpha = 0.6f), cardShape)
      .let { if (onClick != null) it.pressTone(cardShape) { onClick() } else it }
      .semantics(mergeDescendants = true) { if (label != null) contentDescription = label }
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) { content() }
}

/** A Lucide icon on a tile of the surface tone, the size of an app's icon, for a card whose subject has no face of its own. */
@Composable
private fun IconTile(icon: String, size: Dp = 40.dp) {
  val colors = MaterialTheme.colorScheme
  Box(Modifier.size(size).background(colors.surface, RoundedCornerShape(size * 0.28f)), contentAlignment = Alignment.Center) {
    lucide(icon)?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
  }
}

@Composable
private fun TwoLines(title: String, line: String, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    FadingText(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = colors.onSurface)
    // The line wraps rather than being cut: a reminder in Spanish is longer than a phone is wide.
    if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
  }
}

/**
 * A note an agent wrote to. When it says what it remembered, the card is "Remembered · the line" and a tap opens the note at
 * that line, in what Medra knows about the person; an older card without it keeps the note's first line.
 */
@Composable
private fun NoteCard(card: ChatCard.Note, modifier: Modifier) {
  val open = LocalOpenNote.current
  val colors = MaterialTheme.colorScheme
  val line = if (card.added != null) listOf(stringResource(R.string.note_card_remembered), card.added).joinToString(" · ")
    else listOf(stringResource(if (card.made) R.string.note_card_made else R.string.note_card_changed), card.line).filter { it.isNotBlank() }.joinToString(" · ")
  CardRow(modifier, onClick = { open(card.name, card.at) }, label = stringResource(R.string.note_card_open, card.name) + ". " + line) {
    IconTile("notebook-pen")
    TwoLines(card.name, line, Modifier.weight(1f))
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.outline) }
  }
}

@Composable
private fun ReminderCard(card: ChatCard.ReminderSet, modifier: Modifier) {
  val open = LocalOpenApp.current
  val colors = MaterialTheme.colorScheme
  val locale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: Locale.getDefault()
  val days = daysText(card.days, locale)
  val time = when {
    !card.on || card.times.isEmpty() -> stringResource(R.string.reminder_card_off)
    card.times.size == 1 -> stringResource(R.string.reminder_card_at, card.times.first())
    else -> pluralStringResource(R.plurals.reminder_card_times, card.times.size, card.times.size, card.times.first(), card.times.last())
  }
  val line = listOfNotNull(time, days.takeIf { card.on }).joinToString(" · ")
  CardRow(modifier.opensFrom(appOriginKey(card.app.id), 22.dp), onClick = { open(card.app.id) }, label = stringResource(R.string.app_card_open, card.app.name) + ". " + line) {
    MiniAppIcon(card.app.icon, 40.dp, tone = colors.surface)
    TwoLines(card.app.name, line, Modifier.weight(1f))
    lucide("bell")?.let { Icon(it, null, Modifier.size(18.dp), tint = colors.outline) }
  }
}

/**
 * The days a reminder rings on, as short names in the person's language ("lun, mié, vie"), or null when it rings every day.
 * 1 is Monday, as the server counts.
 */
internal fun daysText(days: List<Int>, locale: Locale): String? {
  val due = days.filter { it in 1..7 }.distinct().sorted()
  if (due.isEmpty() || due.size == 7) return null
  return due.joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.SHORT, locale).trimEnd('.') }
}

@Composable
private fun SearchCard(card: ChatCard.Search, modifier: Modifier) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  var open by rememberSaveable(card.query) { mutableStateOf(false) }
  val turn by animateFloatAsState(if (open) 90f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.disclosureOpenMillis, 0, EaseEmphasized), label = "chevron")
  val count = pluralStringResource(R.plurals.search_card_sources, card.sources.size, card.sources.size)
  Column(modifier.fillMaxWidth().clip(cardShape).background(colors.surfaceVariant.copy(alpha = 0.6f), cardShape)) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 64.dp).pressTone(cardShape, role = Role.Button) { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      IconTile("search")
      TwoLines(card.query.ifBlank { stringResource(R.string.search_card_title) }, stringResource(R.string.search_card_line, count), Modifier.weight(1f))
      lucide("chevron-right")?.let { Icon(it, null, Modifier.size(18.dp).rotate(turn), tint = colors.outline) }
    }
    // Where the answer came from opens in place, inside the card, and each page opens in the browser.
    Disclosure(open) {
      Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) { card.sources.forEach { SourceRow(it) } }
    }
  }
}

/**
 * The web searches of one answer in one card ([cardsShown]): how many and how many sources, opening in place to each search
 * with its sources, so a turn that searched three times shows one card, not three.
 */
@Composable
internal fun SearchesCard(searches: List<ChatCard.Search>, modifier: Modifier = Modifier) {
  val colors = MaterialTheme.colorScheme
  val motion = LocalMotion.current
  var open by rememberSaveable(searches.joinToString("\n") { it.query }) { mutableStateOf(false) }
  val turn by animateFloatAsState(if (open) 90f else 0f, motion.tweenOrSnap(LocalContainerMotion.current.disclosureOpenMillis, 0, EaseEmphasized), label = "chevron")
  val total = searches.sumOf { it.sources.size }
  val count = pluralStringResource(R.plurals.search_card_sources, total, total)
  Column(modifier.fillMaxWidth().testTag("searches").clip(cardShape).background(colors.surfaceVariant.copy(alpha = 0.6f), cardShape)) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 64.dp).pressTone(cardShape, role = Role.Button) { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      IconTile("search")
      TwoLines(pluralStringResource(R.plurals.search_cards_title, searches.size, searches.size), count, Modifier.weight(1f))
      lucide("chevron-right")?.let { Icon(it, null, Modifier.size(18.dp).rotate(turn), tint = colors.outline) }
    }
    Disclosure(open) {
      Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        searches.forEach { search ->
          Column {
            Text(search.query, Modifier.padding(start = 4.dp, top = 4.dp), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            search.sources.forEach { SourceRow(it) }
          }
        }
      }
    }
  }
}

@Composable
private fun SourceRow(source: Source) {
  val context = LocalContext.current
  val colors = MaterialTheme.colorScheme
  Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).pressTone(RoundedCornerShape(12.dp), role = Role.Button) {
      try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(source.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      } catch (_: ActivityNotFoundException) {
      }
    }.padding(horizontal = 4.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { lucide("globe")?.let { Icon(it, null, Modifier.size(16.dp), tint = colors.outline) } }
    Column(Modifier.weight(1f)) {
      FadingText(source.title, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
      Text(source.site, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
    lucide("external-link")?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.outline) }
  }
}
