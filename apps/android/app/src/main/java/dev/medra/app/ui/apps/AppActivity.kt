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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.union
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import dev.medra.app.theme.LocalTheme
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.systemBars
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.SingletonImageLoader
import dev.medra.app.MainActivity
import dev.medra.app.R
import dev.medra.app.data.Connection
import dev.medra.app.data.MedraApp
import dev.medra.app.settings.AppsSettings
import dev.medra.app.settings.HomeSettings
import dev.medra.app.settings.ToastPosition
import dev.medra.app.settings.ToastSettings
import dev.medra.app.theme.MedraTheme
import dev.medra.app.ui.connection.ConnectionLine
import dev.medra.app.ui.home.HideSystemNavigationBar
import dev.medra.app.ui.home.JsonHomeStore
import dev.medra.app.ui.home.MedraBar
import dev.medra.app.ui.home.miniApps
import dev.medra.app.ui.motion.LocalToasts
import dev.medra.app.ui.motion.ProvideMotion
import dev.medra.app.ui.motion.ToastHost
import dev.medra.app.ui.motion.Toaster
import dev.medra.app.ui.render.LocalPictureFinder
import dev.medra.app.ui.render.pictureLoader
import dev.medra.app.ui.render.sessionPictureFinder
import dev.medra.app.widgets.WidgetPin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One of the person's apps, in a task of its own: full screen, with its own card in recents (its name and icon), the way an
 * installed app is. It is a document keyed by the app's link (`medra://app/<id>`), so opening the same app again, from
 * anywhere, brings this task back. Leaving it (the system's back, or Back and Home in Medra's bar) goes back to where the
 * person was, as leaving any app does; the card stays in recents. Medra's bar is here too, so moving around is the same
 * everywhere.
 */
class AppActivity : ComponentActivity() {
  override fun onNewIntent(intent: android.content.Intent) {
    super.onNewIntent(intent)
    dev.medra.app.notifications.NoticeOutcomes.opened(this, intent)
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

  /** Opens one of Medra's own places (the home, the drawer, a list) in Medra's main task. */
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
    val bar = homeSettings.bar
    val barOn = bar.enabled && bar.buttons.isNotEmpty()
    HideSystemNavigationBar(barOn)
    val model: AppViewModel = viewModel { AppViewModel.create(context.applicationContext, id, apps, task = taskId) }
    val state by model.state.collectAsStateWithLifecycle()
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
    // Whether the app is on Medra's home: as the home says while it runs, or as its saved layout says.
    val bridged by AppHomeBridge.onHome.collectAsStateWithLifecycle()
    val saved by produceState<Set<String>?>(null) {
      value = withContext(Dispatchers.IO) { runCatching { JsonHomeStore(context.applicationContext).load()?.miniApps()?.mapTo(HashSet()) { it.app } }.getOrNull() }
    }
    val onHome = (bridged ?: saved)?.contains(id) == true
    val medraIsHome = remember { WidgetPin.medraIsHome(context) }
    val pinToPhone: ((MedraApp) -> Unit)? =
      if (medraIsHome || !AppShortcuts.canPin(context)) null
      else { a ->
        val px = with(density) { 108.dp.roundToPx() }
        val icon = AppIconBitmap.draw(context, a.icon, px, colors.surfaceVariant.toArgb(), colors.onSurface.toArgb(), apps.glyphShare, adaptive = true)
        toasts.show(context.getString(if (AppShortcuts.pin(context, a, icon)) R.string.widget_pin_asked else R.string.app_pin_unsupported))
      }
    val home = AppHomeActions(
      add = { AppHomeBridge.ask(HomeAsk.Add(it)) },
      remove = { AppHomeBridge.ask(HomeAsk.Remove(it)) },
      // The widget goes on Medra's home, so the home comes to the front to place it.
      addWidget = { AppHomeBridge.ask(HomeAsk.AddWidget(it)); toMedra(null) },
      pinToPhone = pinToPhone,
    )
    // A deleted app's task closes as it leaves, card and all.
    BackHandler(enabled = state.gone) { finishAndRemoveTask() }
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    // Its card in Open apps shows its last screen, as it was when it was left.
    dev.medra.app.ui.home.KeepLastScreen("app:$id", homeSettings.openApps, version = state.screen?.piece != null)
    var talk by remember { mutableStateOf<dev.medra.app.ui.home.TalkRequest?>(null) }
    val talkChats = remember { dev.medra.app.ui.home.TalkChat() }
    val keyboardUp = WindowInsets.ime.getBottom(density) > 0
    val barShown = barOn && !(keyboardUp && bar.hideWithKeyboard)
    // The app's header draws its icon in the look chosen in Personalizar, kept with the home's look.
    val iconLook = remember { runCatching { dev.medra.app.ui.home.JsonHomeStore(context.applicationContext).load()?.look?.appIcons }.getOrNull() ?: dev.medra.app.ui.home.AppIconLook.Neutral }
    // Whether the screen reads light or dark under the status bar and just above the buttons, read from the window while
    // it is in front, so their icons, the floating face and "…" stay readable over a full-screen app.
    val tone = rememberScreenTone(apps, enabled = apps.fullBleed, bottomFromEdge = with(density) { ((if (barShown) bar.heightDp else 0) + apps.barScrimRiseDp).dp.roundToPx() }, barShown = barShown)
    CompositionLocalProvider(LocalToasts provides toasts, LocalAppsSettings provides apps, LocalAppIconLook provides iconLook) {
      // The line that says the server cannot be reached sits under the status bar, as on every Medra screen, and the page
      // moves down by its height while it shows.
      var lineHeight by remember { mutableIntStateOf(0) }
      Box(Modifier.fillMaxSize()) {
        ConnectionLine(
          onConnectAgain = { toMedra(null) },
          modifier = Modifier.zIndex(1f).wrapContentHeight(Alignment.Top).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)).onSizeChanged { lineHeight = it.height },
        )
        // How the page sits in the window, by the one rule for every kind of app page (appPageFrame).
        // The page says how it is framed once its screen is known (a whole part or pieces); the Despertador is the phone's.
        var pageFrame by remember { mutableStateOf<AppPageFrame?>(null) }
        val frame = if (isAlarmsApp(app)) appPageFrame(AppPageKind.PhoneDrawn, apps) else pageFrame ?: appPageFrame(AppPageKind.Loading, apps)
        if (!frame.barOverContent) {
          Column(Modifier.fillMaxSize().padding(top = with(density) { lineHeight.toDp() })) {
            val sides = if (barShown) WindowInsetsSides.Horizontal + WindowInsetsSides.Top else WindowInsetsSides.Horizontal + WindowInsetsSides.Vertical
            // The Despertador is drawn by the phone itself (ui/alarms): its rings, its music apps and its files are the phone's.
            if (isAlarmsApp(app)) dev.medra.app.ui.alarms.AlarmsHost(onBack = { dispatcher?.onBackPressed() ?: finish() }, modifier = Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(sides)))
            else MedraAppPage(model, onHome = onHome, home = home, onDeleted = { finishAndRemoveTask() }, modifier = Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(sides)))
            if (barShown) {
              MedraBar(
                bar, canGoBack = true,
                onBack = { dispatcher?.onBackPressed() },
                onHome = { toMedra(null) },
                onAllApps = { toMedra("medra://drawer") },
                onOpenApps = { toMedra("medra://open-apps") },
                // The chat opens over this app, as it does over any screen of Medra's (docs/DECISIONS.md).
                onTalk = { talk = dev.medra.app.ui.home.TalkRequest() },
                onConversations = { toMedra("medra://conversations") },
                onAgents = { toMedra("medra://agents") },
                onSettings = { toMedra("medra://settings") },
              )
              Box(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing))
            }
          }
        } else {
          // Full screen: the page fills the window and the buttons sit over it with no band. The page hears what the
          // status bar (and the line under it) and the buttons cover, and pads what must stay in reach.
          val top = WindowInsets.safeDrawing.only(WindowInsetsSides.Top).asPaddingValues().calculateTopPadding() + with(density) { lineHeight.toDp() }
          val nav = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding()
          // With the keyboard up and the buttons put away for it, the page ends at the keyboard, as before.
          val keyboardEnds = keyboardUp && !barShown
          val bottom = if (keyboardEnds) 0.dp else nav + (if (barShown) bar.heightDp.dp else 0.dp)
          val bleed = PaddingValues(top = top, bottom = bottom)
          val page = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .then(if (keyboardEnds) Modifier.windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom)) else Modifier)
          if (isAlarmsApp(app)) dev.medra.app.ui.alarms.AlarmsHost(onBack = { dispatcher?.onBackPressed() ?: finish() }, modifier = page.padding(bleed))
          else MedraAppPage(model, onHome = onHome, home = home, onDeleted = { finishAndRemoveTask() }, modifier = page, bleed = if (frame.contentUnderBars) bleed else PaddingValues(0.dp), topLight = tone.top, onFrame = { if (it != pageFrame) pageFrame = it })
          if (barShown) {
            // The buttons' ink follows how light the screen is just above them, with a soft gradient of the other tone
            // under them so they read over anything that scrolls by.
            val light = tone.bottom ?: !LocalTheme.current.dark
            val ink = if (light) Color(0xFF1C1B1F) else Color.White
            val scrim = if (frame.scrimInTheme) MaterialTheme.colorScheme.background.copy(alpha = apps.barScrimThemeAlpha)
              else (if (light) Color.White else Color.Black).copy(alpha = apps.barScrimAlpha)
            val rise = apps.barScrimRiseDp.dp
            Column(
              Modifier.align(Alignment.BottomCenter).fillMaxWidth().drawBehind {
                val r = rise.toPx()
                drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to scrim, startY = -r, endY = size.height), topLeft = Offset(0f, -r), size = Size(size.width, size.height + r))
              },
            ) {
              MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(onSurfaceVariant = ink)) {
                MedraBar(
                  bar, canGoBack = true,
                  onBack = { dispatcher?.onBackPressed() },
                  onHome = { toMedra(null) },
                  onAllApps = { toMedra("medra://drawer") },
                  onOpenApps = { toMedra("medra://open-apps") },
                  // The chat opens over this app, as it does over any screen of Medra's (docs/DECISIONS.md).
                  onTalk = { talk = dev.medra.app.ui.home.TalkRequest() },
                  onConversations = { toMedra("medra://conversations") },
                  onAgents = { toMedra("medra://agents") },
                  onSettings = { toMedra("medra://settings") },
                )
              }
              Box(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing))
            }
          }
        }
        // Talking to Medra from here stays on this app: the chat over the screen, and its expand button opens the same
        // conversation in Medra.
        dev.medra.app.ui.home.TalkOverlay(
          talk, talkChats, bar,
          onExpand = { id -> talk = null; toMedra(if (id != null) "medra://chat/" + android.net.Uri.encode(id) else "medra://chat") },
          onClose = { talk = null },
          modifier = Modifier.windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Bottom)).padding(bottom = if (barShown) bar.heightDp.dp else 0.dp),
        )
        Toaster(toasts, toastSettings, Modifier.align(if (toastSettings.position == ToastPosition.Top) Alignment.TopCenter else Alignment.BottomCenter))
        dev.medra.app.ui.actions.UndoToasts(toasts)
      }
    }
  }
}

/** How light the screen reads at its top and just above the buttons; null where it has not been read. */
data class ScreenTone(val top: Boolean? = null, val bottom: Boolean? = null)

/**
 * Reads, every [AppsSettings.toneSampleMillis] while the window is in front, a thin strip of what it shows under the
 * status bar and one just above the gradient under the buttons ([bottomFromEdge] pixels over the bottom inset), and says
 * whether each is light ([stripIsLight]). The status bar's own icons follow the top. Off, nothing is read.
 */
@Composable
private fun rememberScreenTone(apps: AppsSettings, enabled: Boolean, bottomFromEdge: Int, barShown: Boolean): ScreenTone {
  val view = androidx.compose.ui.platform.LocalView.current
  val dark = LocalTheme.current.dark
  var tone by remember { mutableStateOf(ScreenTone()) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val edge by androidx.compose.runtime.rememberUpdatedState(bottomFromEdge)
  val withBar by androidx.compose.runtime.rememberUpdatedState(barShown)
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
          val bottom = if (withBar && bottomAt - strip > 0) sampleStrip(window, android.graphics.Rect(0, bottomAt - strip, w, bottomAt)) else null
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
