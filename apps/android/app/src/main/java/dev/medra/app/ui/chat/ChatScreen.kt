package dev.medra.app.ui.chat

import dev.medra.app.ui.motion.sharedAskBar
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.medra.app.R
import dev.medra.app.data.Stale
import dev.medra.app.data.AskReply
import dev.medra.app.data.CardAnswer
import dev.medra.app.data.AssistantEvent
import dev.medra.app.ui.components.Aurora
import androidx.compose.runtime.CompositionLocalProvider
import dev.medra.app.ui.components.AppCard
import dev.medra.app.ui.apps.kindLabel
import dev.medra.app.ui.components.LocalMedraApps
import dev.medra.app.ui.components.CopyButton
import dev.medra.app.ui.render.Meta
import dev.medra.app.ui.render.ProvideLive
import dev.medra.app.ui.render.ProvideSay
import dev.medra.app.ui.render.ProvideTap
import dev.medra.app.GeneratedPage
import dev.medra.app.ui.pages.OpenedLine
import dev.medra.app.ui.pages.PageAsks
import dev.medra.app.ui.render.ProvideChoices
import dev.medra.app.ui.render.Choices
import dev.medra.app.ui.render.lucide
import dev.medra.app.ui.motion.ChatMorph
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.MenuItem
import dev.medra.app.ui.motion.PopoverMenu
import dev.medra.app.ui.motion.StickyHeader
import dev.medra.app.ui.motion.waveIn
import dev.medra.app.ui.actions.AskHostScope
import dev.medra.app.ui.feedback.LocalFeedbackMotion
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.feedback.auroraSink
import dev.medra.app.ui.feedback.auroraSpread
import dev.medra.app.ui.feedback.scrollIndicator
import dev.medra.app.ui.motion.Stagger
import dev.medra.app.ui.motion.WipeIn
import dev.medra.app.ui.motion.WordsIn
import dev.medra.app.ui.motion.LocalToasts
import dev.medra.app.data.titleFor
import dev.medra.app.data.ChatFile

/** The person asks and the assistant answers with a screen that fills in as it is written. */
@Composable
fun ChatScreen(
  conversationId: String?,
  agent: String?,
  onExit: () -> Unit,
  modifier: Modifier = Modifier,
  onNew: () -> Unit = {},
  onConversations: () -> Unit = {},
  opening: String? = null,
  about: String? = null,
  onOpenPage: (GeneratedPage) -> Unit = {},
  /** A new conversation that starts in incognito, and where a new incognito one opens. */
  incognito: Boolean = false,
  onNewIncognito: () -> Unit = {},
  /** What was asked and answered before, outside the conversation, that it goes on from (a glance expanded). */
  prior: Pair<String, String>? = null,
) {
  val context = LocalContext.current
  val viewModel: ChatViewModel = viewModel(key = conversationId ?: "new-${rememberSaveable { System.nanoTime() }}") { ChatViewModel(context.applicationContext, conversationId, agent, opening = opening, about = about, incognito = incognito, prior = prior) }
  val secret by viewModel.incognito.collectAsStateWithLifecycle()
  val examples by viewModel.examples.collectAsStateWithLifecycle()
  val turns by viewModel.turns.collectAsStateWithLifecycle()
  val myApps by viewModel.myApps.collectAsStateWithLifecycle()
  val face by viewModel.agent.collectAsStateWithLifecycle()
  val title by viewModel.title.collectAsStateWithLifecycle()
  val queued by viewModel.queued.collectAsStateWithLifecycle()
  val files by viewModel.files.collectAsStateWithLifecycle()
  val uploads by viewModel.uploads.collectAsStateWithLifecycle()
  // The system's document picker: it hands over one file the person chose, with no storage permission.
  val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) attachFrom(context, viewModel, uri)
  }
  // What the waiting lines hand back to the bar when the person taps them.
  var refill by remember { mutableStateOf<Refill?>(null) }
  var renaming by rememberSaveable { mutableStateOf(false) }
  val toasts = LocalToasts.current
  val list = rememberLazyListState()
  val motion = LocalMotion.current
  val settings = LocalChatSettings.current
  val activity = auroraActivity(turns)
  val feedback = LocalFeedbackMotion.current
  val follow = remember { ThreadFollow() }
  BackHandler { onExit() }
  // Its card in Open apps shows its last screen: kept as it settles, after each answer and as it is left.
  dev.medra.app.ui.home.KeepLastScreen(viewModel.conversation?.let { "chat:$it" }.takeIf { !secret }, remember { dev.medra.app.settings.HomeSettings().openApps }, version = turns.size to turns.lastOrNull()?.working)
  // A tap on something that carries @Open opens its page over the conversation (docs/DECISIONS.md, "Tapping opens a page").
  LaunchedEffect(viewModel) { viewModel.pages.collect(onOpenPage) }
  LaunchedEffect(viewModel) { viewModel.notices.collect { toasts?.show(context.getString(it)) } }
  // What a tap inside one of its pages asked the agent comes back here as the next message.
  LaunchedEffect(viewModel) {
    PageAsks.asked.collect { asked ->
      if (asked.conversation == viewModel.conversation) {
        PageAsks.taken()
        if (viewModel.say(asked.text)) follow.on = true
      }
    }
  }
  // How far down each answer shows, as the list moves and as answers arrive, for the learned form (learning/Reading.kt).
  LaunchedEffect(list, viewModel) {
    // A new answer arriving whole is a change too, even where the list has not moved.
    snapshotFlow { Triple(inViewOf(list.layoutInfo, turns.size), turns.size, turns.lastOrNull()?.complete) }
      .distinctUntilChanged()
      .collect { viewModel.inView(it.first) }
  }
  // What is on screen: a question this conversation waits on needs no notification while the person looks at it.
  val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
  androidx.compose.runtime.DisposableEffect(lifecycle, viewModel) {
    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
      when (event) {
        androidx.lifecycle.Lifecycle.Event.ON_RESUME -> viewModel.onScreen(true)
        androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> viewModel.onScreen(false)
        else -> Unit
      }
    }
    lifecycle.addObserver(observer)
    onDispose {
      lifecycle.removeObserver(observer)
      viewModel.onScreen(false)
    }
  }
  // A phone action is no question for the person: the phone answers it itself.
  QuestionPermission(asking = turns.any { it.asking != null || it.exchanges.any { e -> e.pending && e.card !is dev.medra.app.data.AskCard.Phone } })
  // The conversation grows out of the home's bar: its box starts on the bar and its content, laid out at the screen's size,
  // comes into focus block by block from halfway (header, thread, bar) and leaves first when it folds back.
  ChatMorph(blocks = 3, modifier) { morph ->
    CompositionLocalProvider(LocalMedraApps provides myApps) {
    AskHostScope(Modifier.fillMaxSize()) {
      // The violet light is only behind an agent at work, and holds still when it is done.
      Aurora(auroraLevel(activity, settings), auroraPace(activity), settings.auroraDriftMillis, settings.auroraFadeMillis, spread = auroraSpread(activity, feedback), sink = auroraSink(activity, feedback))
      Column(Modifier.fillMaxSize()) {
        // Who is talking stays in place while the conversation scrolls; the menu for the conversation sits at the other end.
        StickyHeader(scrolled = list.canScrollBackward, modifier = Modifier.waveIn(morph, 0)) {
          Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
              ChatHeaderFace(
                face,
                turns,
                onBack = onExit,
                title = titleFor(title, turns.firstOrNull()?.said?.let(::spoken), settings.titleWords),
                renaming = renaming,
                onRename = { name -> viewModel.rename(name) { toasts?.show(context.getString(R.string.rename_failed)) } },
                onRenameEnd = { renaming = false },
              )
            }
            PopoverMenu(
              label = stringResource(R.string.more),
              items = listOfNotNull(
                // An incognito conversation has no name to give: nothing of it is kept.
                if (!secret) MenuItem(stringResource(R.string.rename_conversation), "pencil", enabled = turns.isNotEmpty() && viewModel.canRename()) { renaming = true } else null,
                MenuItem(stringResource(R.string.new_conversation), "square-pen") { onNew() },
                // Before the first message incognito is turned on or off here; after it, a new incognito conversation opens.
                if (viewModel.canChangeIncognito()) MenuItem(stringResource(if (secret) R.string.incognito_off else R.string.incognito_on), "hat-glasses") { viewModel.setIncognito(!secret) }
                else MenuItem(stringResource(R.string.incognito_new), "hat-glasses") { onNewIncognito() },
                MenuItem(stringResource(R.string.conversations), "messages-square") { onConversations() },
              ),
            ) { lucide("ellipsis")?.let { Icon(it, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) } }
          }
        }
        // Marked for as long as it is open: an incognito conversation keeps nothing.
        androidx.compose.animation.AnimatedVisibility(secret, Modifier.waveIn(morph, 0), enter = dev.medra.app.ui.actions.disclosureIn(), exit = dev.medra.app.ui.actions.disclosureOut()) { IncognitoLine(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
        Box(Modifier.weight(1f)) {
        ChatThread(turns, list, Modifier.fillMaxSize().waveIn(morph, 1).scrollIndicator(list).padding(horizontal = 20.dp), follow) { i, turn ->
          TurnView(
            turn,
            canRetry = i == turns.lastIndex,
            files = filesAt(files, i),
            onRemoveFile = viewModel::removeFile,
            // A tap that asks the agent is a new message: the thread follows it, as it does one written in the bar.
            onSay = { viewModel.screenUsed(i); if (viewModel.interact(i, it)) follow.on = true },
            onTap = { viewModel.screenUsed(i); viewModel.tap(i, it) },
            onAnswer = { viewModel.answer(i, it) },
            onCard = { id, answer -> viewModel.answerCard(i, id, answer) },
            onOffer = { id, make -> viewModel.decideOffer(i, id, make) },
            onRetry = viewModel::retry,
            onPress = { group, label, act -> viewModel.screenUsed(i); viewModel.press(i, group, label, act) },
            onReopen = { viewModel.screenUsed(i); viewModel.reopen(i, it) },
            // Only the turn that works now can be steered; a nudge goes as if it were written in the bar.
            onSteer = if (i == turns.lastIndex) { line -> viewModel.queue(line) } else null,
          )
        }
          // An empty conversation offers a few examples of what to ask, near the bar; a tap sends one.
          // With a file waiting the person is about to ask about it: the examples step aside for it.
          if (turns.isEmpty() && opening == null && files.isEmpty() && uploads.isEmpty()) {
            ChatExamples(examples, onPick = { if (viewModel.say(it)) follow.on = true }, Modifier.align(Alignment.BottomCenter).waveIn(morph, 1).padding(horizontal = 20.dp, vertical = 8.dp))
          }
        }
        val working = turns.any { it.working }
        // Written while agents work, a message waits above the bar until one reads it at its next step (as Claude Code
        // queues it); a tap on it takes it back into the bar. The button stays Stop, and stopping sends what waits.
        QueuedLines(queued, onEdit = { viewModel.pullBack(back = { refill = Refill(System.nanoTime(), it) }, read = { toasts?.show(context.getString(R.string.queued_already_read)) }) }, Modifier.waveIn(morph, 2).padding(horizontal = 20.dp))
        // The files that go with the next message, and those on their way, sit above the bar until it is sent.
        WaitingFiles(filesWaiting(files, turns.size), uploads, onRemove = viewModel::removeFile, onDismiss = viewModel::dismissUpload, Modifier.waveIn(morph, 2).padding(start = 20.dp, end = 20.dp, top = 8.dp))
        Composer(
          working = working,
          onSend = viewModel::say,
          onStop = viewModel::stop,
          modifier = Modifier.sharedAskBar().waveIn(morph, 2).padding(horizontal = 20.dp, vertical = 12.dp),
          hint = stringResource(if (working) R.string.ask_while_working else R.string.ask),
          refill = refill,
          writeAtStart = opensWritingIn(conversationId, opening, settings),
          onAttach = { runCatching { picker.launch(settings.attachTypes.toTypedArray()) } },
        )
      }
    }
    }
  }
}

/**
 * One exchange of the thread: the person's bubble, the steps once they are over, the answer's words and screen, its
 * question, offers and app cards, and one line saying what runs now. Where each thing of the turn's work shows is decided
 * by [progressOf], so the same step never shows twice.
 */
@Composable
internal fun TurnView(
  turn: ChatTurn,
  canRetry: Boolean,
  onSay: (String) -> Unit,
  onTap: (String) -> Unit,
  /** The person answered the turn's question: a yes or a no, kept or not ("Siempre en Agua", "Nunca"). */
  onAnswer: (AskReply) -> Unit,
  onOffer: (String, Boolean) -> Unit,
  onRetry: () -> Unit,
  /** A tap that may answer back, run as a choice of its label in its group (ui/render/Choices.kt). */
  onPress: (group: String, label: String, act: () -> Unit) -> Unit = { _, _, act -> act() },
  /** The person answered a card of the turn (a question card or a plan): its id and the answer. */
  onCard: (String, CardAnswer) -> Unit = { _, _ -> },
  modifier: Modifier = Modifier,
  /** The person steers the turn while it works with a nudge the agent offered; null where it cannot be steered. */
  onSteer: ((String) -> Unit)? = null,
  /** The person tapped the line of a page opened from this turn's screen. */
  onReopen: (OpenedPage) -> Unit = {},
  /** The files the person's message was sent with, and how one is taken out (null where it cannot be). */
  files: List<ChatFile> = emptyList(),
  onRemoveFile: ((ChatFile) -> Unit)? = null,
) {
  val motion = LocalMotion.current
  val settings = LocalChatSettings.current
  val progress = progressOf(turn, settings)
  // Only an answer that is written now arrives with motion. One that comes back from storage is just there.
  val arriving = remember { turn.working }
  val stagger = remember { Stagger(motion.staggerMillis) }
  Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    SentFiles(files, onRemoveFile)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
      SentBubble(spoken(turn.said))
    }
    // What the person wrote while the turn worked, once an agent read it, stays on their side, under their message.
    SteerLines(turn.steers.filter { it.read }.map { it.text }, Modifier.align(Alignment.End))
    // What the answer did on the way sits in one line above its words once it is done; while it works only the shimmering status line says so.
    StepsCompartment(progress.steps)
    // The other agents that worked on it, each in its own block with its avatar and name, nested in the turn.
    progress.helpers.forEach { HelperBlock(it) }
    // The cards a tool put to the person (a question card, a plan) come in the order they were asked, before the answer's words.
    // An agent's steps on the phone screen are one block for the whole run; every other card stands on its own.
    val onScreen = remember(turn.exchanges) { screenSteps(turn).map { it.id }.toSet() }
    turn.exchanges.forEach { exchange -> if (exchange.id !in onScreen) ExchangeCard(exchange, { onCard(exchange.id, it) }) }
    screenRunOf(turn)?.let { ScreenRunBlock(it) }
    // While an app is made, what its planner and builder did last and what they are on now show under the plan, so a
    // build of several minutes is never one silent line. Asked to see each step, all of them stay open.
    val eachStep = turn.working && showsEachStep(turn)
    val building = progress.build
    if (building != null) BuildProgress(building, all = eachStep, recent = settings.buildStepsShown)
    else if (eachStep && turn.exchanges.none { it.pending }) OpenSteps(stepsShown(turn.steps.lastOrNull { it.children.isNotEmpty() }?.children.orEmpty(), settings.passingLines))
    // The agent's words are plain text on the page. A screen sits between two stretches of them.
    // After a retry what showed stays, quieter, until the new text takes its place (data/Held.kt).
    val stale = if (turn.working) turn.stale else Stale()
    if (turn.before.isNotEmpty()) dev.medra.app.ui.selection.MedraSelectable(turn.before, Modifier.fixing(stale.before)) { WordsIn(turn.before, MaterialTheme.typography.bodyLarge, animate = arriving) }
    val choices = remember(turn.chosen, onPress) { Choices(turn.chosen, onPress) }
    turn.screen.piece?.let { piece -> ProvideLive(turn.screen.live) { ProvideSay(onSay) { ProvideTap(onTap) { ProvideChoices(choices) { ScreenIn(piece, arriving, stagger, stale.pieces) } } } } }
    if (turn.after.isNotEmpty()) dev.medra.app.ui.selection.MedraSelectable(turn.after, Modifier.fixing(stale.after)) { WordsIn(turn.after, MaterialTheme.typography.bodyLarge, animate = arriving) }
    // The pages opened from this screen: a quiet line each, under the answer, that opens it again from what the server kept.
    turn.opened.forEach { page -> OpenedLine(page.title) { onReopen(page) } }
    if (progress.proposal) Proposal(turn.asking, turn.answered, progress.proposalRunning, onAnswer = onAnswer)
    turn.offers.forEach { offer -> OfferCard(offer, { onOffer(offer.id, it) }) }
    turn.apps.forEach { made -> AppCard(made.app, appCardLine(made)) }
    progress.cards.forEach { shown ->
      when (shown) {
        is ShownCard.One -> ChatCardView(shown.card)
        is ShownCard.Searches -> SearchesCard(shown.searches)
      }
    }
    // Only an answer that is written can be copied, and only its words: a screen is not text.
    val words = listOf(turn.before, turn.after).filter { it.isNotEmpty() }.joinToString("\n\n")
    if (!turn.working && words.isNotEmpty()) CopyButton(words, settings.copiedMillis, Modifier.offset(x = (-12).dp))
    FailureLine(turn.failure, turn.working, canRetry = turn.retry && canRetry, onRetry = onRetry)
    val line = (progress.line ?: if (progress.makingAnswer) stringResource(R.string.making_answer) else null)?.takeUnless { eachStep || building != null }
    if (line != null) WipeIn(true, null) { StatusText(line, working = true, style = MaterialTheme.typography.labelMedium) }
    // Before the first words, what the agent did so far, in its own words, under the line: it leaves when the words come.
    CallLines(if (eachStep) emptyList() else progress.calls)
    // By the working line, the directions the agent offers, if it offered any. Writing in the bar is the way to steer it.
    if (onSteer != null && turn.working && !turn.pending && turn.asking == null) SteerControl(turn.nudges, turn.steers.map { it.text }, onSteer)
  }
}

/**
 * The calls the agent made before its words (docs/DECISIONS.md, "Steps before the first words"): a short quiet list under
 * the status line, each call wiping in as it comes and the list folding away once the answer starts. No marks and no
 * colour: the status line above says what runs, these say what was done.
 */
@Composable
internal fun CallLines(calls: List<ToolCall>, modifier: Modifier = Modifier) {
  var last by remember { mutableStateOf(calls) }
  if (calls.isNotEmpty()) last = calls
  androidx.compose.animation.AnimatedVisibility(calls.isNotEmpty(), modifier, enter = dev.medra.app.ui.actions.disclosureIn(), exit = dev.medra.app.ui.actions.disclosureOut()) {
    Column(Modifier.testTag("call-lines"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      last.forEach { call ->
        androidx.compose.runtime.key(call.at) {
          WipeIn(true, null) { dev.medra.app.ui.components.FadingText(call.line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
        }
      }
    }
  }
}

/** The line under an app card's name: what happened to it in the turn, and its kind ("New app · Tracker"). */
@Composable
internal fun appCardLine(made: ChatApp): String =
  listOf(stringResource(if (made.logged) R.string.app_logged else if (made.changed) R.string.app_card_changed else R.string.app_card_new), kindLabel(made.app)).filter { !it.isNullOrBlank() }.joinToString(" · ")

/** Hands the file at [uri] to the conversation, with the name and size the picker's provider gives. */
private fun attachFrom(context: android.content.Context, viewModel: ChatViewModel, uri: android.net.Uri) {
  val resolver = context.contentResolver
  var name: String? = null
  var size: Long? = null
  runCatching {
    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
      if (c.moveToFirst()) {
        name = c.getString(0)
        size = if (c.isNull(1)) null else c.getLong(1)
      }
    }
  }
  viewModel.attach(name ?: uri.lastPathSegment ?: "file", resolver.getType(uri), size) { resolver.openInputStream(uri) }
}

private val keyPrefix = Regex("^[A-Za-z_][\\w.-]*: ")

/**
 * The arguments of a tool as the backend sends them are `key: value` lines. The question shows only the values, one per
 * line, under the tool's title. A line without a key is the rest of a value that spans lines.
 */
internal fun plainDetail(detail: String): String =
  detail.lineSequence().map { it.replace(keyPrefix, "") }.filter { it.isNotBlank() }.joinToString("\n")

/**
 * What of the thread is in view: each turn's index (the list's items are the [count] turns, then an empty end) with how
 * far down it shows, from 0 (its top at the bottom edge) to 1 (its end in view).
 */
internal fun inViewOf(info: androidx.compose.foundation.lazy.LazyListLayoutInfo, count: Int): Map<Int, Double> =
  info.visibleItemsInfo.filter { it.index < count }.associate { it.index to shownDepth(it.offset, it.size, info.viewportEndOffset) }

/** How far down an item at [offset] of [size] shows when the view ends at [end]: 0 to 1. */
internal fun shownDepth(offset: Int, size: Int, end: Int): Double = if (size <= 0) 1.0 else ((end - offset).toDouble() / size).coerceIn(0.0, 1.0)
