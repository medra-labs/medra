package dev.medra.app.ui.alarms

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.alarm.ActionChoice
import dev.medra.app.alarm.Alarm
import dev.medra.app.alarm.AlarmAction
import dev.medra.app.alarm.MorningSpeech
import dev.medra.app.alarm.MusicApp
import dev.medra.app.alarm.Proposal
import dev.medra.app.alarm.RingMusicIntent
import dev.medra.app.alarm.actionAt
import dev.medra.app.alarm.byAgent
import dev.medra.app.alarm.canRemove
import dev.medra.app.alarm.canSave
import dev.medra.app.alarm.changed
import dev.medra.app.alarm.daysFrom
import dev.medra.app.alarm.hoursText
import dev.medra.app.alarm.musicAppArgs
import dev.medra.app.alarm.musicFileArgs
import dev.medra.app.alarm.nowEpoch
import dev.medra.app.alarm.offsetText
import dev.medra.app.alarm.ruleOf
import dev.medra.app.alarm.shownTime
import dev.medra.app.alarm.speechNorms
import dev.medra.app.alarm.toggleDay
import dev.medra.app.alarm.untilText
import dev.medra.app.alarm.withSpeech
import dev.medra.app.alarm.zoned
import dev.medra.app.settings.AlarmsSettings
import dev.medra.app.settings.AvatarState
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.EditorHeader
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.agents.AgentAvatar
import dev.medra.app.ui.components.FadingLines
import java.time.LocalDate
import kotlinx.coroutines.launch

/** Where the Despertador's screens are, one over another; Back goes down one. */
sealed interface AlarmPage {
  data object List : AlarmPage
  data class Detail(val id: String) : AlarmPage
  data class Editor(val id: String?) : AlarmPage
}

/**
 * The Despertador (docs/mockups/interactions/despertador.html): the alarms with the night above them, one alarm with its
 * clock dial, the editor (the time and the norms are each a block added or taken away), what can happen when it rings,
 * "Buenos días" and the agent proposing a change of norms. It opens from the Despertador app and from medra://alarms.
 */
@Composable
fun AlarmsHost(onBack: () -> Unit, modifier: Modifier = Modifier, open: String? = null) {
  val context = LocalContext.current
  val model: AlarmsModel = viewModel { AlarmsModel(context.applicationContext) }
  val state by model.state.collectAsStateWithLifecycle()
  val pages = remember { mutableStateListOf<AlarmPage>(AlarmPage.List).apply { if (open != null) add(AlarmPage.Detail(open)) } }
  LaunchedEffect(Unit) { model.load(); model.loadCatalogue() }
  val pop: () -> Unit = { if (pages.size > 1) pages.removeAt(pages.lastIndex) else onBack() }
  BackHandler(enabled = pages.size > 1) { pop() }
  Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    AnimatedContent(pages.last(), label = "alarms") { page ->
      when (page) {
        AlarmPage.List -> AlarmList(state, model, onOpen = { pages.add(AlarmPage.Detail(it)) }, onNew = { pages.add(AlarmPage.Editor(null)) }, onBack = onBack)
        is AlarmPage.Detail -> state.alarm(page.id)?.let { AlarmDetail(it, state, model, onBack = pop, onEdit = { pages.add(AlarmPage.Editor(page.id)) }) } ?: Spacer(Modifier.fillMaxSize())
        is AlarmPage.Editor -> AlarmEditor(state.alarm(page.id), state, model, onClose = pop, onDeleted = { pages.clear(); pages.add(AlarmPage.List) })
      }
    }
  }
}

private fun letters(text: String) = text.split(",").map { it.trim() }

@Composable
private fun Header(title: String, onBack: (() -> Unit)?, backIcon: String = "chevron-left", actions: @Composable () -> Unit = {}) {
  Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
    if (onBack != null) MedraButton(onClick = onBack, icon = backIcon, description = stringResource(R.string.alarms_back), variant = ButtonVariant.Ghost, size = ButtonSize.Icon)
    FadingLines(title, 1, Modifier.weight(1f).padding(start = if (onBack == null) 12.dp else 4.dp), style = MaterialTheme.typography.titleMedium)
    actions()
  }
}

/** "Mañana, viernes" or the day's name. */
@Composable
private fun whenText(forDay: String?): String {
  val days = daysFrom(LocalDate.now(), forDay) ?: return ""
  val day = runCatching { LocalDate.parse(forDay) }.getOrNull() ?: return ""
  val name = letters(stringResource(R.string.alarms_day_names)).getOrElse(day.dayOfWeek.value - 1) { "" }
  return when (days) {
    0L -> stringResource(R.string.alarms_when, stringResource(R.string.alarms_today), name)
    1L -> stringResource(R.string.alarms_when, stringResource(R.string.alarms_tomorrow), name)
    else -> name.replaceFirstChar { it.uppercase() }
  }
}

// --- 1 · Alarmas ----------------------------------------------------------------------------------------------------------

@Composable
private fun AlarmList(state: AlarmsState, model: AlarmsModel, onOpen: (String) -> Unit, onNew: () -> Unit, onBack: () -> Unit) {
  val settings = remember { AlarmsSettings() }
  Column(Modifier.fillMaxSize()) {
    Header(stringResource(R.string.alarms_title), null) {
      MedraButton(onClick = onNew, icon = "plus", description = stringResource(R.string.alarms_add), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("alarms-add"))
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      val list = state.list
      list?.night?.let { night -> NightLine(night.ringAtEpoch, night.nowEpoch ?: nowEpoch(), night.sleepMinutes, list.alarms.firstOrNull { it.id == night.nextAlarm }, settings) }
      if (list != null && list.alarms.isEmpty()) Text(stringResource(R.string.alarms_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
      list?.alarms?.forEach { a -> AlarmCard(a, list.decideAt, settings, onClick = { onOpen(a.id) }, onSwitch = { model.setOn(a, it) }) }
      state.failed?.let { FailedLine(it) }
    }
  }
}

@Composable
private fun FailedLine(message: String) {
  Text(if (message.isEmpty()) stringResource(R.string.alarms_unreached) else stringResource(R.string.alarms_refused, message), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun NightLine(ring: Long?, now: Long, sleepMinutes: Int?, alarm: Alarm?, settings: AlarmsSettings) {
  ring ?: return
  val until = untilText(now, ring) ?: return
  Column(Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp, end = 4.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
      val words = stringResource(R.string.alarms_rings_in, until)
      Text(words, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp), fontWeight = FontWeight.SemiBold)
      // How long the person would sleep if they went to bed now: only while the ring is within a night.
      (sleepMinutes ?: ((ring - now) / 60).toInt()).takeIf { it >= settings.sleepShownMinMinutes && it <= settings.sleepShownHours * 60 }?.let { Text(stringResource(R.string.alarms_would_sleep, hoursText(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    val hour = 3600L
    val from = (now / hour - 1) * hour
    val to = maxOf(ring + 2 * hour, from + settings.nightTrackHoursBefore * hour)
    // Hour labels that never overlap at the width the line has (nightTicks).
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
      val ticks = dev.medra.app.alarm.nightTicks(from, to, maxWidth.value, settings.nightLabelDp, java.time.ZoneId.systemDefault(), settings.nightLabelGapDp)
      NightTrack(from, to, now, ring, byAgent(alarm?.next), ticks, Modifier.padding(top = 10.dp), labelWidth = settings.nightLabelDp.dp)
    }
  }
}

@Composable
private fun AlarmCard(a: Alarm, decideAt: String, settings: AlarmsSettings, onClick: () -> Unit, onSwitch: (Boolean) -> Unit) {
  val off = !a.on || a.mode == "off"
  val time = shownTime(a)
  val agent = byAgent(a.next)
  val dayLetters = letters(stringResource(R.string.alarms_day_letters))
  Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp).testTag("alarm-card-${a.id}"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Row(Modifier.weight(1f).dimmed(off), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (time != null) {
          Text(time, style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp, fontWeight = FontWeight.Light, letterSpacing = (-1).sp), color = if (agent) agentTint() else MaterialTheme.colorScheme.onSurface)
          a.next?.base?.takeIf { it != time }?.let { Was(it, Modifier.padding(bottom = 6.dp)) }
        } else {
          Text(stringResource(R.string.alarms_no_time), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp, fontWeight = FontWeight.Light), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      CalmSwitch(a.on, onSwitch, a.name)
    }
    Row(Modifier.fillMaxWidth().dimmed(off), verticalAlignment = Alignment.CenterVertically) {
      val whenDay = a.next?.forDay?.let { whenText(it) }?.lowercase()
      val meta = if (!whenDay.isNullOrEmpty()) stringResource(R.string.alarms_name_when, a.name, whenDay) else a.name
      FadingLines(meta, 1, Modifier.weight(1f).padding(end = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      when {
        time == null -> Unit
        a.days.isEmpty() -> Text(stringResource(R.string.alarms_once), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> DayLetters(a.days, dayLetters)
      }
    }
    // While the agent has not decided, when it will goes on a line of its own, so nothing is cut against the name.
    if (time == null) FadingLines(stringResource(R.string.alarms_decided_at, a.next?.decidesAt ?: decideAt), 1, Modifier.dimmed(off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (a.mode == "shadow") a.shadow?.let { Text(stringResource(R.string.alarms_shadow_count, it.evenings, it.needed), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    val rule = a.next?.why ?: a.normLines.take(settings.cardRuleLines).joinToString(" ").takeIf { a.hasNorms }
    if (!rule.isNullOrBlank()) {
      Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
      Row(Modifier.dimmed(off), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AgentAvatar("alarm-clock", "alarm-clock", AvatarState.Idle, 18.dp, Modifier.padding(top = 1.dp))
        FadingLines(rule, 2, Modifier, style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
  }
}

// --- 2 · Una alarma ---------------------------------------------------------------------------------------------------

@Composable
private fun AlarmDetail(a: Alarm, state: AlarmsState, model: AlarmsModel, onBack: () -> Unit, onEdit: () -> Unit) {
  var menu by remember { mutableStateOf(false) }
  var talking by remember { mutableStateOf(false) }
  val time = shownTime(a)
  val agent = byAgent(a.next)
  val dayLetters = letters(stringResource(R.string.alarms_day_letters))
  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
      Header(a.name, onBack) {
        MedraButton(onClick = onEdit, icon = "pencil", description = stringResource(R.string.alarms_edit), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("alarm-edit"))
        Box {
          MedraButton(onClick = { menu = true }, icon = "ellipsis-vertical", description = stringResource(R.string.alarms_more), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("alarm-more"))
          DropdownMenu(menu, { menu = false }) {
            if (a.hasNorms) DropdownMenuItem({ Text(stringResource(R.string.alarms_talk)) }, { menu = false; talking = true }, Modifier.testTag("alarm-talk"))
            DropdownMenuItem({ Text(stringResource(R.string.alarms_edit)) }, { menu = false; onEdit() })
          }
        }
      }
      // The detail on a 4/8 dp grid (docs/DESIGN.md; NN/g, visual hierarchy and balance): 16 dp side margins shared with the
      // cards below, the big time first, and the dial second, as tall as the digits' capitals and centred on the time and
      // its days, so the page reads top to bottom with no heavy side.
      Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(whenText(a.next?.forDay), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(time ?: stringResource(R.string.alarms_no_time), style = MaterialTheme.typography.displayLarge.copy(fontSize = if (time != null) 76.sp else 40.sp, fontWeight = FontWeight.Light, letterSpacing = (-3).sp), color = if (agent) agentTint() else if (time == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = 1)
              val from = a.next?.base?.takeIf { it != time }
              Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (from != null) { Text(stringResource(R.string.alarms_from, "").trim(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant); Was(from) }
                if (time == null) Text(stringResource(R.string.alarms_decided_at, a.next?.decidesAt ?: state.list?.decideAt.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val days = if (a.days.isEmpty()) stringResource(R.string.alarms_once) else (1..7).filter { it in a.days }.joinToString(" ") { dayLetters.getOrElse(it - 1) { "" } }
                Text((if (from != null || time == null) "· " else "") + days, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
            ClockDial(time, 56.dp, stringResource(R.string.alarms_dial, time ?: "—"))
          }
        }
        a.next?.why?.takeIf { it.isNotBlank() }?.let { why ->
          Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AgentAvatar("alarm-clock", "alarm-clock", AvatarState.Idle, 22.dp)
            Text(why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        if (a.mode == "shadow") Text(stringResource(R.string.alarms_mode_shadow_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (a.hasNorms) {
          Block {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Text(stringResource(R.string.alarms_norms), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
              Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onEdit), contentAlignment = Alignment.Center) { Icn("pencil", 16.dp) }
            }
            a.normLines.forEach { line ->
              val used = a.next?.norm?.let { it.trim() == line } == true
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Bullet(used)
                Text(line, style = MaterialTheme.typography.bodyMedium, color = if (used) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
        Text(stringResource(R.string.alarms_on_ring), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Block(padding = 14.dp) {
          orderedActions(a.actions).forEachIndexed { i, action ->
            if (i > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
            ActionRow(action, a, at = actionAt(time, action.offsetMinutes), agent = agent)
          }
        }
        val skipped = a.next?.by == "skipped"
        MedraButton(onClick = { model.skip(a, undo = skipped) }, label = stringResource(if (skipped) R.string.alarms_unskip else if (daysFrom(LocalDate.now(), a.next?.forDay) == 1L) R.string.alarms_skip else R.string.alarms_skip_next), icon = "chevrons-right", variant = ButtonVariant.Tonal, modifier = Modifier.fillMaxWidth().testTag("alarm-skip"))
        state.failed?.let { FailedLine(it) }
      }
    }
    if (talking) TalkPanel(a, state, model, onClose = { talking = false; model.dropProposal() }, modifier = Modifier.align(Alignment.BottomCenter))
  }
}

/** One part of what happens when it rings: its icon, its name and detail, and its own time ([at]) or its offset. */
@Composable
private fun ActionRow(action: AlarmAction, alarm: Alarm, at: String?, agent: Boolean, trailing: @Composable (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
  val rule = ruleOf(action.kind)
  val label = action.label.ifBlank { defaultLabel(action.kind) }
  val detail = when {
    action.kind == "ring" -> stringResource(if (alarm.ring == "unless_confirmed" || alarm.actions.any { ruleOf(it.kind).confirms }) R.string.alarms_ring_unconfirmed else R.string.alarms_ring_always)
    else -> action.detail
  }
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Icn(rule.icon, 20.dp)
    Column(Modifier.weight(1f)) {
      FadingLines(label, 1, Modifier, style = MaterialTheme.typography.bodyMedium)
      if (detail.isNotBlank()) FadingLines(detail, 2, Modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (trailing != null) trailing()
    else {
      val shown = if (rule.onDismiss) stringResource(R.string.alarms_on_dismiss) else at ?: offsetText(action.offsetMinutes, stringResource(R.string.alarms_at_time))
      Text(shown, style = MaterialTheme.typography.bodySmall, color = if (agent && at != null) agentTint() else MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun defaultLabel(kind: String): String =
  when (kind) {
    "ring" -> stringResource(R.string.alarms_ring_label)
    "sound" -> stringResource(R.string.alarms_sound)
    "vibrate" -> stringResource(R.string.alarms_vibrate)
    "speech" -> stringResource(R.string.alarms_speech_title)
    "music_app" -> stringResource(R.string.alarms_music_app)
    "music_file" -> stringResource(R.string.alarms_music_file)
    else -> kind
  }

// --- 4 · Cambiar normas hablando ---------------------------------------------------------------------------------------

/**
 * The agent over the alarm, as the chat over the screen: what the person asks, the agent's sentence, and the norms after
 * the change with the added lines marked in violet and the removed ones struck through. Nothing is kept until Aplicar.
 */
@Composable
private fun TalkPanel(a: Alarm, state: AlarmsState, model: AlarmsModel, onClose: () -> Unit, modifier: Modifier = Modifier) {
  var text by remember { mutableStateOf("") }
  var asked by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  val agentName = stringResource(R.string.alarms_agent)
  Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).background(MaterialTheme.colorScheme.surfaceContainer).imePadding().padding(14.dp).testTag("alarm-talk-panel"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      AgentAvatar("alarm-clock", "alarm-clock", if (state.talking) AvatarState.Working else AvatarState.Idle, 28.dp)
      Text(agentName, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
      MedraButton(onClick = onClose, icon = "x", description = stringResource(R.string.alarms_talk_close), variant = ButtonVariant.Ghost, size = ButtonSize.Icon)
    }
    asked?.let { Text(it, Modifier.align(Alignment.End).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium) }
    if (state.talking) Text(stringResource(R.string.alarms_talk_thinking), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    state.proposal?.let { p -> ProposalCard(p, a, onChange = { text = asked.orEmpty(); model.dropProposal() }, onApply = { scope.launch { if (model.apply(p)) onClose() } }) }
    state.failed?.let { FailedLine(it) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.surface).heightIn(min = 50.dp).padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.weight(1f)) {
        if (text.isEmpty()) Text(stringResource(R.string.alarms_talk_field, agentName), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        BasicTextField(text, { text = it }, Modifier.fillMaxWidth().testTag("alarm-talk-field"), textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface))
      }
      MedraButton(onClick = { asked = text; model.talk(a, text); text = "" }, icon = "arrow-up", description = stringResource(R.string.alarms_talk_send), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, enabled = text.isNotBlank() && !state.talking, modifier = Modifier.testTag("alarm-talk-send"))
    }
  }
}

@Composable
private fun ProposalCard(p: Proposal, a: Alarm, onChange: () -> Unit, onApply: () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Text(p.said, style = MaterialTheme.typography.bodyMedium)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.background).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(stringResource(R.string.alarms_talk_norms_of, a.name), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      p.lines.filter { it.op != "keep" }.forEach { line ->
        Row(Modifier.heightIn(min = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Box(Modifier.width(2.dp).height(36.dp).background(if (line.op == "add") MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline))
          Text(line.text, style = MaterialTheme.typography.bodyMedium.copy(textDecoration = if (line.op == "remove") androidx.compose.ui.text.style.TextDecoration.LineThrough else null), color = if (line.op == "remove") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        }
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      MedraButton(onClick = onChange, label = stringResource(R.string.alarms_talk_change), variant = ButtonVariant.Tonal, modifier = Modifier.weight(1f))
      MedraButton(onClick = onApply, label = stringResource(R.string.alarms_talk_apply), variant = ButtonVariant.Solid, modifier = Modifier.weight(1f).testTag("alarm-talk-apply"))
    }
  }
}

// --- 3 · Nueva o editar -----------------------------------------------------------------------------------------------

private sealed interface EditorPane {
  data object Main : EditorPane
  data object Picker : EditorPane
  data class Speech(val index: Int) : EditorPane
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlarmEditor(original: Alarm?, state: AlarmsState, model: AlarmsModel, onClose: () -> Unit, onDeleted: () -> Unit) {
  val unnamed = stringResource(R.string.alarms_unnamed)
  var draft by remember(original?.id) { mutableStateOf(original?.copy(actions = orderedActions(original.actions)) ?: newAlarm(unnamed)) }
  var pane by remember { mutableStateOf<EditorPane>(EditorPane.Main) }
  var picking by remember { mutableStateOf(false) }
  var offsetFor by remember { mutableStateOf<Int?>(null) }
  var menu by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  BackHandler(enabled = pane != EditorPane.Main) { pane = EditorPane.Main }
  when (val p = pane) {
    EditorPane.Picker -> { ActionPicker(state, onBack = { pane = EditorPane.Main }, onPick = { choice, offset -> draft = addAction(draft, choice, offset); pane = EditorPane.Main }); return }
    is EditorPane.Speech -> {
      val action = orderedActions(draft.actions).getOrNull(p.index)
      if (action != null) { SpeechScreen(action, draft, state, model, onBack = { pane = EditorPane.Main }, onChange = { draft = replaceAction(draft, p.index, it) }); return }
      pane = EditorPane.Main
    }
    EditorPane.Main -> Unit
  }
  val dayLetters = letters(stringResource(R.string.alarms_day_letters))
  val dayNames = letters(stringResource(R.string.alarms_day_names))
  Column(Modifier.fillMaxSize()) {
    Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
      EditorHeader(changed = canSave(draft) && changed(original?.let { it.copy(actions = orderedActions(it.actions)) }, draft), onSave = { model.save(draft)?.let { onClose(); true } ?: false }, onClose = onClose, title = null, tag = "alarm-editor")
      Row(Modifier.padding(start = 52.dp, end = 52.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(draft.name, { draft = draft.copy(name = it) }, Modifier.weight(1f).testTag("alarm-name"), singleLine = true, textStyle = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface))
      }
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      if (draft.time != null) {
        Block {
          BlockHead(stringResource(R.string.alarms_time)) { draft = draft.copy(time = null) }
          Text(draft.time!!, Modifier.clickable { picking = true }.testTag("alarm-time"), style = MaterialTheme.typography.displayMedium.copy(fontSize = 52.sp, fontWeight = FontWeight.Light, letterSpacing = (-1.6).sp))
        }
      } else AddRow(stringResource(R.string.alarms_add_time), { picking = true }, Modifier.testTag("alarm-add-time"))
      if (draft.norms != null) {
        Block {
          BlockHead(stringResource(R.string.alarms_norms)) { draft = draft.copy(norms = null) }
          Box {
            if (draft.norms!!.isEmpty()) Text(stringResource(R.string.alarms_norms_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            BasicTextField(draft.norms!!, { draft = draft.copy(norms = it) }, Modifier.fillMaxWidth().heightIn(min = 72.dp).testTag("alarm-norms"), textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, lineHeight = 21.sp), cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface))
          }
        }
      } else AddRow(stringResource(R.string.alarms_add_norms), { draft = draft.copy(norms = "") }, Modifier.testTag("alarm-add-norms"))
      DayChips(draft.days, dayLetters, dayNames, { draft = draft.copy(days = toggleDay(draft.days, it)) })
      Text(stringResource(R.string.alarms_on_ring), Modifier.padding(start = 4.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Block {
        orderedActions(draft.actions).forEachIndexed { i, action ->
          if (i > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
          val removable = canRemove(action)
          ActionRow(
            action, draft, at = null, agent = false,
            onClick = when {
              action.kind == "speech" -> { { pane = EditorPane.Speech(i) } }
              hasOffset(action) -> { { offsetFor = i } }
              else -> null
            },
            trailing = {
              Row(verticalAlignment = Alignment.CenterVertically) {
                val shown = if (ruleOf(action.kind).onDismiss) stringResource(R.string.alarms_on_dismiss) else offsetText(action.offsetMinutes, stringResource(R.string.alarms_at_time))
                Text(shown, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (removable) MedraButton(onClick = { draft = removeAction(draft, i) }, icon = "x", description = stringResource(R.string.alarms_remove_action, action.label.ifBlank { action.kind }), variant = ButtonVariant.Ghost, size = ButtonSize.Icon)
              }
            },
          )
        }
      }
      if (draft.actions.any { it.kind == "ring" }) Text(stringResource(R.string.alarms_ring_fixed), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      AddRow(stringResource(R.string.alarms_add_action), { pane = EditorPane.Picker }, Modifier.testTag("alarm-add-action"))
      // How it works is the last, quiet thing: off, in trial (nothing fires, Medra writes down what it would do) or on.
      Text(stringResource(R.string.alarms_mode), Modifier.padding(start = 4.dp, top = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      ModeChoice(draft.mode) { draft = draft.copy(mode = it) }
      if (draft.mode == "shadow") Text(stringResource(R.string.alarms_mode_shadow_hint), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (original != null) {
        Box {
          MedraButton(onClick = { menu = true }, label = stringResource(R.string.alarms_delete), icon = "trash-2", variant = ButtonVariant.Ghost, modifier = Modifier.testTag("alarm-delete"))
          DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.alarms_delete), color = MaterialTheme.colorScheme.error) }, { menu = false; scope.launch { if (model.delete(original.id)) onDeleted() } }, Modifier.testTag("alarm-delete-confirm"))
          }
        }
      }
      state.failed?.let { FailedLine(it) }
    }
  }
  if (picking) {
    val (h, m) = (draft.time ?: "07:00").split(":").map { it.toInt() }
    val st = rememberTimePickerState(h, m, is24Hour = true)
    var mode by remember { mutableStateOf(TimePickerDisplayMode.Picker) }
    TimePickerDialog(
      onDismissRequest = { picking = false },
      confirmButton = { TextButton({ picking = false; draft = draft.copy(time = "%02d:%02d".format(st.hour, st.minute)) }, Modifier.testTag("alarm-time-done")) { Text(stringResource(R.string.done)) } },
      title = { TimePickerDialogDefaults.Title(displayMode = mode) },
      modeToggleButton = { TimePickerDialogDefaults.DisplayModeToggle(onDisplayModeChange = { mode = if (mode == TimePickerDisplayMode.Picker) TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker }, displayMode = mode) },
      dismissButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } },
    ) { if (mode == TimePickerDisplayMode.Picker) TimePicker(st) else TimeInput(st) }
  }
  offsetFor?.let { i -> OffsetDialog(onDismiss = { offsetFor = null }, onPick = { draft = moveAction(draft, i, it); offsetFor = null }) }
}

@Composable
private fun BlockHead(title: String, onRemove: () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onRemove), contentAlignment = Alignment.Center) { Icn("x", 16.dp) }
  }
}

@Composable
private fun ModeChoice(mode: String, onChoose: (String) -> Unit) {
  val options = listOf("off" to R.string.alarms_mode_off, "shadow" to R.string.alarms_mode_shadow, "active" to R.string.alarms_mode_active)
  Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)).background(MaterialTheme.colorScheme.surface).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    options.forEach { (key, words) ->
      val on = key == mode
      Box(
        Modifier.weight(1f).clip(RoundedCornerShape(999.dp)).then(if (on) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh) else Modifier).clickable { onChoose(key) }.padding(vertical = 9.dp).testTag("alarm-mode-$key"),
        contentAlignment = Alignment.Center,
      ) { Text(stringResource(words), style = MaterialTheme.typography.bodySmall, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) }
    }
  }
}

@Composable
private fun OffsetDialog(onDismiss: () -> Unit, onPick: (Int) -> Unit) {
  val offsets = remember { AlarmsSettings().offsets }
  Dialog(onDismissRequest = onDismiss) {
    Column(Modifier.clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 12.dp)) {
      Text(stringResource(R.string.alarms_when_title), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleSmall)
      offsets.forEach { o ->
        Text(offsetText(o, stringResource(R.string.alarms_at_time)), Modifier.fillMaxWidth().clickable { onPick(o) }.padding(horizontal = 20.dp, vertical = 12.dp).testTag("alarm-offset-$o"), style = MaterialTheme.typography.bodyMedium)
      }
    }
  }
}

// --- 3b · Añadir algo al sonar ----------------------------------------------------------------------------------------

@Composable
private fun ActionPicker(state: AlarmsState, onBack: () -> Unit, onPick: (ActionChoice, Int) -> Unit) {
  val context = LocalContext.current
  val apps = remember { RingMusicIntent.installed(context) }
  var pending by remember { mutableStateOf<ActionChoice?>(null) }
  var musicOpen by remember { mutableStateOf(false) }
  val fileLabel = stringResource(R.string.alarms_music_file)
  val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) {
      runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
      val title = uri.lastPathSegment?.substringAfterLast('/') ?: fileLabel
      pending = ActionChoice("music_file", title, fileLabel, musicFileArgs(uri.toString(), title))
    }
  }
  val choose: (ActionChoice) -> Unit = { c ->
    when {
      c.kind == "music_app" -> musicOpen = true
      c.kind == "music_file" -> file.launch(arrayOf("audio/*"))
      ruleOf(c.kind).onDismiss -> onPick(c.copy(label = c.label.ifBlank { context.getString(R.string.alarms_speech_title) }), 0)
      else -> pending = c
    }
  }
  Column(Modifier.fillMaxSize()) {
    Header(stringResource(R.string.alarms_on_ring), onBack)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      val groups = state.catalogue?.groups.orEmpty().sortedBy { dev.medra.app.alarm.GROUP_ORDER.indexOf(it.key).let { i -> if (i < 0) 99 else i } }
      groups.forEach { g ->
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp)) {
          Text(groupName(g.key), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          if (g.key == "home_assistant" || g.key == "tv") Text(stringResource(if (g.connected) R.string.alarms_connected else R.string.alarms_not_connected), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Block {
          if (g.items.isEmpty()) Text(stringResource(R.string.alarms_nothing_here), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          g.items.forEachIndexed { i, item ->
            if (i > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
            val detail = if (item.kind == "music_app") (if (apps.isEmpty()) stringResource(R.string.alarms_music_app_none) else stringResource(R.string.alarms_music_app_detail, apps.take(3).joinToString(", ") { it.name } + if (apps.size > 3) "…" else "")) else item.detail
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = item.kind != "music_app" || apps.isNotEmpty()) { choose(item) }.testTag("alarm-pick-${item.kind}-$i"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              Icn(ruleOf(item.kind).icon)
              Column(Modifier.weight(1f)) {
                Text(item.label.ifBlank { defaultLabel(item.kind) }, style = MaterialTheme.typography.bodyMedium)
                if (detail.isNotBlank()) FadingLines(detail, 2, Modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              Icn("plus", 18.dp)
            }
          }
        }
      }
      state.failed?.let { FailedLine(it) }
    }
  }
  if (musicOpen) MusicDialog(apps, onDismiss = { musicOpen = false }) { app, query -> musicOpen = false; pending = ActionChoice("music_app", app.name, query, musicAppArgs(app, query)) }
  pending?.let { c -> OffsetDialog(onDismiss = { pending = null }, onPick = { onPick(c, it); pending = null }) }
}

@Composable
private fun groupName(key: String): String =
  when (key) {
    "phone" -> stringResource(R.string.alarms_group_phone)
    "home_assistant" -> stringResource(R.string.alarms_group_home_assistant)
    "tv" -> stringResource(R.string.alarms_group_tv)
    "medra" -> stringResource(R.string.alarms_group_medra)
    "music" -> stringResource(R.string.alarms_group_music)
    else -> key
  }

@Composable
private fun MusicDialog(apps: List<MusicApp>, onDismiss: () -> Unit, onPick: (MusicApp, String) -> Unit) {
  var chosen by remember { mutableStateOf(apps.firstOrNull()) }
  var query by remember { mutableStateOf("") }
  Dialog(onDismissRequest = onDismiss) {
    Column(Modifier.clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(stringResource(R.string.alarms_which_app), style = MaterialTheme.typography.titleSmall)
      apps.forEach { app ->
        val on = app == chosen
        Text(app.name, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).then(if (on) Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh) else Modifier).clickable { chosen = app }.padding(horizontal = 12.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal)
      }
      Text(stringResource(R.string.alarms_music_what), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).padding(12.dp)) {
        if (query.isEmpty()) Text(stringResource(R.string.alarms_music_what_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        BasicTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface))
      }
      MedraButton(onClick = { chosen?.let { onPick(it, query) } }, label = stringResource(R.string.alarms_add_it), enabled = chosen != null, modifier = Modifier.fillMaxWidth())
    }
  }
}

// --- Buenos días -------------------------------------------------------------------------------------------------------

/**
 * "Buenos días": the words the agent writes and says when the alarm is dismissed. Its own norms, edited like the alarm's
 * and kept with it, the voices it is said with in the order they are tried, and Probar to hear it now.
 */
@Composable
private fun SpeechScreen(action: AlarmAction, alarm: Alarm, state: AlarmsState, model: AlarmsModel, onBack: () -> Unit, onChange: (AlarmAction) -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var norms by remember(action.id) { mutableStateOf(speechNorms(action)) }
  var trying by remember { mutableStateOf(false) }
  var heard by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(norms) { onChange(withSpeech(action, norms, action.arg("voice"))) }
  Column(Modifier.fillMaxSize()) {
    Header(stringResource(R.string.alarms_speech_title), onBack)
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      Text(stringResource(R.string.alarms_speech_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Block {
        Text(stringResource(R.string.alarms_norms), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
          if (norms.isEmpty()) Text(stringResource(R.string.alarms_speech_norms_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
          BasicTextField(norms, { norms = it }, Modifier.fillMaxWidth().heightIn(min = 96.dp).testTag("speech-norms"), textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, lineHeight = 21.sp), cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface))
        }
      }
      Block {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          Icn("audio-lines")
          Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.alarms_voice), style = MaterialTheme.typography.bodyMedium)
            val voices = state.voices
            val chain = voices?.chain.orEmpty().filter { voices?.available?.get(it) != false }.map { voiceName(it) }
            Text(if (chain.isEmpty()) stringResource(R.string.alarms_voice_phone) else chain.joinToString(" → "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      MedraButton(
        onClick = {
          if (alarm.id.isEmpty()) return@MedraButton
          trying = true
          scope.launch {
            val got = model.trySpeech(alarm)
            heard = got?.text?.takeIf { it.isNotBlank() } ?: context.getString(R.string.alarms_speech_none)
            got?.let { MorningSpeech.say(context.applicationContext, it.copy(spokenOn = "phone")) }
            trying = false
          }
        },
        label = stringResource(if (trying) R.string.alarms_speech_trying else R.string.alarms_speech_try),
        icon = "play",
        variant = ButtonVariant.Tonal,
        enabled = !trying && alarm.id.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().testTag("speech-try"),
      )
      if (alarm.id.isEmpty()) Text(stringResource(R.string.alarms_speech_save_first), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      heard?.let { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { AgentAvatar("alarm-clock", "alarm-clock", AvatarState.Idle, 22.dp); Text(it, style = MaterialTheme.typography.bodyMedium) } }
    }
  }
}

@Composable
private fun voiceName(key: String): String =
  when (key) {
    "elevenlabs" -> "ElevenLabs"
    "edge" -> stringResource(R.string.alarms_voice_edge)
    "phone" -> stringResource(R.string.alarms_voice_phone)
    else -> key
  }
