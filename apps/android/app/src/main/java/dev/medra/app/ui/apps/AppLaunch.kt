package dev.medra.app.ui.apps

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.view.View
import android.window.SplashScreen
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.compose.ui.geometry.Rect
import dev.medra.app.data.MedraApp
import dev.medra.app.ui.render.Lucide
import dev.medra.app.widgets.LINK_SCHEME
import dev.medra.app.widgets.WidgetLaunch
import dev.medra.app.widgets.parseLaunch
import kotlin.math.roundToInt

/**
 * How one of the person's apps is opened: as its own document, a task of its own with its name and icon in recents, the way
 * an installed app is. Every way in (its icon on Medra's home, a row of Agents & apps, a widget, a reminder, a pinned
 * shortcut) builds the same intent, so the system finds the app's task again instead of making a second one.
 */
object AppLaunch {
  /** `medra://app/<id>`: the document's identity. Two intents with the same link are the same app. */
  fun link(id: String): Uri = Uri.parse("$LINK_SCHEME://app/${Uri.encode(id)}")

  /** The one intent that opens an app's task, or brings it back when it is already open. */
  fun intent(context: Context, id: String): Intent =
    Intent(Intent.ACTION_VIEW, link(id), context, AppActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT)

  /** The app an intent opens, when it is one of these links and the id is a valid one. */
  fun idOf(intent: Intent?): String? = (parseLaunch(intent?.dataString) as? WidgetLaunch.App)?.id

  /** The extra that names what the page does as it opens, chosen in the app's icon menu ([appActionOpensPage]). */
  private const val ACTION = "dev.medra.app.APP_ACTION"

  /** What the page was opened to do (refresh, its versions, a copy), or null for a plain opening. */
  fun actionOf(intent: Intent?): AppAction? =
    intent?.getStringExtra(ACTION)?.let { name -> AppAction.entries.firstOrNull { it.name == name } }?.takeIf(::appActionOpensPage)

  /**
   * Opens the app. With [from] and [rect] (the tapped icon or row, in [from]'s coordinates) it grows out of them, as an app
   * does from a launcher's icon; otherwise it takes the system's own app-open transition. With less motion it appears at once.
   * The starting window is a plain tone, never Medra's own icon, since the app is not Medra. With [action], the page does it
   * as it opens (its icon's menu asked to refresh it, or for its versions or a copy).
   */
  fun open(context: Context, id: String, from: View? = null, rect: Rect? = null, reduced: Boolean = false, action: AppAction? = null) {
    val options = when {
      reduced -> ActivityOptions.makeCustomAnimation(context, 0, 0)
      from != null && rect != null && rect.width > 0f && rect.height > 0f ->
        ActivityOptions.makeScaleUpAnimation(from, rect.left.roundToInt(), rect.top.roundToInt(), rect.width.roundToInt(), rect.height.roundToInt())
      else -> ActivityOptions.makeBasic()
    }
    if (Build.VERSION.SDK_INT >= 33) options.splashScreenStyle = SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR
    val intent = intent(context, id).apply {
      if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      if (action != null) putExtra(ACTION, action.name)
    }
    runCatching { context.startActivity(intent, options.toBundle()) }
  }

  /** Closes the app's task wherever it is, for an app that was deleted. [except] is a task to leave alone (the one asking). */
  fun closeTasks(context: Context, id: String, except: Int? = null) {
    val manager = context.getSystemService(ActivityManager::class.java) ?: return
    val link = link(id)
    runCatching {
      manager.appTasks.forEach { task ->
        val info = runCatching { task.taskInfo }.getOrNull() ?: return@forEach
        val base = info.baseIntent
        if (base.component?.className == AppActivity::class.java.name && base.data == link && taskId(info) != except) task.finishAndRemoveTask()
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun taskId(info: ActivityManager.RecentTaskInfo): Int = if (Build.VERSION.SDK_INT >= 29) info.taskId else info.persistentId
}

/** An app's icon as a picture, for what is drawn outside Compose: the recents card and a pinned shortcut. */
object AppIconBitmap {
  /**
   * The app's glyph on its tone. [corner] is a share of the size (0.5 is round). An [adaptive] icon fills the whole square,
   * since the launcher cuts its own shape, and keeps the glyph inside the middle two thirds, where every shape leaves it.
   */
  fun draw(context: Context, icon: String, sizePx: Int, tone: Int, ink: Int, glyphShare: Float, corner: Float = 0.5f, adaptive: Boolean = false): Bitmap {
    val bitmap = createBitmap(sizePx, sizePx)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tone }
    val size = sizePx.toFloat()
    if (adaptive) canvas.drawRect(0f, 0f, size, size, paint) else canvas.drawRoundRect(RectF(0f, 0f, size, size), size * corner, size * corner, paint)
    // An adaptive icon shows only its middle 72 of 108 units, so the glyph is sized against that.
    val visible = if (adaptive) size * 72f / 108f else size
    val g = (visible * glyphShare).roundToInt()
    val start = ((size - g) / 2f).roundToInt().toFloat()
    if (!Lucide.draw(context, icon, canvas, start, start, g.toFloat(), ink)) Lucide.draw(context, "layout-grid", canvas, start, start, g.toFloat(), ink)
    return bitmap
  }
}

/**
 * Pinned shortcuts to an app on the phone's own launcher. A shortcut opens the app by its id, like its icon on Medra's home.
 * When the app is deleted its shortcuts are turned off (a launcher keeps them until the person removes them); each
 * shortcut's id carries the app's incarnation, so an app made later under the same id pins a new one instead of meeting
 * the turned-off one.
 */
object AppShortcuts {
  private const val PREFIX = "app:"

  fun idFor(app: MedraApp): String = "$PREFIX${app.id}:${app.incarnation.hashCode().toUInt().toString(16)}"

  /** Whether the phone's launcher takes pinned shortcuts. When Medra is the launcher it does not: the app goes on Medra's home instead. */
  fun canPin(context: Context): Boolean = ShortcutManagerCompat.isRequestPinShortcutSupported(context)

  /** Asks the launcher to pin a shortcut that opens [app]'s task. The launcher asks the person where; false when it cannot. */
  fun pin(context: Context, app: MedraApp, icon: Bitmap): Boolean {
    if (!canPin(context)) return false
    val info = ShortcutInfoCompat.Builder(context, idFor(app))
      .setShortLabel(app.name.ifBlank { app.templateName })
      .setLongLabel(app.name.ifBlank { app.templateName })
      .setIcon(IconCompat.createWithAdaptiveBitmap(icon))
      .setIntent(AppLaunch.intent(context, app.id))
      .build()
    return runCatching { ShortcutManagerCompat.requestPinShortcut(context, info, null) }.getOrDefault(false)
  }

  /** Turns off every pinned shortcut to the app [id], with [message] for a tap on one. */
  fun disable(context: Context, id: String, message: String) {
    if (Build.VERSION.SDK_INT < 25) return
    runCatching {
      val ids = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED).map { it.id }.filter { it.startsWith("$PREFIX$id:") }
      if (ids.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, ids, message)
    }
  }
}
