package dev.medra.app.ui.learning

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.ui.components.FoldedGroup
import dev.medra.app.data.KnownItem
import dev.medra.app.data.KnownSection
import dev.medra.app.settings.RemovalKind
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.EditorHeader
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.actions.Removals
import dev.medra.app.ui.actions.removalPlan
import dev.medra.app.ui.agents.whenText
import dev.medra.app.ui.home.FadeSlider
import dev.medra.app.ui.motion.ElasticEase
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.lucide
import kotlinx.coroutines.launch

/**
 * The sections of `GET /memory/about` (docs/plans/phase-1-memory.md, batch 3): what Medra learned, the person's places,
 * their preferences, their notes and what is proposed, each item with where it came from and while it held, and the
 * actions it offers now, each done the way [memoryAction] says. What stopped holding waits under "Historial", struck through,
 * with a way back.
 */
@Composable
fun KnownSections(
  state: LearningState,
  model: LearningViewModel,
  removals: Removals,
  onNote: (String) -> Unit,
  onNotes: () -> Unit,
  onPreferences: () -> Unit,
  onConversation: (id: String, agent: String?) -> Unit = { _, _ -> },
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var editing by rememberSaveable { mutableStateOf<String?>(null) }
  val forgottenKinds = state.learning?.forgottenKinds.orEmpty()

  /** A proposal answered: it leaves the screen with Undo, and the answer is sent once the Undo is over. */
  fun answer(item: KnownItem, removal: RemovalKind, answer: String, shown: String, text: String? = null) {
    val plan = removalPlan(removal, removals.settings)
    removals.remove(removal, context.getString(plan.words, shown), plan.detail?.let { context.getString(it) }, hide = { model.hideItem(item) }, restore = { model.showItem(item) }) { model.decide(item, answer, text) }
  }

  fun perform(item: KnownItem, name: String, action: MemoryAction, shown: String) {
    when (action) {
      is MemoryAction.Edit -> editing = item.key
      is MemoryAction.Elsewhere -> onPreferences()
      // A dimension's proposal is named by its id, so the answer is checked against the one shown.
      is MemoryAction.Now -> scope.launch { model.act(item, name, value = if (item.kind == Known.DIMENSION && name != Known.FORGET) dimensionShown(item)?.proposal?.id else null) }
      is MemoryAction.Slide -> Unit
      is MemoryAction.Remove -> {
        val plan = removalPlan(action.removal, removals.settings)
        removals.remove(action.removal, context.getString(plan.words, shown), plan.detail?.let { context.getString(it) }, hide = { model.hideItem(item) }, restore = { model.showItem(item) }) { model.act(item, name) }
      }
      is MemoryAction.Decide -> answer(item, action.removal, action.answer, shown)
    }
  }

  @Composable
  fun Items(items: List<KnownItem>) {
    items.forEach { item ->
      key(item.key) {
        if (editing == item.key && item.kind == Known.NOTE_PROPOSAL) {
          // Edited and accepted: the person's words go with the accept, under the same Undo as any answer.
          KnownEditor(item, onSave = { text -> editing = null; answer(item, RemovalKind.ProposalAccepted, Known.ACCEPT, oneSpaced(text), oneSpaced(text)); true }, onClose = { editing = null })
        } else if (editing == item.key) {
          KnownEditor(item, onSave = { text -> model.act(item, Known.CORRECT, text.trim()).also { if (it) editing = null } }, onClose = { editing = null })
        } else if (item.kind == Known.NOTE_PROPOSAL) {
          proposalShown(item)?.let { shown -> ProposalRow(item, shown, onConversation) { name, action -> perform(item, name, action, shown.new ?: shown.old ?: item.text) } }
        } else if (item.kind == Known.DIMENSION) {
          DimensionRow(item, onSlide = { value -> scope.launch { model.act(item, Known.CORRECT, value = sliderValue(value)) } }) { name, action -> perform(item, name, action, item.text) }
        } else if (placeAsks(item)) {
          val shown = shownText(item)
          PlaceQuestion(item, shown, onChoice = { choice -> scope.launch { model.act(item, Known.CORRECT, value = choice.ref) } }) { name, action -> perform(item, name, action, shown) }
        } else {
          val shown = shownText(item)
          KnownRow(item, shown) { name, action -> perform(item, name, action, shown) }
        }
      }
    }
  }

  val features by dev.medra.app.features.Features.states.collectAsState()
  for (section in dev.medra.app.features.knownShown(state.known, features)) {
    val (holding, history) = holdingAndHistory(section.items)
    val forgottenHere = if (section.id == "facts") forgottenKinds else emptyList()
    if (holding.isEmpty() && history.isEmpty() && forgottenHere.isEmpty()) continue
    // Each section is folded with its count; its rows are a tap away.
    FoldedGroup("known-${section.id}", section.title, holding.size, Modifier.padding(top = 8.dp)) {
    when (section.id) {
      // Facts by kind, as before: each kind can be forgotten whole, and a forgotten kind can be learned again.
      "facts" -> for ((kind, _) in FACT_KINDS) {
        val facts = holding.filter { it.says("fact") == kind }
        val forgotten = kind in forgottenHere
        if (facts.isEmpty() && !forgotten) continue
        val kindName = stringResource(factKindName(kind))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(kindName, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          if (facts.isNotEmpty()) {
            val plan = removalPlan(RemovalKind.FactKind, removals.settings)
            val title = stringResource(plan.words, kindName)
            val detail = plan.detail?.let { stringResource(it) }
            MedraButton(
              { removals.remove(RemovalKind.FactKind, title, detail, hide = { model.hideKind(kind) }, restore = { model.restoreKind(kind) }) { model.forgetKind(kind) } },
              icon = "eraser",
              description = stringResource(R.string.learning_forget_all_label, kindName),
              variant = ButtonVariant.Ghost,
              size = ButtonSize.Icon,
              modifier = Modifier.testTag("forget-kind-$kind"),
            )
          }
        }
        KnownCard(Modifier.testTag("known-facts-$kind")) {
          if (forgotten) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              Text(stringResource(R.string.learning_kind_forgotten), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              MedraButton({ model.allowKind(kind) }, label = stringResource(R.string.learning_allow_again), variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("allow-kind-$kind"))
            }
          }
          Items(facts)
        }
      }
      // Lines by note: the note's name opens it whole, to write, rename or delete it.
      "notes" -> holding.groupBy { it.says("note").orEmpty() }.forEach { (note, lines) ->
        NoteTitle(note, lines.first().says("group_title")) { onNote(note) }
        KnownCard(Modifier.testTag("known-note-$note")) { Items(lines) }
      }
      else -> if (holding.isNotEmpty()) KnownCard(Modifier.testTag("known-${section.id}")) { Items(holding) }
    }
    if (history.isNotEmpty()) History(section, history) { Items(it) }
    }
  }
  // Notes are written, renamed and started where they are kept.
  KnownCard(Modifier.padding(top = 16.dp)) {
    Row(
      Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).pressTone(RoundedCornerShape(16.dp), role = Role.Button, onClick = onNotes).padding(horizontal = 14.dp, vertical = 10.dp).testTag("known-open-notes"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      lucide("notebook-text")?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
      Text(stringResource(R.string.known_open_notes), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
      lucide("chevron-right")?.let { Icon(it, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
  }
}

/** An item's words as the person reads them: its text, or for a place without a name, what Medra guesses it is. */
@Composable
private fun shownText(item: KnownItem): String = if (item.kind == Known.PLACE) placeName(item)?.let { stringResource(it) } ?: item.text else item.text

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) {
  Text(text, modifier.padding(start = 8.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun KnownCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(vertical = 6.dp).animateContentSize(tween(300, easing = ElasticEase.Out))) { content() }
}

@Composable
private fun NoteTitle(note: String, group: String?, onOpen: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button, onClick = onOpen).padding(horizontal = 8.dp).testTag("known-note-open-$note"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(note, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium))
    group?.takeIf { it.isNotBlank() }?.let { Meta(it) }
    lucide("chevron-right")?.let { Icon(it, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

/** What stopped holding in a section, closed until the person opens it. */
@Composable
private fun History(section: KnownSection, items: List<KnownItem>, content: @Composable (List<KnownItem>) -> Unit) {
  var open by rememberSaveable(section.id) { mutableStateOf(false) }
  Row(
    Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { open = !open }.padding(horizontal = 8.dp).testTag("known-history-${section.id}"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    lucide("history")?.let { Icon(it, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    Text(stringResource(R.string.known_history, items.size), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    lucide(if (open) "chevron-up" else "chevron-down")?.let { Icon(it, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
  if (open) KnownCard { content(items) }
}

/**
 * One item in one line: its words, and its actions. A tap on the words opens it in place, whole, with where it came from and
 * while it held (or, for a place, who named it and how often it is visited); another tap folds it.
 */
@Composable
private fun KnownRow(item: KnownItem, shown: String, onAction: (String, MemoryAction) -> Unit) {
  val gone = item.state == Known.INVALIDATED
  val heading = item.says("heading") == "true"
  var open by rememberSaveable(item.key) { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 6.dp, end = 4.dp, top = 2.dp, bottom = 2.dp).testTag("known-${item.kind}-${item.id}"), verticalAlignment = Alignment.CenterVertically) {
    Column(
      Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).pressTone(RoundedCornerShape(12.dp), role = Role.Button) { open = !open }.padding(horizontal = 8.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      val style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (heading) FontWeight.SemiBold else null, textDecoration = if (gone) TextDecoration.LineThrough else null)
      val ink = if (gone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
      if (open) Text(shown, style = style, color = ink) else dev.medra.app.ui.components.FadingText(shown, style = style, color = ink)
      val parts = metaOf(item)
      if (open && parts.isNotEmpty()) Meta(parts.joinToString(" · "))
    }
    for ((name, action) in actionsOf(item)) {
      MedraButton({ onAction(name, action) }, icon = action.icon, description = stringResource(action.label), variant = ButtonVariant.Ghost, size = ButtonSize.Icon, modifier = Modifier.testTag("known-$name-${item.kind}-${item.id}"))
    }
  }
}

/**
 * A change proposed for the person's notes: what it does and to which note, the line it changes struck through and the one
 * it would write, why, a quiet line when part of it came from something read outside, the conversation it came from (which
 * opens), and the person's answers, each the way [memoryAction] says.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProposalRow(item: KnownItem, shown: ProposalShown, onConversation: (String, String?) -> Unit, onAction: (String, MemoryAction) -> Unit) {
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 6.dp).testTag("known-${item.kind}-${item.id}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(listOf(stringResource(shown.op), shown.note).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = colors.onSurfaceVariant)
    shown.old?.let { Text(it, style = MaterialTheme.typography.bodyLarge.copy(textDecoration = TextDecoration.LineThrough), color = colors.onSurfaceVariant) }
    shown.new?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface) }
    shown.reason?.let { Meta(it) }
    if (shown.untrusted) Meta(stringResource(R.string.proposal_untrusted), Modifier.testTag("known-untrusted-${item.id}"))
    val from = stringResource(R.string.known_origin_conversation)
    val conversation = shown.conversation
    if (conversation != null) {
      Row(
        Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp)).pressTone(RoundedCornerShape(10.dp), role = Role.Button) { onConversation(conversation, shown.agent) }.testTag("known-proposal-origin-${item.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Meta(item.validFrom?.let { "$from · ${whenText(it)}" } ?: from)
        lucide("chevron-right")?.let { Icon(it, null, Modifier.size(12.dp), tint = colors.onSurfaceVariant) }
      }
    } else {
      Meta(listOfNotNull(originWords(item.origin)?.let { (w, n) -> if (n != null) stringResource(w, n) else stringResource(w) }, item.validFrom?.let { whenText(it) }).joinToString(" · "))
    }
    FlowRow(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      for ((name, action) in actionsOf(item)) {
        MedraButton(
          { onAction(name, action) },
          label = stringResource(action.label),
          icon = action.icon,
          variant = if (name == Known.ACCEPT) ButtonVariant.Tonal else ButtonVariant.Ghost,
          size = ButtonSize.Sm,
          modifier = Modifier.testTag("known-$name-${item.kind}-${item.id}"),
        )
      }
    }
  }
}

/**
 * A place Medra asks about, without interrupting: what it guesses, how often the person goes, its best options to tap, and
 * the person's own name, "not a place" or forget, each the way [memoryAction] says.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceQuestion(item: KnownItem, shown: String, onChoice: (PlaceChoice) -> Unit, onAction: (String, MemoryAction) -> Unit) {
  val colors = MaterialTheme.colorScheme
  val choices = placeChoices(item)
  Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 6.dp).testTag("known-place-question-${item.id}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(R.string.place_question), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium), color = colors.onSurfaceVariant)
    Text(shown, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
    val parts = metaOf(item)
    if (parts.isNotEmpty()) Meta(parts.joinToString(" · "))
    FlowRow(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      for (choice in choices) {
        MedraButton({ onChoice(choice) }, label = choice.name, variant = ButtonVariant.Tonal, size = ButtonSize.Sm, modifier = Modifier.testTag("known-place-choice-${item.id}-${choice.ref}"))
      }
      for ((name, action) in actionsOf(item)) {
        // With options to tap, the person's own words are "another name".
        val label = if (name == Known.CORRECT && choices.isNotEmpty()) R.string.place_other else action.label
        MedraButton({ onAction(name, action) }, label = stringResource(label), icon = action.icon, variant = ButtonVariant.Ghost, size = ButtonSize.Sm, modifier = Modifier.testTag("known-$name-${item.kind}-${item.id}"))
      }
    }
  }
}

/**
 * A dimension of the learned form: its name, whose value it is and how sure, a slider that makes the value the person's
 * when let go, the words of each end, why it stands there, in which contexts, and a large change learning proposes with
 * its two answers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DimensionRow(item: KnownItem, onSlide: (Float) -> Unit, onAction: (String, MemoryAction) -> Unit) {
  val shown = dimensionShown(item) ?: return
  val colors = MaterialTheme.colorScheme
  Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 6.dp).testTag("known-dimension-${item.id}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(item.text, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
    val whose = when (shown.source) {
      "person" -> stringResource(R.string.dimension_by_you)
      "profile" -> stringResource(R.string.dimension_profile, shown.profile.orEmpty())
      "learned" -> percent(shown.confidence)?.let { stringResource(R.string.dimension_learned, it) } ?: stringResource(R.string.known_origin_signal)
      else -> stringResource(if (shown.proposal != null) R.string.dimension_proposed else R.string.dimension_unknown)
    }
    Meta(whose)
    FadeSlider(item.text, (shown.value ?: 0.5).toFloat(), 0f..1f, key = "${item.key}:${shown.value}", onPreview = {}, labelShown = false, onDone = onSlide)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Meta(shown.low)
      Meta(shown.high)
    }
    shown.why.forEach { Meta(it) }
    val everywhere = stringResource(R.string.dimension_everywhere)
    shown.contexts.forEach { c ->
      val value = c.value ?: return@forEach
      val (end, pct) = leaning(value, shown)
      Meta(stringResource(R.string.dimension_context, c.where.ifBlank { everywhere }, end, pct))
    }
    val proposal = shown.proposal?.takeIf { Known.ACCEPT in item.actions }
    if (proposal != null) {
      val (end, pct) = leaning(proposal.value, shown)
      Text(stringResource(R.string.dimension_proposal, end, pct, proposal.where.ifBlank { everywhere }), Modifier.testTag("known-dimension-proposal-${item.id}"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
    }
    val buttons = actionsOf(item).filterNot { it.second is MemoryAction.Slide }
    if (buttons.isNotEmpty()) {
      FlowRow(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((name, action) in buttons) {
          MedraButton(
            { onAction(name, action) },
            label = stringResource(action.label),
            icon = action.icon,
            variant = if (name == Known.ACCEPT) ButtonVariant.Tonal else ButtonVariant.Ghost,
            size = ButtonSize.Sm,
            modifier = Modifier.testTag("known-$name-${item.kind}-${item.id}"),
          )
        }
      }
    }
  }
}

@Composable
private fun metaOf(item: KnownItem): List<String> = buildList {
  if (item.kind == Known.PLACE) {
    add(stringResource(placeStatus(item)))
    if (item.text.isBlank()) item.context["options"]?.let { o -> (o as? kotlinx.serialization.json.JsonArray)?.firstOrNull()?.let { add(stringResource(R.string.place_maybe, (it as kotlinx.serialization.json.JsonPrimitive).content)) } }
    item.says("visits")?.toIntOrNull()?.let { add(stringResource(R.string.place_visits, it)) }
    return@buildList
  }
  // A fact says where it came from in its own words ("de 12 noches"); the rest by their origin.
  val from = item.says("from")?.takeIf { item.kind == Known.FACT && it.isNotBlank() }
  if (item.says("corrected") == "true") add(stringResource(R.string.learning_corrected))
  else if (from != null) add(from)
  else originWords(item.origin)?.let { (words, name) -> add(if (name != null) stringResource(words, name) else stringResource(words)) }
  item.says("reason")?.takeIf { item.kind == Known.PROPOSED || item.kind == Known.NOTE_PROPOSAL || item.state == Known.INVALIDATED }?.let { add(it) }
  if (item.state == Known.WAITING) add(stringResource(R.string.known_waits))
  if (item.state == Known.INVALIDATED) item.validUntil?.let { add(stringResource(R.string.known_until, whenText(it))) }
  else item.validFrom?.let { add(stringResource(R.string.known_since, whenText(it))) }
}

/** An item opened in place: its words in a tray, the cross that leaves them and the shared save (docs/DESIGN.md, every editor). */
@Composable
private fun KnownEditor(item: KnownItem, onSave: suspend (String) -> Boolean, onClose: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  var text by remember(item.key) { mutableStateOf(item.text) }
  val source = remember { MutableInteractionSource() }
  val focused by source.collectIsFocusedAsState()
  val focus = remember { FocusRequester() }
  LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
  val field = stringResource(R.string.learning_field)
  Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).testTag("known-editor-${item.kind}-${item.id}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    EditorHeader(changed = text.isNotBlank() && text.trim() != item.text.trim(), onSave = { onSave(text) }, onClose = onClose, tag = "known")
    BasicTextField(
      text,
      { text = it.replace("\n", " ") },
      Modifier.fillMaxWidth().heightIn(min = 44.dp).background(if (focused) colors.surfaceContainerHigh else colors.surfaceContainer, RoundedCornerShape(14.dp))
        .padding(horizontal = 14.dp, vertical = 12.dp).focusRequester(focus).testTag("known-field").semantics { contentDescription = field },
      textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
      cursorBrush = SolidColor(colors.onSurface),
      interactionSource = source,
    )
    if (item.kind == Known.FACT) Meta(stringResource(R.string.learning_correct_hint), Modifier.padding(start = 6.dp, bottom = 6.dp))
  }
}
