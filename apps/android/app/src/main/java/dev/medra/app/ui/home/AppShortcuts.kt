package dev.medra.app.ui.home

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.os.Process
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/** One of an app's own shortcuts, as the system lists it for the home: its name, its picture and its id. */
class AppShortcut(val packageName: String, val id: String, val label: String, val image: ImageBitmap?)

/**
 * An app's shortcuts through the system's LauncherApps, the way any launcher reads them: the ones the app declares and the
 * ones it adds while it runs, then pinned ones, at most [max]. The system only answers the phone's launcher, so while Medra
 * is not the home screen the list is empty and the popup shows only the system's actions.
 */
@androidx.annotation.RequiresApi(25)
private object ShortcutsImpl {
  private fun launcherApps(context: Context): LauncherApps? = context.getSystemService(LauncherApps::class.java)

  fun of(context: Context, packageName: String, max: Int, iconPx: Int): List<AppShortcut> {
    val apps = launcherApps(context) ?: return emptyList()
    if (!runCatching { apps.hasShortcutHostPermission() }.getOrDefault(false)) return emptyList()
    val query = LauncherApps.ShortcutQuery().setPackage(packageName)
      .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
    val found = runCatching { apps.getShortcuts(query, Process.myUserHandle()) }.getOrNull().orEmpty()
    return found.filter { it.isEnabled }.sortedWith(compareBy<ShortcutInfo>({ !it.isDeclaredInManifest }, { it.rank })).take(max.coerceAtLeast(0)).map { info ->
      val icon = runCatching { apps.getShortcutIconDrawable(info, context.resources.displayMetrics.densityDpi)?.toBitmap(iconPx, iconPx)?.asImageBitmap() }.getOrNull()
      AppShortcut(packageName, info.id, (info.shortLabel ?: info.longLabel ?: "").toString(), icon)
    }
  }

  /** Opens a shortcut, from the box it was tapped in so the system can grow it from there. */
  fun open(context: Context, packageName: String, id: String, from: Rect? = null): Boolean =
    runCatching { launcherApps(context)?.startShortcut(packageName, id, from, null, Process.myUserHandle()); true }.getOrDefault(false)

  /** The picture of a pinned shortcut, read again when the home draws it. */
  fun image(context: Context, packageName: String, id: String, iconPx: Int): ImageBitmap? {
    val apps = launcherApps(context) ?: return null
    if (!runCatching { apps.hasShortcutHostPermission() }.getOrDefault(false)) return null
    val query = LauncherApps.ShortcutQuery().setPackage(packageName).setShortcutIds(listOf(id))
      .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
    val info = runCatching { apps.getShortcuts(query, Process.myUserHandle()) }.getOrNull()?.firstOrNull() ?: return null
    return runCatching { apps.getShortcutIconDrawable(info, context.resources.displayMetrics.densityDpi)?.toBitmap(iconPx, iconPx)?.asImageBitmap() }.getOrNull()
  }

  /** Tells the system the home keeps this shortcut, so the app does not take it away while it is pinned. */
  fun pin(context: Context, packageName: String, ids: List<String>) {
    runCatching { launcherApps(context)?.pinShortcuts(packageName, ids, Process.myUserHandle()) }
  }
}

/** [ShortcutsImpl] behind the version check: Android 7.0 (API 24) has no shortcuts, so there the lists are empty. */
object AppShortcuts {
  @get:androidx.annotation.ChecksSdkIntAtLeast(api = 25)
  private val on get() = android.os.Build.VERSION.SDK_INT >= 25

  fun of(context: Context, packageName: String, max: Int, iconPx: Int): List<AppShortcut> = if (on) ShortcutsImpl.of(context, packageName, max, iconPx) else emptyList()

  fun open(context: Context, packageName: String, id: String, from: Rect? = null): Boolean = on && ShortcutsImpl.open(context, packageName, id, from)

  fun image(context: Context, packageName: String, id: String, iconPx: Int): ImageBitmap? = if (on) ShortcutsImpl.image(context, packageName, id, iconPx) else null

  fun pin(context: Context, packageName: String, ids: List<String>) { if (on) ShortcutsImpl.pin(context, packageName, ids) }
}
