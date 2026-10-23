package dev.medra.app.ui.connection

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.stateDescription
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.medra.app.BuildConfig
import dev.medra.app.R
import dev.medra.app.ui.render.rich.EmptyState
import dev.medra.app.data.Connection
import dev.medra.app.data.UpdateFailure
import dev.medra.app.data.UpdateState
import dev.medra.app.data.Updater
import dev.medra.app.data.WhatsNew
import dev.medra.app.settings.UpdateSettings
import dev.medra.app.ui.actions.ButtonSize
import dev.medra.app.ui.actions.ButtonVariant
import dev.medra.app.ui.actions.MedraButton
import dev.medra.app.ui.feedback.StatusText
import dev.medra.app.ui.motion.LocalMotion
import dev.medra.app.ui.motion.open
import dev.medra.app.ui.motion.pressTone
import dev.medra.app.ui.render.lucide
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

private val nothing = MutableStateFlow<UpdateState>(UpdateState.Idle)

/**
 * What a new version brings, in Medra's look: its title, a few lines each with its icon, and the pictures the server
 * serves. Before the update it is opened from the line at the top ("There is a new version · See what's new") and ends
 * in the one strong button, Update, which becomes the update's own status as it goes. After it, the first open shows the
 * same page once ([installed] notes), ending in Done.
 */
@Composable
fun WhatsNewScreen(installed: WhatsNew?, onBack: () -> Unit, modifier: Modifier = Modifier) {
  val updater = remember { Updater.shared() }
  val state by (updater?.state ?: nothing).collectAsStateWithLifecycle()
  val release = releaseOf(state)
  val notes = installed ?: release?.whatsNew
  val colors = MaterialTheme.colorScheme
  Column(modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
      val back = stringResource(R.string.back)
      Box(Modifier.padding(top = 8.dp).size(48.dp).pressTone(RoundedCornerShape(24.dp), onClick = onBack).semantics { contentDescription = back }, contentAlignment = Alignment.Center) {
        lucide("arrow-left")?.let { Icon(it, null, Modifier.size(22.dp), tint = colors.onSurface) }
      }
      if (notes == null) {
        // Opened from About on a version that came with no notes, and with no update waiting.
        EmptyState(stringResource(R.string.whats_new_none), icon = "sparkles", description = stringResource(R.string.whats_new_none_hint, BuildConfig.VERSION_NAME))
      }
      if (notes != null) {
        Text(notes.title, Modifier.padding(start = 8.dp, top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        val line = if (installed != null) stringResource(R.string.whats_new_installed) else release?.let { stringResource(R.string.whats_new_version, it.versionName) }
        if (line != null) Text(line, Modifier.padding(start = 8.dp, top = 4.dp, bottom = 16.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        if (notes.images.isNotEmpty() && updater != null) Pictures(notes.images, updater.server)
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          notes.items.forEach { item ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
              Box(Modifier.size(40.dp).background(colors.surfaceVariant, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                (lucide(item.icon) ?: lucide("sparkles"))?.let { Icon(it, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant) }
              }
              Text(item.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            }
          }
        }
      }
    }
    // The one strong tone of the page: what to do now.
    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
      when {
        installed != null || release == null -> MedraButton(onBack, Modifier.fillMaxWidth(), label = stringResource(R.string.done), size = ButtonSize.Lg)
        state is UpdateState.Available -> MedraButton({ updater?.update() }, Modifier.fillMaxWidth(), label = stringResource(R.string.update_action), size = ButtonSize.Lg)
        state is UpdateState.NeedsPermission -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(R.string.update_needs_permission), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
          MedraButton({ updater?.update() }, Modifier.fillMaxWidth(), label = stringResource(R.string.update_allow), size = ButtonSize.Lg)
        }
        state is UpdateState.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(if ((state as UpdateState.Failed).why == UpdateFailure.Mismatch) R.string.update_mismatch else R.string.update_failed), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
          MedraButton({ updater?.update() }, Modifier.fillMaxWidth(), label = stringResource(R.string.retry), size = ButtonSize.Lg, variant = ButtonVariant.Tonal)
        }
        else -> StatusText(stringResource(if (state is UpdateState.Installing) R.string.update_installing else R.string.update_downloading), Modifier.heightIn(min = 52.dp).padding(vertical = 14.dp), working = true, style = MaterialTheme.typography.bodyMedium)
      }
    }
  }
}

private fun releaseOf(state: UpdateState) = when (state) {
  UpdateState.Idle -> null
  is UpdateState.Available -> state.release
  is UpdateState.Downloading -> state.release
  is UpdateState.NeedsPermission -> state.release
  is UpdateState.Installing -> state.release
  is UpdateState.Failed -> state.release
}

/**
 * The release's pictures one under another, each across the page at its own proportions and never cut (a tall one is
 * shown whole up to [maxHeight], letterboxed on its tone). A tap opens them full screen.
 */
@Composable
private fun Pictures(paths: List<String>, server: Connection) {
  val context = LocalContext.current
  val motion = LocalMotion.current
  val images = paths.map { path ->
    produceState<ImageBitmap?>(null, path) {
      value = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "whats-new/" + path.substringAfterLast('/'))
        // Read each time: a later release may name another picture the same.
        if (!server.download(path, file, UpdateSettings().downloadReadTimeoutMillis)) return@withContext null
        runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull()
      }
    }.value
  }
  var open by remember { mutableStateOf<Int?>(null) }
  val label = stringResource(R.string.whats_new_open_picture)
  Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    images.forEachIndexed { i, image ->
      AnimatedVisibility(image != null, enter = fadeIn(motion.open())) {
        val bitmap = image ?: return@AnimatedVisibility
        Image(
          bitmap,
          label,
          Modifier.fillMaxWidth().heightIn(max = maxHeight).aspectRatio(bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1), matchHeightConstraintsFirst = true)
            .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant).pressTone(RoundedCornerShape(20.dp)) { open = i },
          contentScale = ContentScale.Fit,
        )
      }
    }
  }
  open?.let { start -> PictureViewer(images.filterNotNull(), images.subList(0, start).count { it != null }) { open = null } }
}

private val maxHeight = 560.dp

/**
 * The pictures full screen over a dark ground: swipe between them, pinch or double-tap to zoom, drag to look around
 * once zoomed, and back or the close button to leave. Each picture fits between the system bars, so none of it hides
 * under the clock or the navigation; zoomed in, it can be looked at edge to edge. With more than one, a quiet "2 / 3"
 * across from the close button says there are others to swipe to.
 */
@Composable
private fun PictureViewer(images: List<ImageBitmap>, start: Int, onClose: () -> Unit) {
  Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val pager = rememberPagerState(start.coerceIn(0, (images.size - 1).coerceAtLeast(0))) { images.size }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
      HorizontalPager(pager, Modifier.fillMaxSize()) { page -> Zoomable(images[page], Modifier.windowInsetsPadding(WindowInsets.systemBars)) }
      val close = stringResource(R.string.close)
      Box(
        Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(16.dp).size(48.dp).background(Color.White.copy(alpha = 0.16f), CircleShape)
          .pressTone(CircleShape, onClick = onClose).semantics { contentDescription = close },
        contentAlignment = Alignment.Center,
      ) { lucide("x")?.let { Icon(it, null, Modifier.size(22.dp), tint = Color.White) } }
      if (images.size > 1) {
        Text(
          "${pager.currentPage + 1} / ${images.size}",
          Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.statusBars).padding(start = 20.dp, top = 28.dp)
            .background(Color.Black.copy(alpha = 0.5f), CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
          style = MaterialTheme.typography.labelMedium,
          color = Color.White,
        )
      }
    }
  }
}

/** How far a picture zoomed [scale] times may move each way and still fill what it filled: half of what it grew by. */
internal fun panLimit(size: IntSize, scale: Float): Offset = Offset(size.width * (scale - 1f) / 2f, size.height * (scale - 1f) / 2f)

/** [offset] kept inside [panLimit], so a zoomed picture never slides off and leaves the screen black. */
internal fun clampPan(offset: Offset, size: IntSize, scale: Float): Offset {
  val limit = panLimit(size, scale)
  return Offset(offset.x.coerceIn(-limit.x, limit.x), offset.y.coerceIn(-limit.y, limit.y))
}

/** One picture of the viewer. A screen reader hears how far it is zoomed, as a percentage. */
@Composable
internal fun Zoomable(image: ImageBitmap, modifier: Modifier = Modifier) {
  var scale by remember { mutableFloatStateOf(1f) }
  var offset by remember { mutableStateOf(Offset.Zero) }
  var size by remember { mutableStateOf(IntSize.Zero) }
  Image(
    image,
    null,
    modifier.fillMaxSize()
      .semantics { stateDescription = "${(scale * 100).roundToInt()} %" }
      .onSizeChanged { size = it }
      .pointerInput(Unit) {
        detectTapGestures(onDoubleTap = { tap ->
          if (scale > 1f) { scale = 1f; offset = Offset.Zero }
          else {
            // The point tapped comes to where the finger is, as in a gallery.
            scale = 2.5f
            val centre = Offset(size.width / 2f, size.height / 2f)
            offset = clampPan((centre - tap) * (scale - 1f), size, scale)
          }
        })
      }
      .pointerInput(Unit) {
        awaitEachGesture {
          awaitFirstDown(requireUnconsumed = false)
          do {
            val event = awaitPointerEvent()
            val zoom = event.calculateZoom()
            // One finger at rest belongs to the pager; two fingers, or one once zoomed, belong to the picture.
            if (event.changes.size > 1 || scale > 1f) {
              scale = (scale * zoom).coerceIn(1f, 5f)
              offset = if (scale == 1f) Offset.Zero else clampPan(offset + event.calculatePan(), size, scale)
              event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
          } while (event.changes.any { it.pressed })
        }
      }
      .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
    contentScale = ContentScale.Fit,
  )
}
