package dev.medra.app.ui.apps

import android.app.ActivityManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.SingletonImageLoader
import dev.medra.app.MainActivity
import dev.medra.app.data.Connection
import dev.medra.app.settings.AppsSettings
import dev.medra.app.settings.HomeSettings
import dev.medra.app.settings.ToastPosition
import dev.medra.app.settings.ToastSettings
import dev.medra.app.theme.LocalTheme
import dev.medra.app.theme.MedraTheme
import dev.medra.app.ui.connection.ConnectionLine
import dev.medra.app.ui.home.HideSystemNavigationBar
import dev.medra.app.ui.motion.LocalToasts
import dev.medra.app.ui.motion.ProvideMotion
import dev.medra.app.ui.motion.ToastHost
import dev.medra.app.ui.motion.Toaster
import dev.medra.app.ui.render.LocalPictureFinder
import dev.medra.app.ui.render.pictureLoader
import dev.medra.app.ui.render.sessionPictureFinder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * One of the person's apps, in a task of its own: full screen, with its own card in recents (its name and icon), the way an
 * installed app is. It is a document keyed by the app's link (`medra://app/<id>`), so opening the same app again, from
 * anywhere, brings this task back. Inside it Medra's chrome is the iPhone's (docs/DECISIONS.md): the home line at the
 * bottom, whose swipe up goes to Medra's home and whose swipe up and hold opens all the apps, and the agent's face at the
 * top. The system's back still leaves it, to where the person was; the card stays in recents.
 */
class AppActivity : ComponentActivity() {
  /** What the app's icon menu opened the page to do (refresh, its versions, a copy), until the page has done it. */
  private val requested = MutableStateFlow<AppAction?>(null)

  override fun onNewIntent(intent: android.content.Intent) {
    super.onNewIntent(intent)
    dev.medra.app.notifications.NoticeOutcomes.opened(this, intent)
    AppLaunch.actionOf(intent)?.let { requested.value = it }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Opened from a notification's tap: the server hears it was opened (NoticeOutcomes).
    dev.medra.app.notifications.NoticeOutcomes.opened(this, intent)
    val id = AppLaunch.idOf(intent)
    if (id == null) {
      finish()
      return
    }
    // Asked once: a page brought back after the process died does not do it again.
    if (savedInstanceState == null) requested.value = AppLaunch.actionOf(intent)
    SingletonImageLoader.setSafe { context -> pictureLoader(context) }
    // The keyboard is handled with insets, as in MainActivity: the window must not also move for it.
    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
    enableEdgeToEdge()
    setContent {
      MedraTheme {
        CompositionLocalProvider(LocalPictureFinder provides sessionPictureFinder) {
          ProvideMotion { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { AppWindow(id) } }
        }
      }
    }
  }

  override fun onStart() {
    super.onStart()
    Connection.shared().recheck()
  }

  /** The recents card: the app's name and its icon, drawn as on Medra's home. */
  fun describe(name: String, icon: Bitmap?, color: Int) {
    @Suppress("DEPRECATION")
    setTaskDescription(ActivityManager.TaskDescription(name, icon, color))
  }

  /** Opens one of Medra's own places (the home, the drawer) in Medra's main task. */
  fun toMedra(link: String?) {
    val intent = Intent(this, MainActivity::class.java)
    if (link == null) intent.setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    else intent.setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse(link))
    runCatching { startActivity(intent) }
  }

  @Composable
  private fun AppWindow(id: String) {
    val context = LocalContext.current
    val apps = remember { AppsSettings() }
    val homeSettings = remember { HomeSettings() }
    val line = apps.homeLine
    // How the line lives with the phone's navigation is one rule (homeLinePlan): the system's bar stays hidden only where
    // it has no gesture of its own at the bottom edge.
    val plan = remember { homeLinePlan(navigationModeOf(android.provider.Settings.Secure.getInt(context.contentResolver, "navigation_mode", -1).takeIf { it >= 0 }), line) }
    HideSystemNavigationBar(plan.hideSystemBar)
    val model: AppViewModel = viewModel { AppViewModel.create(context.applicationContext, id, apps, task = taskId) }
    val state by model.state.collectAsStateWithLifecycle()
    val asked by requested.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Every time the app comes to the front it is read again, as the server has it now.
    LaunchedEffect(model) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.shown() } }
    val toastSettings = remember { ToastSettings() }
    val toasts = remember { ToastHost(toastSettings) }
    val app = state.detail?.app
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    // The recents card says which app this is, with its icon on the same tone as on the home.
    LaunchedEffect(app?.name, app?.icon, colors.background) {
      val name = app?.name ?: return@LaunchedEffect
      val size = with(density) { 48.dp.roundToPx() }
      val icon = withContext(Dispatchers.Default) { AppIconBitmap.draw(context, app.icon, size, colors.surfaceVariant.toArgb(), colors.onSurface.toArgb(), apps.glyphShare, apps.iconCorner) }
      describe(name, icon, colors.background.toArgb())
    }
    // A deleted app's task closes as it leaves, card and all.
    BackHandler(enabled = state.gone) { finishAndRemoveTask() }
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    // Its card in Open apps shows its last screen, as it was when it was left.
    dev.medra.app.ui.home.KeepLastScreen("app:$id", homeSettings.openApps, version = state.screen?.piece != null)
    // With the keyboard up the home line goes, as on an iPhone, and the page ends at the keyboard.
    val keyboardUp = WindowInsets.ime.getBottom(density) > 0
    val lineShown = plan.shown && !keyboardUp
    val lineOn by rememberUpdatedState(lineShown)
    // The app's header (when it has one) draws its icon in the look chosen in Personalizar, kept with the home's look.
    val iconLook = remember { runCatching { dev.medra.app.ui.home.JsonHomeStore(context.applicationContext).load()?.look?.appIcons }.getOrNull() ?: dev.medra.app.ui.home.AppIconLook.Neutral }
    // Whether the screen reads light or dark under the status bar and just above the home line, read from the window while
    // it is in front, so the status bar's icons and the line stay readable over a full-screen app.
    val lineZone = with(density) { (line.bottomDp * 2 + line.heightDp).dp.roundToPx() }
    val tone = rememberScreenTone(apps, enabled = apps.fullBleed || plan.shown, bottomFromEdge = lineZone, lineShown = lineShown)
    val lineState = remember { HomeLineState() }
    val systemEdge = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom).getBottom(density)
    val systemEdgeNow by rememberUpdatedState(if (plan.aboveSystemEdge) systemEdge else 0)
    val haptic = LocalHapticFeedback.current
    CompositionLocalProvider(LocalToasts provides toasts, LocalAppsSettings provides apps, LocalAppIconLook provides iconLook) {
      // The line that says the server cannot be reached sits under the status bar, as on every Medra screen, and the page
      // moves down by its height while it shows.
      var lineHeight by remember { mutableIntStateOf(0) }
      Box(
        Modifier.fillMaxSize().homeLineGesture(
          lineState, line,
          enabled = { lineOn },
          edgePx = { systemEdgeNow },
          onEngaged = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
          onDone = { gesture ->
            when (gesture) {
              HomeLineGesture.Home -> toMedra(null)
              HomeLineGesture.Drawer -> toMedra("medra://drawer")
              null -> Unit
            }
          },
        ),
      ) {
        ConnectionLine(
          onConnectAgain = { toMedra(null) },
          modifier = Modifier.zIndex(1f).wrapContentHeight(Alignment.Top).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).onSizeChanged { lineHeight = it.height },
        )
        // How the page sits in the window, by the one rule for every kind of app page (appPageFrame). The page says how it
        // is framed once its screen is known (a whole part or pieces); the Despertador is drawn by the phone.
        var pageFrame by remember { mutableStateOf<AppPageFrame?>(null) }
        val alarms = isAlarmsApp(app)
        val frame = if (alarms) appPageFrame(AppPageKind.PhoneDrawn, apps) else pageFrame ?: appPageFrame(AppPageKind.Loading, apps)
        // What the status bar (and the line under it) and the home line cover; with the keyboard up the page ends at it.
        val top = WindowInsets.safeDrawing.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding() + with(density) { lineHeight.toDp() }
        val nav = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding()
        val lineRoom = if (lineShown) line.reserveDp.dp else 0.dp
        val bottom = if (keyboardUp) 0.dp else nav + lineRoom
        // Over the screen, the page's bottom is the home line's room; with a strip of its own, the strip is under the page.
        val bleed = PaddingValues(top = top, bottom = if (frame.lineOverContent) bottom else 0.dp)
        val sides = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
          .then(if (keyboardUp) Modifier.windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom)) else Modifier)
        val page: @Composable (Modifier) -> Unit = { modifier ->
          val framed: @Composable (Modifier) -> Unit = { m ->
            MedraAppPage(model, modifier = m, bleed = if (frame.contentUnderBars) bleed else PaddingValues(0.dp), onFrame = { if (it != pageFrame) pageFrame = it }, requested = asked, onRequested = { requested.value = null })
          }
          when {
            // The Despertador is drawn by the phone itself (ui/alarms): its rings, its music apps and its files are the
            // phone's. It keeps its own header under the status bar, padded by what covers it.
            alarms -> dev.medra.app.ui.alarms.AlarmsHost(onBack = { dispatcher?.onBackPressed() ?: finish() }, modifier = modifier.padding(bleed))
            // Full screen, the page draws under the bars and pads what must stay in reach itself.
            frame.contentUnderBars -> framed(modifier)
            else -> framed(modifier.padding(bleed))
          }
        }
        val light = tone.bottom ?: !LocalTheme.current.dark
        if (frame.lineOverContent) {
          // Full screen: the page fills the window and the home line sits over it, with no strip of its own.
          page(Modifier.fillMaxSize().then(sides))
          if (lineShown) HomeLine(lineState, line, light, onHome = { toMedra(null) }, onDrawer = { toMedra("medra://drawer") }, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = nav))
        } else {
          // Not full screen: the page ends above the home line's own strip.
          Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { page(Modifier.fillMaxSize().then(sides)) }
            if (lineShown) Box(Modifier.fillMaxWidth().height(lineRoom), contentAlignment = Alignment.BottomCenter) {
              HomeLine(lineState, line, light, onHome = { toMedra(null) }, onDrawer = { toMedra("medra://drawer") })
            }
            if (!keyboardUp) Box(Modifier.fillMaxWidth().height(nav))
          }
        }
        Toaster(toasts, toastSettings, Modifier.align(if (toastSettings.position == ToastPosition.Top) Alignment.TopCenter else Alignment.BottomCenter).padding(bottom = bottom))
        dev.medra.app.ui.actions.UndoToasts(toasts)
      }
    }
  }
}

/** How light the screen reads at its top and just above the home line; null where it has not been read. */
data class ScreenTone(val top: Boolean? = null, val bottom: Boolean? = null)

/**
 * Reads, every [AppsSettings.toneSampleMillis] while the window is in front, a thin strip of what it shows under the
 * status bar and one just above the home line ([bottomFromEdge] pixels over the bottom inset), and says
 * whether each is light ([stripIsLight]). The status bar's own icons follow the top. Off, nothing is read.
 */
@Composable
private fun rememberScreenTone(apps: AppsSettings, enabled: Boolean, bottomFromEdge: Int, lineShown: Boolean): ScreenTone {
  val view = androidx.compose.ui.platform.LocalView.current
  val dark = LocalTheme.current.dark
  var tone by remember { mutableStateOf(ScreenTone()) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val edge by androidx.compose.runtime.rememberUpdatedState(bottomFromEdge)
  val withLine by androidx.compose.runtime.rememberUpdatedState(lineShown)
  LaunchedEffect(enabled, view) {
    if (!enabled) return@LaunchedEffect
    val activity = view.context as? android.app.Activity ?: return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
      while (true) {
        val window = activity.window
        val insets = androidx.core.view.ViewCompat.getRootWindowInsets(view)
        val types = androidx.core.view.WindowInsetsCompat.Type.systemBars() or androidx.core.view.WindowInsetsCompat.Type.displayCutout()
        val bars = insets?.getInsets(types)
        val w = view.width
        val h = view.height
        val strip = (view.resources.displayMetrics.density * 4).toInt().coerceAtLeast(1)
        if (w > 0 && h > 0 && bars != null) {
          val top = if (bars.top > 0) sampleStrip(window, android.graphics.Rect(0, 0, w, bars.top)) else null
          val bottomAt = h - bars.bottom - edge
          val bottom = if (withLine && bottomAt - strip > 0) sampleStrip(window, android.graphics.Rect(0, bottomAt - strip, w, bottomAt)) else null
          tone = ScreenTone(top?.let { stripIsLight(it, apps) }, bottom?.let { stripIsLight(it, apps) })
        }
        delay(apps.toneSampleMillis)
      }
    }
  }
  // The status bar's icons: dark over a light top, light over a dark one; the theme's until the top is read.
  val lightTop = if (enabled) tone.top ?: !dark else !dark
  androidx.compose.runtime.SideEffect {
    (view.context as? android.app.Activity)?.window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = lightTop }
  }
  return tone
}

/** The pixels of [rect] of [window], copied small: a few dozen are enough to tell light from dark. Null when the copy fails. */
private suspend fun sampleStrip(window: android.view.Window, rect: android.graphics.Rect): IntArray? {
  val cols = 48
  val rows = 2
  val bitmap = android.graphics.Bitmap.createBitmap(cols, rows, android.graphics.Bitmap.Config.ARGB_8888)
  val ok = kotlinx.coroutines.suspendCancellableCoroutine<Boolean> { done ->
    runCatching {
      android.view.PixelCopy.request(window, rect, bitmap, { result -> if (done.isActive) done.resumeWith(Result.success(result == android.view.PixelCopy.SUCCESS)) }, android.os.Handler(android.os.Looper.getMainLooper()))
    }.onFailure { if (done.isActive) done.resumeWith(Result.success(false)) }
  }
  if (!ok) { bitmap.recycle(); return null }
  val pixels = IntArray(cols * rows)
  bitmap.getPixels(pixels, 0, cols, 0, 0, cols, rows)
  bitmap.recycle()
  return pixels
}

/** Whether [app] is the Despertador, which opens on the phone's own alarm screens instead of its template's page. */
fun isAlarmsApp(app: dev.medra.app.data.MedraApp?): Boolean = app?.template == ALARMS_TEMPLATE

/** The template of the Despertador's app on the server (services/apps/alarm-clock.json). */
const val ALARMS_TEMPLATE = "alarm-clock"
