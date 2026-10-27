package dev.medra.app.phone.screen

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.HandlerThread
import android.os.Looper
import android.util.Xml
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.io.StringWriter
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.system.exitProcess

/**
 * The screen service Shizuku starts in a process of its own with the shell's rights (a Shizuku "user service"), so the
 * phone can read and act on its own screen as ADB would. It reads the screen through UiAutomation, the way `uiautomator
 * dump` does, but without its rule that the screen be idle first: a dump fails outright on any screen with a blinking
 * cursor, which is every form being filled (docs/DECISIONS.md, "Reading the screen through UiAutomation"). It writes the
 * same XML, so one reader ([UiDump]) serves both. Taps, keys and swipes go through `input`; text is set on the field itself,
 * since `input text` takes no letter outside ASCII.
 *
 * Nothing here runs in Medra's own process: Shizuku loads this class from Medra's APK into the shell's.
 */
class ScreenHostService() : IScreenHost.Stub() {
  @Suppress("unused") // Shizuku calls this one when it is there, with a context of Medra's package.
  constructor(context: Context) : this() { this.context = context }

  private var context: Context? = null
  private val thread = HandlerThread("medra-screen").apply { start() }

  @Volatile private var automation: UiAutomation? = null

  /** The UiAutomation of this process, connected once: a hidden class, reached by reflection as the shell's tools do. */
  @Synchronized
  private fun automation(): UiAutomation {
    automation?.let { return it }
    val connectionClass = Class.forName("android.app.UiAutomationConnection")
    val connection = connectionClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
    val iface = Class.forName("android.app.IUiAutomationConnection")
    val ctors = UiAutomation::class.java.declaredConstructors
    val made = ctors.firstOrNull { it.parameterTypes.contentEquals(arrayOf(Looper::class.java, iface)) }?.let {
      it.isAccessible = true
      it.newInstance(thread.looper, connection)
    } ?: ctors.first { it.parameterTypes.contentEquals(arrayOf(Context::class.java, iface)) }.let {
      it.isAccessible = true
      it.newInstance(context ?: error("no context for UiAutomation"), connection)
    }
    val ua = made as UiAutomation
    // Other accessibility services (a screen reader) keep running while Medra reads the screen.
    val dontSuppress = 1
    runCatching { UiAutomation::class.java.getDeclaredMethod("connect", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(ua, dontSuppress) }
      .recoverCatching { UiAutomation::class.java.getDeclaredMethod("connect").apply { isAccessible = true }.invoke(ua) }
      .getOrThrow()
    ua.serviceInfo = ua.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
    automation = ua
    return ua
  }

  private fun failed(e: Throwable): Bundle = Bundle().apply { putString("error", (e.cause ?: e).let { "${it.javaClass.simpleName}: ${it.message}" }) }

  override fun destroy() {
    runCatching { automation?.let { UiAutomation::class.java.getDeclaredMethod("disconnect").apply { isAccessible = true }.invoke(it) } }
    exitProcess(0)
  }

  override fun dump(idleMillis: Long, idleTimeoutMillis: Long): Bundle = try {
    val ua = automation()
    // A screen that never goes quiet (a cursor, a spinner) is read as it is once the wait runs out.
    try { ua.waitForIdle(idleMillis, idleTimeoutMillis) } catch (_: TimeoutException) {}
    val root = ua.rootInActiveWindow ?: error("no window in front")
    val screen = Rect()
    for (w in runCatching { ua.windows }.getOrDefault(emptyList())) { val r = Rect(); w.getBoundsInScreen(r); screen.union(r) }
    if (screen.isEmpty) root.getBoundsInScreen(screen)
    Bundle().apply { putString("xml", xmlOf(root, screen)) }
  } catch (e: Throwable) {
    failed(e)
  }

  /** The window as `uiautomator dump` writes it, with the screen's size on the hierarchy, leaving out what is not shown. */
  private fun xmlOf(root: AccessibilityNodeInfo, screen: Rect): String {
    val out = StringWriter()
    val xml = Xml.newSerializer()
    xml.setOutput(out)
    xml.startDocument("UTF-8", true)
    xml.startTag("", "hierarchy")
    xml.attribute("", "rotation", "0")
    xml.attribute("", "width", screen.width().toString())
    xml.attribute("", "height", screen.height().toString())
    fun node(n: AccessibilityNodeInfo, index: Int, depth: Int) {
      if (depth > MAX_DEPTH || !n.isVisibleToUser) return
      val r = Rect()
      n.getBoundsInScreen(r)
      xml.startTag("", "node")
      xml.attribute("", "index", index.toString())
      xml.attribute("", "text", safe(n.text))
      xml.attribute("", "resource-id", safe(n.viewIdResourceName))
      xml.attribute("", "class", safe(n.className))
      xml.attribute("", "package", safe(n.packageName))
      xml.attribute("", "content-desc", safe(n.contentDescription))
      xml.attribute("", "checkable", n.isCheckable.toString())
      xml.attribute("", "checked", n.isChecked.toString())
      xml.attribute("", "clickable", n.isClickable.toString())
      xml.attribute("", "enabled", n.isEnabled.toString())
      xml.attribute("", "focusable", n.isFocusable.toString())
      xml.attribute("", "focused", n.isFocused.toString())
      xml.attribute("", "scrollable", n.isScrollable.toString())
      xml.attribute("", "long-clickable", n.isLongClickable.toString())
      xml.attribute("", "password", n.isPassword.toString())
      xml.attribute("", "editable", n.isEditable.toString())
      xml.attribute("", "selected", n.isSelected.toString())
      xml.attribute("", "bounds", "[${r.left},${r.top}][${r.right},${r.bottom}]")
      xml.attribute("", "hint", safe(if (android.os.Build.VERSION.SDK_INT >= 26) n.hintText else null))
      for (i in 0 until n.childCount) n.getChild(i)?.let { node(it, i, depth + 1) }
      xml.endTag("", "node")
    }
    node(root, 0, 0)
    xml.endTag("", "hierarchy")
    xml.endDocument()
    return out.toString()
  }

  /** A text as an XML attribute takes it: characters XML cannot hold are left out. */
  private fun safe(text: CharSequence?): String =
    text?.toString()?.filter { it == '\t' || it == '\n' || it == '\r' || it >= ' ' && it != '￾' && it != '￿' }.orEmpty()

  override fun input(args: Array<String>, timeoutMillis: Long): Bundle = try {
    val process = ProcessBuilder(listOf("input") + args).redirectErrorStream(true).start()
    val finished = process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
    if (!finished) {
      process.destroy()
      Bundle().apply { putString("error", "input ${args.firstOrNull()} took longer than $timeoutMillis ms") }
    } else {
      val said = process.inputStream.bufferedReader().readText().trim()
      // `input` prints an exception and still exits 0 when it refuses: what it said decides.
      if (process.exitValue() != 0 || said.contains("Exception")) Bundle().apply { putString("error", said.lines().firstOrNull().orEmpty().ifEmpty { "input failed" }) } else Bundle()
    }
  } catch (e: Throwable) {
    failed(e)
  }

  override fun setText(x: Int, y: Int, text: String): Bundle = try {
    val root = automation().rootInActiveWindow ?: error("no window in front")
    val field = editableAt(root, x, y) ?: error("no field at $x,$y")
    val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
    if (field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) Bundle() else Bundle().apply { putString("error", "the field refused the text") }
  } catch (e: Throwable) {
    failed(e)
  }

  /** The deepest editable element whose bounds hold (x, y). */
  private fun editableAt(n: AccessibilityNodeInfo, x: Int, y: Int, depth: Int = 0): AccessibilityNodeInfo? {
    if (depth > MAX_DEPTH) return null
    val r = Rect()
    n.getBoundsInScreen(r)
    if (!r.contains(x, y)) return null
    for (i in 0 until n.childCount) n.getChild(i)?.let { c -> editableAt(c, x, y, depth + 1)?.let { return it } }
    return n.takeIf { it.isEditable }
  }

  override fun shot(maxSide: Int, quality: Int): Bundle = try {
    val full = automation().takeScreenshot() ?: error("no screenshot")
    val scale = minOf(1f, maxSide.toFloat() / maxOf(full.width, full.height))
    val small = if (scale < 1f) Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true) else full
    val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
    Bundle().apply { putByteArray("jpeg", bytes) }
  } catch (e: Throwable) {
    failed(e)
  }

  override fun taskShots(packages: Array<String>, maxSide: Int, quality: Int): Bundle = try {
    Bundle().apply { TaskShots.shots(packages.toList(), maxSide, quality).forEach { (pkg, bytes) -> putByteArray(pkg, bytes) } }
  } catch (e: Throwable) {
    failed(e)
  }

  override fun removeTasks(packages: Array<String>): Bundle = try {
    Bundle().apply { putInt("removed", TaskShots.remove(packages.toList())) }
  } catch (e: Throwable) {
    failed(e)
  }

  private companion object {
    /** Deeper than any real screen; it stops a tree that loops from never ending. */
    const val MAX_DEPTH = 80
  }
}
