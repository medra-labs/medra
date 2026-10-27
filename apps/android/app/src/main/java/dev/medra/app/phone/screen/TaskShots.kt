package dev.medra.app.phone.screen

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import java.io.ByteArrayOutputStream

/**
 * The last screen of the phone's other apps, as the system keeps it for its own recents (a task snapshot), for the cards of
 * Open apps. A launcher cannot read other apps' snapshots; the shell can (it holds READ_FRAME_BUFFER), so this runs only in
 * the process Shizuku starts with the shell's rights ([ScreenHostService]). It asks the system's task manager, a hidden
 * interface reached by reflection as the shell's own tools do, for the recent tasks and each one's snapshot, and never asks
 * it to take a new one: what shows is what the system already had.
 */
object TaskShots {
  /** `ActivityManager.RECENT_IGNORE_UNAVAILABLE`: tasks whose app is gone are left out. */
  private const val IGNORE_UNAVAILABLE = 0x0002

  /** The latest snapshot of each of [packages] that has a recent task, as a JPEG no larger than [maxSide], by package. */
  fun shots(packages: Collection<String>, maxSide: Int, quality: Int, most: Int = 40): Map<String, ByteArray> {
    val manager = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null) ?: return emptyMap()
    val wanted = packages.toSet()
    val out = LinkedHashMap<String, ByteArray>()
    for ((task, pkg) in recentTasks(manager, most)) {
      if (pkg !in wanted || pkg in out) continue
      val picture = runCatching { snapshot(manager, task) }.getOrNull() ?: continue
      out[pkg] = jpeg(picture, maxSide, quality)
      picture.recycle()
    }
    return out
  }

  /**
   * Removes every recent task of [packages] from the system's recents (`removeTask`, which the shell may call: it holds
   * REMOVE_TASKS), as swiping the app away in the phone's own recents does. Says how many went.
   */
  fun remove(packages: Collection<String>, most: Int = 60): Int {
    val manager = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null) ?: return 0
    val wanted = packages.toSet()
    val removeTask = manager.javaClass.methods.first { it.name == "removeTask" && it.parameterTypes.size == 1 }
    return recentTasks(manager, most).count { (task, pkg) -> pkg in wanted && runCatching { removeTask.invoke(manager, task) as? Boolean }.getOrNull() == true }
  }

  /** The recent tasks, latest first, as (task id, the package of its first activity). */
  private fun recentTasks(manager: Any, most: Int): List<Pair<Int, String>> {
    val user = runCatching { android.os.UserHandle::class.java.getMethod("myUserId").invoke(null) as Int }.getOrDefault(0)
    val method = manager.javaClass.methods.first { it.name == "getRecentTasks" && it.parameterTypes.size == 3 }
    val slice = method.invoke(manager, most, IGNORE_UNAVAILABLE, user) ?: return emptyList()
    val list = slice.javaClass.getMethod("getList").invoke(slice) as? List<*> ?: return emptyList()
    return list.mapNotNull { info ->
      info ?: return@mapNotNull null
      val id = runCatching { info.javaClass.getField("taskId").getInt(info) }.getOrNull() ?: return@mapNotNull null
      val base = runCatching { info.javaClass.getField("baseIntent").get(info) as? android.content.Intent }.getOrNull()
      val pkg = base?.component?.packageName ?: runCatching { (info.javaClass.getField("realActivity").get(info) as? android.content.ComponentName)?.packageName }.getOrNull()
      pkg?.let { id to it }
    }
  }

  /** The snapshot the system keeps of [task], full resolution, without taking a new one; null when it has none. */
  private fun snapshot(manager: Any, task: Int): Bitmap? {
    val method = manager.javaClass.methods.filter { it.name == "getTaskSnapshot" }.minByOrNull { it.parameterTypes.size } ?: return null
    val args: Array<Any> = when (method.parameterTypes.size) {
      2 -> arrayOf(task, false)
      3 -> arrayOf(task, false, false)
      else -> return null
    }
    val snap = method.invoke(manager, *args) ?: return null
    val buffer = snap.javaClass.getMethod("getHardwareBuffer").invoke(snap) as? HardwareBuffer ?: return null
    val space = runCatching { snap.javaClass.getMethod("getColorSpace").invoke(snap) as? ColorSpace }.getOrNull() ?: ColorSpace.get(ColorSpace.Named.SRGB)
    val hardware = Bitmap.wrapHardwareBuffer(buffer, space) ?: return null
    return hardware.copy(Bitmap.Config.ARGB_8888, false).also { hardware.recycle(); buffer.close() }
  }

  private fun jpeg(full: Bitmap, maxSide: Int, quality: Int): ByteArray {
    val scale = minOf(1f, maxSide.toFloat() / maxOf(full.width, full.height))
    val small = if (scale < 1f) Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true) else full
    return ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
  }
}
