package dev.medra.app.ui.render.sandbox

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.view.HapticFeedbackConstants
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.res.stringArrayResource
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.medra.app.R
import dev.medra.app.contract.Piece
import dev.medra.app.contract.SandboxLayout
import dev.medra.app.ui.actions.disclosureIn
import dev.medra.app.ui.actions.disclosureOut
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.data.PictureFinder
import dev.medra.app.phone.CapCaller
import dev.medra.app.phone.CapError
import dev.medra.app.phone.CapResult
import dev.medra.app.phone.CapVerdict
import dev.medra.app.phone.Capability
import dev.medra.app.phone.PhoneCapabilities
import dev.medra.app.phone.PhoneSpeech
import dev.medra.app.phone.capabilityAllowed
import dev.medra.app.ui.render.LocalLive
import dev.medra.app.ui.render.LocalPictureFinder
import dev.medra.app.ui.render.apps.Bell
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Who a free-form part talks to: the app page gives its app; a chat answer gives none. */
val LocalSandboxHost = compositionLocalOf<SandboxHost> { NoAppHost }

/** True where a part with the background layout is drawn by the page behind everything, not in its place. */
val LocalHoistsBackground = staticCompositionLocalOf { false }

/** How a part looks and what it may take. Every one is a setting with a default. */
data class SandboxLook(
  val boxHeightDp: Int = 240,
  /** A full part leaves this much of the screen under it, so the page can still be scrolled to what follows. */
  val fullLeavesDp: Int = 140,
  val radiusDp: Int = 24,
  val maxMessageChars: Int = 200_000,
  /** The largest picture a part is handed through medra.image or data-find. */
  val maxPictureBytes: Int = 600_000,
  /** The most text a part's unsaved draft keeps (SandboxDrafts). */
  val maxDraftChars: Int = 20_000,
)

val LocalSandboxLook = staticCompositionLocalOf { SandboxLook() }

/**
 * What of a part that is the whole screen the page's frame covers, in dp (CSS pixels): the status bar on top, the three
 * buttons at the bottom, and the corner where the agent's face and "…" float, as wide and tall as they are. The part
 * hears it in its context (`insets`) and as CSS variables (`--medra-inset-top`, `--medra-inset-bottom`,
 * `--medra-controls-start`, `--medra-controls-end`, `--medra-controls-height`), so it paints its background edge to edge
 * and keeps what is read or tapped clear of them. Zero everywhere else.
 */
data class SandboxInsets(val top: Float = 0f, val bottom: Float = 0f, val controlsStart: Float = 0f, val controlsEnd: Float = 0f, val controlsHeight: Float = 0f) {
  fun json(): JsonObject = JsonObject(mapOf(
    "top" to JsonPrimitive(top), "bottom" to JsonPrimitive(bottom),
    "controlsStart" to JsonPrimitive(controlsStart), "controlsEnd" to JsonPrimitive(controlsEnd), "controlsHeight" to JsonPrimitive(controlsHeight),
  ))
}

val LocalSandboxInsets = androidx.compose.runtime.compositionLocalOf { SandboxInsets() }

/**
 * The shared shell and bridge, read once from the app's assets (packages/contract/sandbox), and the stylesheet: the one the
 * server gave ([dev.medra.app.data.Stylesheet]), or the built-in copy when there is none.
 */
private object SandboxAssets {
  @Volatile private var cached: Triple<String, String, String>? = null

  fun get(context: Context): Triple<String, String, String> =
    cached ?: Triple(read(context, "shell.html"), read(context, "medra.css"), read(context, "bridge.js")).also { cached = it }

  private fun read(context: Context, name: String) = context.assets.open("sandbox/$name").bufferedReader().use { it.readText() }
}

/** The stylesheet parts draw with now; a new one from the server draws them again. */
@Composable
private fun currentStylesheet(builtIn: String): String {
  val shared = remember { dev.medra.app.data.Stylesheet.shared() } ?: return builtIn
  return shared.css.collectAsState().value
}

/** A question for the person about one tool of a part: answered by a tap, then the waiting call goes on or is refused. */
private class Question(val tool: String, val title: String, val asks: String? = null, val answer: (Boolean) -> Unit) {
  val asked: SandboxDocument.Asked = SandboxDocument.asked(tool)
}

/**
 * A free-form part of a screen: its HTML, CSS and JS in a WebView that is locked down (docs/SANDBOX.md). It loads no
 * file and no content, opens no window, navigates nowhere, keeps no storage, and every request is refused unless it is
 * https to a host the part declared and the person allowed; the page's own Content-Security-Policy lists the same hosts.
 * `window.medra` is the only bridge: the screen's variables, the app's tools (through the backend, under the person's
 * grants), haptics, the bell and keeping the screen awake. The first time a part wants a host or a tool, the person is
 * asked here, under the part, and the answer is kept with the app.
 */
@Composable
fun PieceSandbox(
  p: Piece.Sandbox,
  fill: Boolean = false,
  /**
   * Whether the part keeps the drags that start on it. A part that is the whole app does; a widget on the home does not,
   * so a swipe on it still turns the page or pulls the drawer.
   */
  ownsGestures: Boolean = fill || p.layout == SandboxLayout.Full,
  /** Called for a tap that lands on nothing the part reacts to (no button, link, field or handler): a widget opens its app. */
  onPlainTap: (() -> Unit)? = null,
) {
  val look = LocalSandboxLook.current
  val hoisted = LocalHoistsBackground.current
  val host = LocalSandboxHost.current
  val live = LocalLive.current
  // The app's own theme setting decides, not only the system's: the page's background tells which is in force.
  val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val reduced = LocalMotion.current.reduced
  val context = LocalContext.current
  val screenHeight = LocalConfiguration.current.screenHeightDp
  if (p.layout == SandboxLayout.Background && hoisted) return
  val questions = remember { mutableStateListOf<Question>() }
  val scope = rememberCoroutineScope()
  val declared = SandboxDocument.hostsOf(p.tools)
  val grants = grantsOf(host.context())
  val granted = declared.filter { grants["${SandboxDocument.NETWORK}$it"] == "allow" }
  val undecided = if (host.app != null) declared.filter { "${SandboxDocument.NETWORK}$it" !in grants } else emptyList()
  val version = live?.version ?: 0
  // The words of a button that goes back or cancels, in the person's language, for the system's back (bridge.js).
  val backWords = (stringArrayResource(R.array.sandbox_back_words) + stringArrayResource(R.array.sandbox_back_words_english)).distinct()
  // Only a part that is the whole screen sits under the page's frame; any other is laid out clear of it.
  val insets = if (fill) LocalSandboxInsets.current else SandboxInsets()
  val ctx = JsonObject(BridgeProtocol.context(host.context(), live?.variables().orEmpty(), dark, reduced, soundAllowed(context), Locale.getDefault().toLanguageTag()) + ("backWords" to JsonArray(backWords.map { JsonPrimitive(it) })) + ("insets" to insets.json()))
  val drafts = remember { SandboxDrafts(context.applicationContext, look.maxDraftChars) }
  val current = rememberUpdatedState(ctx)
  val hostNow = rememberUpdatedState(host)
  val liveNow = rememberUpdatedState(live)
  val allowedNow = rememberUpdatedState(granted)
  val finder = LocalPictureFinder.current
  val openerNow = rememberUpdatedState(dev.medra.app.ui.home.LocalOpener.current)
  val (shell, builtInCss, bridge) = remember { SandboxAssets.get(context) }
  val css = currentStylesheet(builtInCss)
  // The app's own colour is the part's `--data`; a new one makes the page again.
  val hue = AppHue.of(host.context()["color"] as? JsonObject)
  // What the person chose for the home, offered to the part as `--medra-*` values (docs/plans/open-home.md).
  val lookCss by dev.medra.app.ui.home.SharedLook.css.collectAsState()
  val document = remember(p.html, granted, hue, css, lookCss) { SandboxDocument.wrap(shell, css, bridge, p.html, dark, reduced, Locale.getDefault().toLanguageTag(), granted, hue, lookCss) }
  // The page's prefers-color-scheme is the WebView's context's isLightTheme, not data-theme: a part written with that media
  // query followed the theme of Medra's manifest (always light) instead of the one the person chose. The view is made in
  // Medra's theme of the moment, and made again when it changes.
  val webView = remember(p.html, dark) {
    sandboxWebView(sandboxContext(context, dark), allowed = { allowedNow.value }) { raw, view ->
      val call = BridgeProtocol.read(raw, look.maxMessageChars) ?: return@sandboxWebView
      scope.launch { answer(call, view, current.value, hostNow.value, liveNow.value, questions, finder, look.maxPictureBytes, drafts, openerNow.value) }
    }
  }
  // A part that goes away takes its voice with it (medra.speak).
  DisposableEffect(webView) { onDispose { PhoneSpeech.stop(webView); webView.keepScreenOn = false; webView.destroy() } }
  // Inside an app, the system's back first closes what the part has open (its form, a dialog) and only then leaves.
  val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
  val lifecycle = LocalLifecycleOwner.current
  val backFirst = LocalSandboxBack.current && host.app != null
  val backCallback = remember(webView) {
    object : OnBackPressedCallback(false) {
      override fun handleOnBackPressed() {
        webView.evaluateJavascript(BACK_SCRIPT) { result ->
          if (!closedSomething(result)) {
            isEnabled = false
            dispatcher?.onBackPressed()
            isEnabled = true
          }
        }
      }
    }
  }
  SideEffect { backCallback.isEnabled = backFirst }
  DisposableEffect(backCallback, dispatcher, lifecycle) {
    dispatcher?.addCallback(lifecycle, backCallback)
    onDispose { backCallback.remove() }
  }
  // A part that takes the screen owns the gestures that start on it, as a full-screen app does: without this the page
  // around it took every vertical drag, and a part that scrolls inside itself (a feed of cards) could never move.
  // Smaller parts leave the page's scroll alone, so a part that does not scroll never traps the page.
  val plainTap = rememberUpdatedState(onPlainTap)
  DisposableEffect(webView, ownsGestures) {
    val slop = android.view.ViewConfiguration.get(webView.context).scaledTouchSlop
    var downX = 0f
    var downY = 0f
    var downAt = 0L
    webView.setOnTouchListener { v, e ->
      if (ownsGestures && e.actionMasked == android.view.MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
      when (e.actionMasked) {
        android.view.MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; downAt = e.eventTime }
        android.view.MotionEvent.ACTION_UP -> {
          val tap = plainTap.value
          val still = kotlin.math.abs(e.x - downX) < slop && kotlin.math.abs(e.y - downY) < slop
          if (tap != null && still && e.eventTime - downAt < android.view.ViewConfiguration.getLongPressTimeout()) {
            val d = v.resources.displayMetrics.density
            webView.evaluateJavascript(SandboxDocument.reactsAt(e.x / d, e.y / d)) { result -> if (result == "false") tap() }
          }
        }
      }
      false
    }
    onDispose { webView.setOnTouchListener(null) }
  }
  LaunchedEffect(webView, document) { webView.loadDataWithBaseURL(SandboxDocument.ORIGIN, document, "text/html", "utf-8", null) }
  // The data, the screen's variables or the theme changed: the part hears it as a change.
  LaunchedEffect(webView, ctx.toString(), version) { send(webView, BridgeProtocol.pushContext(ctx)) }
  // A host the part declared and the person has not answered for yet is asked once, under the part.
  LaunchedEffect(undecided) {
    undecided.forEach { h ->
      val tool = "${SandboxDocument.NETWORK}$h"
      if (questions.none { it.tool == tool }) questions += Question(tool, h) { allow -> scope.launch { host.grant(tool, allow) } }
    }
  }
  val height = when (p.layout) {
    SandboxLayout.Full -> (screenHeight - look.fullLeavesDp).coerceAtLeast(look.boxHeightDp).dp
    SandboxLayout.Background -> look.boxHeightDp.dp
    else -> (p.height?.toInt() ?: look.boxHeightDp).dp
  }
  val card: @Composable (Modifier) -> Unit = { m ->
    questions.firstOrNull()?.let { q -> Box(m) { PermissionCard(q, host.app != null) { allow -> questions.remove(q); q.answer(allow) } } }
  }
  if (fill) {
    // The part is the whole app: the view fills its room, and a question sits over its bottom edge.
    Box(Modifier.fillMaxSize()) {
      dev.medra.app.ui.render.HostedView(webView, Modifier.fillMaxSize().semantics { p.title?.let { contentDescription = it } })
      card(Modifier.align(Alignment.BottomCenter).padding(bottom = insets.bottom.dp).padding(16.dp))
    }
    return
  }
  Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
    dev.medra.app.ui.render.HostedView(webView, Modifier.fillMaxWidth().height(height).semantics { p.title?.let { contentDescription = it } })
    card(Modifier)
  }
}

/** A part with the background layout, drawn by the app page behind the whole screen. */
@Composable
fun SandboxBackdrop(p: Piece.Sandbox, modifier: Modifier = Modifier) {
  androidx.compose.runtime.CompositionLocalProvider(LocalHoistsBackground provides false) {
    Box(modifier.fillMaxSize()) { PieceSandbox(p.copy(layout = SandboxLayout.Box, height = LocalConfiguration.current.screenHeightDp.toDouble())) }
  }
}

/**
 * The part that is the whole screen: a screen whose only piece is a part with the full layout (a feed, a game, a
 * session). The app page gives it all the room under its bar, with no page scroll around it, so it is the app.
 */
fun wholeScreenPart(piece: Piece?): Piece.Sandbox? = when (piece) {
  is Piece.Sandbox -> piece.takeIf { it.layout == SandboxLayout.Full }
  is Piece.Group -> piece.children.singleOrNull()?.let(::wholeScreenPart)
  is Piece.Card -> piece.children.singleOrNull()?.let(::wholeScreenPart)
  else -> null
}

/** The first part with the background layout in a screen, for the page to draw behind it. */
fun backgroundOf(piece: Piece?): Piece.Sandbox? = when (piece) {
  is Piece.Sandbox -> piece.takeIf { it.layout == SandboxLayout.Background }
  is Piece.Group -> piece.children.firstNotNullOfOrNull(::backgroundOf)
  is Piece.Card -> piece.children.firstNotNullOfOrNull(::backgroundOf)
  else -> null
}

/**
 * The sentence a permission card asks with, for every kind of question a part can raise. A tool's title is the line its
 * call shows while it runs ("Cambiando la hora del Despertador"), so a tool is asked with what the call does when the
 * server words it ([asks]: "Esta app quiere despertarte a las 07:20"), and else with its title after a colon.
 */
fun permissionWords(asked: SandboxDocument.Asked, capability: dev.medra.app.phone.Capability?, asks: Boolean): Int = when (asked) {
  SandboxDocument.Asked.Network -> R.string.sandbox_wants_network
  SandboxDocument.Asked.Send -> R.string.sandbox_wants_send
  SandboxDocument.Asked.AppData -> R.string.sandbox_wants_app_data
  SandboxDocument.Asked.Routine -> R.string.sandbox_wants_routine
  SandboxDocument.Asked.Capability -> when (capability) {
    dev.medra.app.phone.Capability.Ocr -> R.string.sandbox_wants_ocr
    dev.medra.app.phone.Capability.Speak -> R.string.sandbox_wants_speak
    dev.medra.app.phone.Capability.Listen -> R.string.sandbox_wants_listen
    dev.medra.app.phone.Capability.Translate -> R.string.sandbox_wants_translate
    null -> if (asks) R.string.sandbox_wants_to else R.string.sandbox_wants_tool
  }
  SandboxDocument.Asked.Tool -> if (asks) R.string.sandbox_wants_to else R.string.sandbox_wants_tool
}

@Composable
private fun PermissionCard(q: Question, inApp: Boolean, answer: (Boolean) -> Unit) {
  val colors = MaterialTheme.colorScheme
  run {
    Column(Modifier.fillMaxWidth().background(colors.surfaceVariant, RoundedCornerShape(20.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      val capability = dev.medra.app.phone.Capability.ofKey(q.tool)
      val words = permissionWords(q.asked, capability, q.asks != null)
      Text(stringResource(words, q.asks ?: q.title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
      // Reading another app is only reading: it never changes it. A photo read, a voice heard or a text translated on the
      // phone stays there. Anything else may also read this app's own entries.
      val stays = when (capability) {
        dev.medra.app.phone.Capability.Ocr -> R.string.sandbox_ocr_stays
        dev.medra.app.phone.Capability.Listen -> R.string.sandbox_listen_stays
        dev.medra.app.phone.Capability.Translate -> R.string.sandbox_translate_stays
        else -> null
      }
      if (q.asked == SandboxDocument.Asked.AppData) Text(stringResource(R.string.sandbox_reads_other_only), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      else if (stays != null) Text(stringResource(stays), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      else if (inApp && (q.asked == SandboxDocument.Asked.Network || q.asked == SandboxDocument.Asked.Tool)) Text(stringResource(R.string.sandbox_reads_own), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.sandbox_allow), color = colors.onPrimary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.background(colors.primary, CircleShape).pressTone(CircleShape) { answer(true) }.padding(horizontal = 18.dp, vertical = 11.dp))
        Text(stringResource(R.string.sandbox_no), color = colors.onSurface, style = MaterialTheme.typography.labelLarge, modifier = Modifier.background(colors.surfaceContainer, CircleShape).pressTone(CircleShape) { answer(false) }.padding(horizontal = 18.dp, vertical = 11.dp))
      }
    }
  }
}

/** The person's answers kept with the app, tool to allow or deny. */
fun grantsOf(context: JsonObject): Map<String, String> =
  (context["grants"] as? JsonArray).orEmpty().mapNotNull { g ->
    val o = g as? JsonObject ?: return@mapNotNull null
    val tool = (o["tool"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
    tool to ((o["permission"] as? JsonPrimitive)?.contentOrNull ?: "ask")
  }.toMap()

/** A part may make a sound only with the ringer on, as the bell does. */
private fun soundAllowed(context: Context): Boolean = (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.ringerMode == AudioManager.RINGER_MODE_NORMAL

private fun send(view: WebView, message: String) {
  view.post { view.evaluateJavascript("window.__medraReceive && window.__medraReceive(${JsonPrimitive(message)})", null) }
}

/** What the page runs on the system's back: true when the part closed something of its own (bridge.js, __medraBack). */
internal const val BACK_SCRIPT = "(window.__medraBack ? window.__medraBack() : false)"

/** Whether the part's answer to [BACK_SCRIPT] says it closed something, so the back stops there. */
internal fun closedSomething(result: String?): Boolean = result?.trim() == "true"

/** False where the system's back must not reach a part first, such as under a sheet that is open over the app. */
val LocalSandboxBack = compositionLocalOf { true }

private suspend fun answer(call: BridgeCall, view: WebView, ctx: JsonObject, host: SandboxHost, live: dev.medra.app.data.LiveHandle?, questions: MutableList<Question>, finder: PictureFinder?, maxPictureBytes: Int, drafts: SandboxDrafts, opener: ((dev.medra.app.ui.home.OpenRequest) -> Unit)? = null) {
  when (call.op) {
    // medra.open: one of Medra's places, through the one reading of what was asked (openRequestOf).
    "open" -> {
      val request = dev.medra.app.ui.home.openRequestOf(call.args as? JsonObject, host.app)
      when {
        opener == null -> send(view, BridgeProtocol.refused(call.id, "nothing can be opened from here"))
        request == null -> send(view, BridgeProtocol.refused(call.id, "open needs a kind (chat, conversation, agent, app) and its id"))
        else -> { opener(request); send(view, BridgeProtocol.ok(call.id)) }
      }
    }
    "hello" -> {
      send(view, BridgeProtocol.ok(call.id, context = ctx))
      // What the person typed and did not save, the last time this app's part was open.
      host.app?.let { app -> send(view, JsonObject(mapOf("event" to JsonPrimitive("drafts"), "drafts" to drafts.load(app))).toString()) }
    }
    "draft" -> {
      host.app?.let { app -> withContext(Dispatchers.IO) { drafts.save(app, call.args as? JsonObject) } }
      send(view, BridgeProtocol.ok(call.id))
    }
    "set" -> {
      val o = call.args as? JsonObject
      val name = (o?.get("name") as? JsonPrimitive)?.contentOrNull
      if (name != null && live?.set(name, BridgeProtocol.fromJson(o["value"])) == true) send(view, BridgeProtocol.ok(call.id))
      else send(view, BridgeProtocol.refused(call.id, "the screen has no variable called $name"))
    }
    "tools" -> send(view, BridgeProtocol.ok(call.id, value = host.tools()))
    "tool" -> {
      val o = call.args as? JsonObject
      val name = (o?.get("name") as? JsonPrimitive)?.contentOrNull ?: return send(view, BridgeProtocol.refused(call.id, "name the tool"))
      val args = o["args"] as? JsonObject ?: JsonObject(emptyMap())
      runTool(call.id, name, args, view, host, questions, ctx)
    }
    "haptic" -> view.post {
      val kind = (call.args as? JsonPrimitive)?.contentOrNull
      view.performHapticFeedback(when (kind) { "success" -> HapticFeedbackConstants.CONFIRM; "heavy" -> HapticFeedbackConstants.LONG_PRESS; else -> HapticFeedbackConstants.CLOCK_TICK })
      send(view, BridgeProtocol.ok(call.id))
    }
    "bell" -> { Bell.ring(view.context); send(view, BridgeProtocol.ok(call.id)) }
    "image" -> {
      val o = call.args as? JsonObject
      val find = (o?.get("find") as? JsonPrimitive)?.contentOrNull
      val ratio = (o?.get("ratio") as? JsonPrimitive)?.contentOrNull
      val url = SandboxPictures.find(finder, find, ratio, maxPictureBytes)
      send(view, BridgeProtocol.ok(call.id, value = url?.let { JsonPrimitive(it) } ?: JsonNull))
    }
    "awake" -> view.post { view.keepScreenOn = (call.args as? JsonPrimitive)?.contentOrNull == "true"; send(view, BridgeProtocol.ok(call.id)) }
    // medra.ocr, medra.speak and the rest of the phone's capabilities (phone/Capabilities.kt).
    "cap" -> {
      val o = call.args as? JsonObject
      val cap = (o?.get("id") as? JsonPrimitive)?.contentOrNull.orEmpty()
      runCapability(call.id, cap, o?.get("args") as? JsonObject ?: JsonObject(emptyMap()), view, host, questions)
    }
    else -> send(view, BridgeProtocol.refused(call.id, "the bridge has no ${call.op}"))
  }
}

private suspend fun runTool(id: Long, name: String, args: JsonObject, view: WebView, host: SandboxHost, questions: MutableList<Question>, ctx: JsonObject) {
  when (val answer = withContext(Dispatchers.IO) { host.call(name, args) }) {
    is ToolAnswer.Done -> BridgeProtocol.answered(id, name, args, host.app, answer.result, answer.context?.let { JsonObject(ctx + it) }).forEach { send(view, it) }
    ToolAnswer.Denied -> send(view, BridgeProtocol.refused(id, "the person did not allow it"))
    is ToolAnswer.Failed -> send(view, BridgeProtocol.refused(id, answer.message))
    // Reading another app's data names that app ("Esta app quiere leer tus datos de Agua"), not the tool that reads it.
    is ToolAnswer.Ask -> questions += Question(answer.tool, SandboxDocument.appOf(answer.tool)?.let { other -> host.appName(other) ?: other } ?: answer.title, answer.asks) { allow ->
      CoroutineScope(Dispatchers.Main).launch {
        host.grant(answer.tool, allow)
        if (allow) runTool(id, name, args, view, host, questions, ctx) else send(view, BridgeProtocol.refused(id, "the person did not allow it"))
      }
    }
  }
}

/**
 * A capability call of a part: the one rule says whether it goes on (capabilityAllowed, from what the server decided for
 * this app), the person is asked under the part when the server says to ask, and the phone does it. A refusal carries
 * its code, as the bridge's contract says (denied, unavailable, cancelled, invalid, failed).
 */
private suspend fun runCapability(id: Long, cap: String, args: JsonObject, view: WebView, host: SandboxHost, questions: MutableList<Question>) {
  val grant = if (host.app != null) withContext(Dispatchers.IO) { host.capability(cap) } else null
  val caller = if (host.app != null) CapCaller.App else CapCaller.Chat
  when (val verdict = capabilityAllowed(caller, cap, grant, dev.medra.app.features.Features.now)) {
    is CapVerdict.Refused -> send(view, BridgeProtocol.refused(id, verdict.code, verdict.code))
    is CapVerdict.Ask -> {
      val key = Capability.of(cap)?.key ?: return send(view, BridgeProtocol.refused(id, CapError.DENIED, CapError.DENIED))
      questions += Question(key, verdict.title) { allow ->
        CoroutineScope(Dispatchers.Main).launch {
          host.grant(key, allow)
          if (allow) runCapability(id, cap, args, view, host, questions) else send(view, BridgeProtocol.refused(id, CapError.DENIED, CapError.DENIED))
        }
      }
    }
    CapVerdict.Go -> {
      val capability = Capability.of(cap) ?: return send(view, BridgeProtocol.refused(id, CapError.DENIED, CapError.DENIED))
      when (val result = PhoneCapabilities.run(view.context, capability, args, grant?.options ?: JsonObject(emptyMap()), owner = view)) {
        is CapResult.Done -> send(view, BridgeProtocol.ok(id, value = result.value))
        is CapResult.Failed -> send(view, BridgeProtocol.refused(id, result.message, result.code))
      }
    }
  }
}

/** The WebView a part runs in, with everything a part does not need turned off. */
@SuppressLint("SetJavaScriptEnabled")
/** [context] in Medra's light or dark, so the page's prefers-color-scheme says the theme the person sees. */
internal fun sandboxContext(context: Context, dark: Boolean): Context =
  android.view.ContextThemeWrapper(context, if (dark) R.style.Theme_Medra_Sandbox_Dark else R.style.Theme_Medra_Sandbox_Light)

private fun sandboxWebView(context: Context, allowed: () -> List<String>, onMessage: (String, WebView) -> Unit): WebView {
  val view = WebView(context)
  // The page's height is the view's, so a part that fills the screen (height: 100%) fills exactly the room it was given.
  view.layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
  with(view.settings) {
    javaScriptEnabled = true
    allowFileAccess = false
    allowContentAccess = false
    @Suppress("DEPRECATION") allowFileAccessFromFileURLs = false
    @Suppress("DEPRECATION") allowUniversalAccessFromFileURLs = false
    domStorageEnabled = false
    @Suppress("DEPRECATION") databaseEnabled = false
    setGeolocationEnabled(false)
    javaScriptCanOpenWindowsAutomatically = false
    setSupportMultipleWindows(false)
    setSupportZoom(false)
    mediaPlaybackRequiresUserGesture = true
    cacheMode = WebSettings.LOAD_NO_CACHE
    if (android.os.Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
  }
  view.setBackgroundColor(AndroidColor.TRANSPARENT)
  view.overScrollMode = View.OVER_SCROLL_NEVER
  view.isVerticalScrollBarEnabled = false
  view.isHorizontalScrollBarEnabled = false
  android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
  view.webViewClient = object : WebViewClient() {
    override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? =
      if (SandboxDocument.allows(request.url.toString(), allowed(), request.isForMainFrame)) null else WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())

    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean = !SandboxDocument.allowsNavigation(request.url.toString())

    // A part whose renderer dies takes only itself down, never the app.
    override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean = true
  }
  view.webChromeClient = object : WebChromeClient() {
    override fun onPermissionRequest(request: PermissionRequest) = request.deny()
    override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) { callback?.invoke(origin, false, false) }
    override fun onShowFileChooser(w: WebView?, c: android.webkit.ValueCallback<Array<android.net.Uri>>?, p: FileChooserParams?): Boolean = false

    // A debug build tells the log what a part wrote to its console, so a part's error is found; a release build says nothing.
    override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
      if (dev.medra.app.BuildConfig.DEBUG) android.util.Log.d("MedraSandbox", "${m.messageLevel()} ${m.message()} (${m.lineNumber()})")
      return true
    }
  }
  view.addJavascriptInterface(object {
    @JavascriptInterface fun post(message: String) { onMessage(message, view) }
  }, "MedraHost")
  return view
}
