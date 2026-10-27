package dev.medra.app.debug

import dev.medra.app.phone.screen.TaskShots
import java.io.File

/**
 * A debug build's check that [TaskShots] works with the shell's rights, as it runs under Shizuku, without Shizuku: run it
 * as the shell with the APK on the class path and it writes the last screen of each named package's recent task.
 *
 * ```
 * adb shell 'CLASSPATH=$(pm path dev.medra.app | cut -d: -f2) app_process /system/bin dev.medra.app.debug.TaskShotsProbe com.android.settings'
 * adb pull /data/local/tmp/medra-shot-com.android.settings.jpg
 * adb shell 'CLASSPATH=$(pm path dev.medra.app | cut -d: -f2) app_process /system/bin dev.medra.app.debug.TaskShotsProbe remove com.android.settings'
 * ```
 *
 * It is never in a release build.
 */
object TaskShotsProbe {
  @JvmStatic
  fun main(args: Array<String>) {
    // `remove <packages>` removes their recent tasks, as a card swiped away in Open apps does with Shizuku.
    if (args.firstOrNull() == "remove") {
      println("tasks removed: " + TaskShots.remove(args.drop(1)))
      return
    }
    val shots = TaskShots.shots(args.toList(), 640, 80)
    println("task shots: " + args.joinToString { "$it=" + (shots[it]?.size ?: "none") })
    shots.forEach { (pkg, bytes) -> File("/data/local/tmp/medra-shot-$pkg.jpg").writeBytes(bytes) }
  }
}
