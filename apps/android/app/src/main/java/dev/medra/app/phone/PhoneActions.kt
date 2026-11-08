package dev.medra.app.phone

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import dev.medra.app.data.AppEntry
import dev.medra.app.settings.PhoneActionSettings
import dev.medra.app.ui.components.PickerSearch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The kinds of action an agent can ask the phone for, as the server's table names them (services/src/medra/tools/phone.py),
 * each with what it needs from Android: a permission the manifest declares ([needs]), and an app that handles its intent,
 * which is found when it starts. None needs a `<queries>` entry: the apps that handle these intents have a launcher icon,
 * which Medra already sees, and one that does not is still started; only its name is not known.
 */
enum class PhoneKind(val wire: String, val needs: String? = null, val tool: String = "phone_$wire") {
  OpenApp("open_app"),
  Alarm("alarm", "com.android.alarm.permission.SET_ALARM"),
  Timer("timer", "com.android.alarm.permission.SET_ALARM"),
  Event("event"),
  Map("map"),
  Share("share"),
  Dial("dial"),
  Email("email"),
  Sms("sms"),
  Url("url", tool = "phone_open_url"),
  Settings("settings");

  companion object {
    fun of(wire: String): PhoneKind? = entries.firstOrNull { it.wire == wire }

    /** The kind a server tool does (`phone_alarm`, `phone_open_url`). */
    fun ofTool(tool: String): PhoneKind? = entries.firstOrNull { it.tool == tool }
  }
}

/**
 * Which app an `open_app` means, as the server found it (services/README.md, "Phone actions"): one of the person's apps in
 * Medra by its whole name, or one installed on the phone, found here by its name.
 */
sealed interface PhoneTarget {
  data class Medra(val id: String, val name: String) : PhoneTarget
  data object Installed : PhoneTarget

  companion object {
    /** The `target` the server sent; a kind this phone does not know, or a Medra app without an id, is an installed one. */
    fun of(o: JsonObject?): PhoneTarget {
      if (o == null) return Installed
      val kind = (o["kind"] as? JsonPrimitive)?.contentOrNull
      val id = (o["id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
      return if (kind == "medra" && id.isNotEmpty()) Medra(id, (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()) else Installed
    }
  }
}

/**
 * What an agent asks the phone to do: the kind, its fields as the server sent them, the line that says it, which app an
 * `open_app` means ([target]) and until when it may still be done ([until], ISO 8601 with its offset, null when not said).
 */
data class PhoneAction(val kind: String, val params: JsonObject, val title: String, val target: PhoneTarget = PhoneTarget.Installed, val until: String? = null, val options: JsonObject = JsonObject(emptyMap()), val line: String = "") {
  /**
   * Whether it needs a Medra screen in front: an intent does, since Android starts another app's screen only from there; a
   * screen action does not, since it acts on whatever app is in front, which is the point.
   */
  val needsFront: Boolean get() = dev.medra.app.phone.screen.ScreenKind.of(kind) == null && HomeKind.of(kind) == null && WidgetKind.of(kind) != WidgetKind.List

  companion object {
    /**
     * An action as the server writes it, in an `ask` event of `kind: phone` or a row of `GET /phone/actions`: the one
     * reader for both, so a queued action is the same action the conversation shows. Null without a kind or fields.
     */
    fun of(o: JsonObject): PhoneAction? {
      val kind = (o["action"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
      val params = o["params"] as? JsonObject ?: return null
      val until = (o["until"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
      // A capability's action (phone/Capabilities.kt) carries how the person set it: the voice's language, how much text.
      // A screen step also carries its few words without the app (`line`), for the run's block and notification.
      return PhoneAction(kind, params, (o["title"] as? JsonPrimitive)?.contentOrNull.orEmpty(), PhoneTarget.of(o["target"] as? JsonObject), until, o["options"] as? JsonObject ?: JsonObject(emptyMap()), (o["line"] as? JsonPrimitive)?.contentOrNull.orEmpty())
    }
  }
}

/**
 * What came of an action, as the phone saw it: [done] with the [app] that showed it (null when it is the system's chooser or
 * a name the phone cannot read), or why nothing showed ([why], one of [PhoneResult.Companion]'s), with the [name] asked for and
 * the [candidates] that matched it when an app's name was not one. A capability's action (phone/Capabilities.kt) gives back
 * its [result] (the text read from a photo), and its [why] is one of [CapError]'s. A screen action (phone/screen/) gives back the
 * [screen] as it is after it, and a [shot] of it in base64 JPEG when asked for.
 */
data class PhoneResult(val done: Boolean, val why: String? = null, val app: String? = null, val name: String? = null, val candidates: List<String> = emptyList(), val error: String? = null, val result: JsonObject? = null, val screen: JsonObject? = null, val shot: String? = null) {
  companion object {
    /** No app on the phone handles the intent. */
    const val NO_APP = "no_app"
    /** No installed app has the name asked for. */
    const val NO_MATCH = "no_match"
    /** Several installed apps match the name asked for. */
    const val SEVERAL = "several"
    /** It started, but nothing came up over Medra in time. */
    const val NOT_SHOWN = "not_shown"
    /** Android refused it, or its fields could not be read. */
    const val FAILED = "failed"
  }
}

/** An intent ready to start (with a [fallback] for a page some phones do not have), or the result when there is none. */
sealed interface Built {
  data class Ready(val intent: Intent, val fallback: Intent? = null, val app: String? = null, val chooser: Boolean = false) : Built
  /** One of the person's apps in Medra, opened inside Medra the way every one of them opens (ui/apps/AppLaunch.kt). */
  data class Inside(val id: String, val name: String) : Built
  data class Refused(val result: PhoneResult) : Built
}

/** The Medra screens in front: none while another app's screen (or the system's chooser) is over Medra. */
object MedraForeground {
  private val resumed = MutableStateFlow(0)
  val count: StateFlow<Int> get() = resumed

  /** The link of the Medra screen resumed last (an app's `medra://app/<id>`), or null for one opened without a link. */
  private val front = MutableStateFlow<String?>(null)

  /** The Medra screen resumed last, while it is resumed, so a screen Medra opens for a call (the photo picker) joins its task. */
  @Volatile private var current: java.lang.ref.WeakReference<Activity>? = null

  fun activity(): Activity? = current?.get()?.takeIf { !it.isFinishing && resumed.value > 0 }

  /** Counts Medra's resumed activities, from the application, for every screen at once. */
  fun track(application: Application) {
    application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
      override fun onActivityResumed(activity: Activity) { front.value = activity.intent?.dataString; current = java.lang.ref.WeakReference(activity); resumed.value += 1 }
      override fun onActivityPaused(activity: Activity) { if (current?.get() === activity) current = null; resumed.value = maxOf(0, resumed.value - 1) }
      override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
      override fun onActivityStarted(activity: Activity) {}
      override fun onActivityStopped(activity: Activity) {}
      override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
      override fun onActivityDestroyed(activity: Activity) {}
    })
  }

  /** Waits up to [millis] for Medra to leave the front. True when another screen came up over it. */
  suspend fun left(millis: Long): Boolean = withTimeoutOrNull(millis) { resumed.first { it == 0 } } != null

  /** Waits up to [millis] for the Medra screen of [link] to be in front. True when it came up. */
  suspend fun showing(link: String, millis: Long): Boolean = withTimeoutOrNull(millis) { front.first { it == link } } != null

  /** Waits up to [millis] for a Medra screen to be in front, so an action starts another screen from the front. */
  suspend fun inFront(millis: Long): Boolean = withTimeoutOrNull(millis) { resumed.first { it > 0 } } != null
}

/**
 * Builds and performs what an agent asks the phone to do. There is one function per kind that builds its intent, and
 * [perform] is the one way every kind goes: build, start, check that another screen really came up, and say what showed.
 * Nothing is sent, saved or called from here: each intent opens the other app's screen filled in, and the person presses
 * its last button there. Dialing is ACTION_DIAL only, never a call.
 */
object PhoneActions {
  private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
  private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
  private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true
  private fun JsonObject.texts(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }

  private fun unreadable(what: String) = Built.Refused(PhoneResult(false, PhoneResult.FAILED, error = "unreadable $what"))

  /**
   * The installed app that [name] means: the one whose name is exactly it, accents and case aside, or else the one that
   * matches best. Several as good are not chosen between: the agent is told their names and asks.
   */
  fun findApp(name: String, apps: List<AppEntry>, settings: PhoneActionSettings = PhoneActionSettings()): Pair<AppEntry?, PhoneResult?> {
    val wanted = PickerSearch.fold(name).trim()
    val exact = apps.filter { PickerSearch.fold(it.label).trim() == wanted }
    if (exact.size == 1) return exact.first() to null
    val ranked = (exact.ifEmpty { apps }).mapNotNull { app -> PickerSearch.rank(name, listOf(app.label))?.let { it to app } }
    val best = ranked.minOfOrNull { it.first } ?: return null to PhoneResult(false, PhoneResult.NO_MATCH, name = name)
    val top = ranked.filter { it.first == best }.map { it.second }.distinctBy { it.packageName }
    return if (top.size == 1) top.first() to null else null to PhoneResult(false, PhoneResult.SEVERAL, name = name, candidates = top.map { it.label }.take(settings.candidates))
  }

  /**
   * The app to open: one of the person's apps in Medra when the server found it by its whole name ([target]), which wins
   * over an installed app of the same name, or else the installed app the name means.
   */
  fun openApp(p: JsonObject, apps: List<AppEntry>, launch: (String) -> Intent?, settings: PhoneActionSettings, target: PhoneTarget = PhoneTarget.Installed): Built {
    if (target is PhoneTarget.Medra) return Built.Inside(target.id, target.name.ifBlank { p.text("name").orEmpty() })
    val name = p.text("name") ?: return unreadable("name")
    val (app, refused) = findApp(name, apps, settings)
    if (app == null) return Built.Refused(refused ?: PhoneResult(false, PhoneResult.NO_MATCH, name = name))
    val intent = launch(app.packageName) ?: return Built.Refused(PhoneResult(false, PhoneResult.NO_APP, name = name))
    return Built.Ready(intent, app = app.label)
  }

  fun alarm(p: JsonObject, settings: PhoneActionSettings): Built {
    val hour = p.int("hour")?.takeIf { it in 0..23 } ?: return unreadable("hour")
    val minute = p.int("minute")?.takeIf { it in 0..59 } ?: return unreadable("minute")
    val intent = Intent(AlarmClock.ACTION_SET_ALARM)
      .putExtra(AlarmClock.EXTRA_HOUR, hour)
      .putExtra(AlarmClock.EXTRA_MINUTES, minute)
      .putExtra(AlarmClock.EXTRA_SKIP_UI, settings.clockSkipsScreen)
    p.text("label")?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
    // From Monday as 1 to Sunday as 7 (ISO), as java.util.Calendar counts them: Sunday is 1, Monday 2.
    val days = (p["days"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull?.takeIf { d -> d in 1..7 } }.distinct().map { it % 7 + 1 }
    if (days.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
    return Built.Ready(intent)
  }

  fun timer(p: JsonObject, settings: PhoneActionSettings): Built {
    val seconds = p.int("seconds")?.takeIf { it in 1..86_400 } ?: return unreadable("seconds")
    val intent = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds).putExtra(AlarmClock.EXTRA_SKIP_UI, settings.clockSkipsScreen)
    p.text("label")?.let { intent.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
    return Built.Ready(intent)
  }

  /** A start or an end: a date and time in the phone's zone, or a whole day, which a calendar keeps at midnight UTC. */
  private fun millisOf(text: String, zone: ZoneId): Pair<Long, Boolean>? =
    runCatching { LocalDateTime.parse(text.replace(' ', 'T')).atZone(zone).toInstant().toEpochMilli() to false }.getOrNull()
      ?: runCatching { LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() to true }.getOrNull()

  fun event(p: JsonObject, zone: ZoneId = ZoneId.systemDefault()): Built {
    val title = p.text("title") ?: return unreadable("title")
    val (start, allDay) = p.text("start")?.let { millisOf(it, zone) } ?: return unreadable("start")
    val end = p.text("end")?.let { millisOf(it, zone)?.first } ?: if (allDay) start + 86_400_000L else null
    val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
      .putExtra(CalendarContract.Events.TITLE, title)
      .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
      .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
    end?.let { intent.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
    p.text("location")?.let { intent.putExtra(CalendarContract.Events.EVENT_LOCATION, it) }
    p.text("notes")?.let { intent.putExtra(CalendarContract.Events.DESCRIPTION, it) }
    return Built.Ready(intent)
  }

  fun map(p: JsonObject, settings: PhoneActionSettings): Built {
    val place = p.text("place") ?: return unreadable("place")
    val mode = p.text("mode")?.takeIf { it in setOf("driving", "walking", "bicycling", "transit") } ?: "driving"
    val link = if (p.flag("directions")) settings.directionsUrl.replace("{mode}", mode) else settings.placeUrl
    return Built.Ready(Intent(Intent.ACTION_VIEW, Uri.parse(link.replace("{place}", Uri.encode(place)))))
  }

  fun share(p: JsonObject, apps: List<AppEntry>, settings: PhoneActionSettings): Built {
    val text = p.text("text") ?: return unreadable("text")
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    val name = p.text("app") ?: return Built.Ready(Intent.createChooser(send, null), chooser = true)
    val (app, refused) = findApp(name, apps, settings)
    if (app == null) return Built.Refused(refused ?: PhoneResult(false, PhoneResult.NO_MATCH, name = name))
    return Built.Ready(send.setPackage(app.packageName), app = app.label)
  }

  fun dial(p: JsonObject): Built {
    val number = p.text("number")?.let { n -> n.filter { it.isDigit() || it in "+*#" } }?.takeIf { it.any(Char::isDigit) } ?: return unreadable("number")
    return Built.Ready(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
  }

  fun email(p: JsonObject): Built {
    val to = p.texts("to").ifEmpty { return unreadable("to") }
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + to.joinToString(",") { Uri.encode(it, "@") }))
      .putExtra(Intent.EXTRA_EMAIL, to.toTypedArray())
    p.text("subject")?.let { intent.putExtra(Intent.EXTRA_SUBJECT, it) }
    p.text("body")?.let { intent.putExtra(Intent.EXTRA_TEXT, it) }
    return Built.Ready(intent)
  }

  fun sms(p: JsonObject): Built {
    val to = p.text("to")?.let { n -> n.filter { it.isDigit() || it == '+' } }?.takeIf { it.any(Char::isDigit) } ?: return unreadable("to")
    val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", to, null))
    p.text("body")?.let { intent.putExtra("sms_body", it) }
    return Built.Ready(intent)
  }

  fun url(p: JsonObject): Built {
    val uri = p.text("url")?.let(Uri::parse)?.takeIf { it.scheme == "https" || it.scheme == "http" } ?: return unreadable("url")
    return Built.Ready(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
  }

  /** Each page of the settings an agent can open, by the name the server gives it, with a page to fall back on. */
  val settingsPages: kotlin.collections.Map<String, Pair<String, String?>> = mapOf(
    "wifi" to (Settings.ACTION_WIFI_SETTINGS to Settings.ACTION_WIRELESS_SETTINGS),
    "bluetooth" to (Settings.ACTION_BLUETOOTH_SETTINGS to Settings.ACTION_WIRELESS_SETTINGS),
    "mobile_data" to ("android.settings.DATA_USAGE_SETTINGS" to Settings.ACTION_WIRELESS_SETTINGS),
    "airplane" to (Settings.ACTION_AIRPLANE_MODE_SETTINGS to Settings.ACTION_WIRELESS_SETTINGS),
    "display" to (Settings.ACTION_DISPLAY_SETTINGS to null),
    "sound" to (Settings.ACTION_SOUND_SETTINGS to null),
    "battery" to (Intent.ACTION_POWER_USAGE_SUMMARY to Settings.ACTION_BATTERY_SAVER_SETTINGS),
    "location" to (Settings.ACTION_LOCATION_SOURCE_SETTINGS to null),
    "notifications" to ("android.settings.NOTIFICATION_SETTINGS" to Settings.ACTION_SETTINGS),
    "do_not_disturb" to ("android.settings.ZEN_MODE_SETTINGS" to Settings.ACTION_SOUND_SETTINGS),
    "apps" to (Settings.ACTION_APPLICATION_SETTINGS to null),
    "storage" to (Settings.ACTION_INTERNAL_STORAGE_SETTINGS to null),
    "date" to (Settings.ACTION_DATE_SETTINGS to null),
    "language" to (Settings.ACTION_LOCALE_SETTINGS to null),
    "accessibility" to (Settings.ACTION_ACCESSIBILITY_SETTINGS to null),
    "security" to (Settings.ACTION_SECURITY_SETTINGS to null),
    "nfc" to (Settings.ACTION_NFC_SETTINGS to Settings.ACTION_WIRELESS_SETTINGS),
    "all" to (Settings.ACTION_SETTINGS to null),
  )

  fun settingsPage(p: JsonObject): Built {
    val (action, fallback) = p.text("page")?.let { settingsPages[it] } ?: return unreadable("page")
    return Built.Ready(Intent(action), fallback?.let(::Intent))
  }

  /** The intent for [action], by its kind: the one place that turns a kind into the function that builds it. */
  fun build(kind: PhoneKind, p: JsonObject, apps: List<AppEntry>, launch: (String) -> Intent?, settings: PhoneActionSettings = PhoneActionSettings(), target: PhoneTarget = PhoneTarget.Installed): Built = when (kind) {
    PhoneKind.OpenApp -> openApp(p, apps, launch, settings, target)
    PhoneKind.Alarm -> alarm(p, settings)
    PhoneKind.Timer -> timer(p, settings)
    PhoneKind.Event -> event(p)
    PhoneKind.Map -> map(p, settings)
    PhoneKind.Share -> share(p, apps, settings)
    PhoneKind.Dial -> dial(p)
    PhoneKind.Email -> email(p)
    PhoneKind.Sms -> sms(p)
    PhoneKind.Url -> url(p)
    PhoneKind.Settings -> settingsPage(p)
  }

  /** The name of the app that will show [intent], or null when it is the system's own chooser or cannot be seen. */
  fun appFor(context: Context, intent: Intent): String? {
    val pm = context.packageManager
    val info = runCatching { pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) }.getOrNull() ?: return null
    val pkg = info.activityInfo?.packageName ?: return null
    if (pkg == "android" || pkg == context.packageName) return null
    return runCatching { info.loadLabel(pm).toString() }.getOrNull()?.takeIf { it.isNotBlank() }
  }

  /**
   * Does [action]: builds its intent, starts it (its fallback when the phone has no such page), and waits for another
   * screen to come up over Medra ([shown]). It reports done only when one did; otherwise why not. One of the person's apps
   * in Medra opens inside Medra ([inside]) and is done once its own screen is in front ([insideShown]). [start], [shown],
   * [launch], [inside] and [insideShown] are the phone's own unless a test gives its stand-ins.
   */
  suspend fun perform(
    context: Context,
    action: PhoneAction,
    apps: suspend () -> List<AppEntry>,
    settings: PhoneActionSettings = PhoneActionSettings(),
    start: (Intent) -> Unit = { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
    shown: suspend () -> Boolean = { MedraForeground.left(settings.shownMillis) },
    launch: (String) -> Intent? = { context.packageManager.getLaunchIntentForPackage(it) },
    inside: (String) -> Unit = { dev.medra.app.ui.apps.AppLaunch.open(context, it) },
    insideShown: suspend (String) -> Boolean = { MedraForeground.showing(dev.medra.app.ui.apps.AppLaunch.link(it).toString(), settings.shownMillis) },
  ): PhoneResult {
    val kind = PhoneKind.of(action.kind) ?: return PhoneResult(false, PhoneResult.FAILED, error = "unknown action ${action.kind}")
    if (kind.needs != null && context.checkSelfPermission(kind.needs) != PackageManager.PERMISSION_GRANTED) {
      return PhoneResult(false, PhoneResult.FAILED, error = "Medra lacks ${kind.needs}")
    }
    val needsApps = kind == PhoneKind.OpenApp && action.target !is PhoneTarget.Medra || kind == PhoneKind.Share && action.params.text("app") != null
    val built = build(kind, action.params, if (needsApps) apps() else emptyList(), launch, settings, action.target)
    if (built is Built.Refused) return built.result
    if (built is Built.Inside) {
      try {
        inside(built.id)
      } catch (e: RuntimeException) {
        return PhoneResult(false, PhoneResult.FAILED, name = built.name, error = e.message ?: "refused")
      }
      return if (insideShown(built.id)) PhoneResult(true, app = built.name) else PhoneResult(false, PhoneResult.NOT_SHOWN, name = built.name)
    }
    val ready = built as Built.Ready
    val started = listOfNotNull(ready.intent, ready.fallback).firstOrNull { intent ->
      try {
        start(intent)
        true
      } catch (_: ActivityNotFoundException) {
        false
      } catch (e: SecurityException) {
        return PhoneResult(false, PhoneResult.FAILED, error = e.message ?: "refused")
      }
    } ?: return PhoneResult(false, PhoneResult.NO_APP)
    if (!shown()) return PhoneResult(false, PhoneResult.NOT_SHOWN)
    return PhoneResult(true, app = ready.app ?: if (ready.chooser) null else appFor(context, started))
  }
}

/** Who performs a phone action for a conversation: the phone itself, or a test's stand-in. */
fun interface PhoneActor {
  suspend fun perform(action: PhoneAction): PhoneResult

  companion object {
    /**
     * The phone's own: its installed apps are read only for an action that names one. A capability (reading a photo,
     * speaking) is done by the phone's small models instead of an intent (phone/Capabilities.kt), and a screen action
     * (reading the screen, a tap) through Shizuku (phone/screen/).
     */
    fun of(context: Context, settings: PhoneActionSettings = PhoneActionSettings()): PhoneActor =
      PhoneActor { action ->
        HomeKind.of(action.kind)?.let { HomeActions.perform(context.applicationContext, action) }
          ?: WidgetKind.of(action.kind)?.let { WidgetActions.perform(context.applicationContext, action) }
          ?: dev.medra.app.phone.screen.ScreenKind.of(action.kind)?.let { dev.medra.app.phone.screen.ScreenActions.of(context.applicationContext).perform(it, action) }
          ?: Capability.of(action.kind)?.let { PhoneCapabilities.perform(context, it, action) }
          ?: PhoneActions.perform(context, action, { dev.medra.app.data.PackageManagerApps(context).launchable() }, settings)
      }
  }
}
