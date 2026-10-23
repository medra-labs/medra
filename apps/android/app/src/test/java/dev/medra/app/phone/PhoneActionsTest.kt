package dev.medra.app.phone

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import dev.medra.app.data.AppEntry
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * Every kind of phone action over one table (services/tests/test_phone.py has the server's side): the intent it builds,
 * what it needs from Android, and what it reports when no app handles it, when nothing comes up and when it shows.
 */
@RunWith(RobolectricTestRunner::class)
class PhoneActionsTest {
  private val context = ApplicationProvider.getApplicationContext<Application>()
  private val apps = listOf(AppEntry("WhatsApp", "com.whatsapp"), AppEntry("Google", "com.google.search"), AppEntry("Google Maps", "com.google.maps"), AppEntry("Cámara", "com.camera"))
  private fun params(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

  /** One row per kind: its fields as the server sends them, and what the intent it builds must hold. */
  private data class Row(val kind: PhoneKind, val params: String, val check: (Intent) -> Unit)

  private fun JsonObject.action(kind: PhoneKind) = PhoneAction(kind.wire, this, "line")

  private val zone = ZoneId.of("Europe/Madrid")

  private val table = listOf(
    Row(PhoneKind.OpenApp, """{"name":"whatsapp"}""") { assertEquals("com.whatsapp", it.`package` ?: it.component?.packageName) },
    Row(PhoneKind.Alarm, """{"hour":7,"minute":0,"label":"Gimnasio","days":[1,7]}""") {
      assertEquals(AlarmClock.ACTION_SET_ALARM, it.action)
      assertEquals(7, it.getIntExtra(AlarmClock.EXTRA_HOUR, -1))
      assertEquals(0, it.getIntExtra(AlarmClock.EXTRA_MINUTES, -1))
      assertEquals("Gimnasio", it.getStringExtra(AlarmClock.EXTRA_MESSAGE))
      // Monday and Sunday, as java.util.Calendar counts them.
      assertEquals(arrayListOf(2, 1), it.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS))
      assertFalse("the clock shows the alarm", it.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, true))
    },
    Row(PhoneKind.Timer, """{"seconds":600,"label":"Pasta"}""") {
      assertEquals(AlarmClock.ACTION_SET_TIMER, it.action)
      assertEquals(600, it.getIntExtra(AlarmClock.EXTRA_LENGTH, -1))
      assertFalse(it.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, true))
    },
    Row(PhoneKind.Event, """{"title":"Dentista","start":"2026-10-24T18:00","end":"2026-10-24T19:00","location":"Vigo"}""") {
      assertEquals(Intent.ACTION_INSERT, it.action)
      assertEquals(CalendarContract.Events.CONTENT_URI, it.data)
      assertEquals("Dentista", it.getStringExtra(CalendarContract.Events.TITLE))
      assertEquals("Vigo", it.getStringExtra(CalendarContract.Events.EVENT_LOCATION))
      assertEquals(LocalDateTime.parse("2026-10-24T18:00").atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), it.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0))
      assertEquals(3_600_000L, it.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0) - it.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0))
    },
    Row(PhoneKind.Map, """{"place":"Praza de España, Vigo","directions":true,"mode":"walking"}""") {
      assertEquals(Intent.ACTION_VIEW, it.action)
      assertTrue(it.dataString!!, it.dataString!!.contains("destination=Praza%20de%20Espa%C3%B1a%2C%20Vigo") && it.dataString!!.contains("travelmode=walking"))
    },
    Row(PhoneKind.Share, """{"text":"Nos vemos a las 8"}""") {
      assertEquals(Intent.ACTION_CHOOSER, it.action)
      val inner = it.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
      assertEquals(Intent.ACTION_SEND, inner.action)
      assertEquals("Nos vemos a las 8", inner.getStringExtra(Intent.EXTRA_TEXT))
    },
    Row(PhoneKind.Dial, """{"number":"+34 600 123 456"}""") {
      // Only ever ACTION_DIAL: the person calls.
      assertEquals(Intent.ACTION_DIAL, it.action)
      assertEquals("tel", it.data?.scheme)
      assertEquals("+34600123456", it.data?.schemeSpecificPart)
    },
    Row(PhoneKind.Email, """{"to":["ana@example.org"],"subject":"La cena","body":"¿El viernes?"}""") {
      assertEquals(Intent.ACTION_SENDTO, it.action)
      assertEquals("mailto:ana@example.org", it.dataString)
      assertEquals("La cena", it.getStringExtra(Intent.EXTRA_SUBJECT))
      assertEquals("¿El viernes?", it.getStringExtra(Intent.EXTRA_TEXT))
    },
    Row(PhoneKind.Sms, """{"to":"600 123 456","body":"Llego en 10"}""") {
      assertEquals(Intent.ACTION_SENDTO, it.action)
      assertEquals("smsto", it.data?.scheme)
      assertEquals("600123456", it.data?.schemeSpecificPart)
      assertEquals("Llego en 10", it.getStringExtra("sms_body"))
    },
    Row(PhoneKind.Url, """{"url":"https://www.vitrasa.es/horarios"}""") {
      assertEquals(Intent.ACTION_VIEW, it.action)
      assertEquals("https://www.vitrasa.es/horarios", it.dataString)
      assertTrue(it.hasCategory(Intent.CATEGORY_BROWSABLE))
    },
    Row(PhoneKind.Settings, """{"page":"wifi"}""") { assertEquals(Settings.ACTION_WIFI_SETTINGS, it.action) },
  )

  private val launch: (String) -> Intent? = { pkg -> Intent(Intent.ACTION_MAIN).setPackage(pkg) }

  @Before
  fun grant() {
    shadowOf(context).grantPermissions("com.android.alarm.permission.SET_ALARM")
  }

  @Test
  fun theTableHoldsEveryKind() {
    assertEquals(PhoneKind.entries.toSet(), table.map { it.kind }.toSet())
  }

  @Test
  fun everyKindBuildsItsIntent() {
    for (row in table) {
      val built = PhoneActions.build(row.kind, params(row.params), apps, launch)
      assertTrue("${row.kind} built $built", built is Built.Ready)
      row.check((built as Built.Ready).intent)
    }
  }

  @Test
  fun everyPermissionAKindNeedsIsInTheManifest() {
    @Suppress("DEPRECATION")
    val declared = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
    for (kind in PhoneKind.entries) kind.needs?.let { assertTrue("$kind needs $it", it in declared) }
  }

  private fun perform(row: Row, start: (Intent) -> Unit, shown: Boolean): PhoneResult = runBlocking {
    PhoneActions.perform(context, params(row.params).action(row.kind), { apps }, start = start, shown = { shown }, launch = launch)
  }

  @Test
  fun everyKindSaysSoWhenNoAppCanHandleIt() {
    for (row in table) {
      val result = perform(row, { throw ActivityNotFoundException() }, shown = true)
      assertFalse(row.kind.toString(), result.done)
      assertEquals(row.kind.toString(), PhoneResult.NO_APP, result.why)
    }
  }

  @Test
  fun everyKindIsDoneOnlyWhenAnotherScreenCameUp() {
    for (row in table) {
      val started = ArrayList<Intent>()
      assertEquals(row.kind.toString(), PhoneResult.NOT_SHOWN, perform(row, { started += it }, shown = false).why)
      assertEquals(1, started.size)
      val done = perform(row, {}, shown = true)
      assertTrue(row.kind.toString(), done.done)
    }
  }

  @Test
  fun aSettingsPageThePhoneLacksFallsBackToOneItHas() {
    val row = Row(PhoneKind.Settings, """{"page":"nfc"}""") {}
    val started = ArrayList<String?>()
    val result = perform(row, { started += it.action; if (it.action == Settings.ACTION_NFC_SETTINGS) throw ActivityNotFoundException() }, shown = true)
    assertTrue(result.done)
    assertEquals(listOf(Settings.ACTION_NFC_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS), started)
  }

  @Test
  fun withoutItsPermissionAnAlarmIsNotTried() {
    shadowOf(context).denyPermissions("com.android.alarm.permission.SET_ALARM")
    val result = perform(table.first { it.kind == PhoneKind.Alarm }, { error("not started") }, shown = true)
    assertEquals(PhoneResult.FAILED, result.why)
  }

  @Test
  fun anAppIsFoundByItsNameAccentsAndCaseAside() {
    assertEquals("com.camera", PhoneActions.findApp("camara", apps).first?.packageName)
    // "Google" is one app's whole name, so it is that one and not Google Maps.
    assertEquals("com.google.search", PhoneActions.findApp("google", apps).first?.packageName)
    val several = PhoneActions.findApp("goo", apps)
    assertNull(several.first)
    assertEquals(PhoneResult.SEVERAL, several.second?.why)
    assertEquals(listOf("Google", "Google Maps"), several.second?.candidates)
    val none = PhoneActions.findApp("Telegram", apps)
    assertEquals(PhoneResult.NO_MATCH, none.second?.why)
    assertEquals("Telegram", none.second?.name)
  }

  @Test
  fun fieldsThatCannotBeReadAreNeverStarted() {
    for ((kind, json) in listOf(PhoneKind.Alarm to """{"hour":25,"minute":0}""", PhoneKind.Url to """{"url":"file:///sdcard/x"}""", PhoneKind.Dial to """{"number":"abc"}""", PhoneKind.Event to """{"title":"x","start":"mañana"}""", PhoneKind.Settings to """{"page":"root"}""")) {
      val built = PhoneActions.build(kind, params(json), apps, launch)
      assertTrue("$kind $json", built is Built.Refused)
    }
  }

  @Test
  fun aWholeDayEventLastsTheDay() {
    val built = PhoneActions.event(params("""{"title":"Fiesta","start":"2026-10-24"}"""), zone) as Built.Ready
    assertTrue(built.intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false))
    assertEquals(86_400_000L, built.intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0) - built.intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0))
  }

  @Test
  fun anOpenedAppIsNamedByItsLabel() {
    val result = runBlocking { PhoneActions.perform(context, params("""{"name":"WhatsApp"}""").action(PhoneKind.OpenApp), { apps }, start = {}, shown = { true }, launch = launch) }
    assertNotNull(result.app)
    assertEquals("WhatsApp", result.app)
  }

  /** Every target an `open_app` can carry, and what opening it does: inside Medra, or the installed app by its name. */
  @Test
  fun everyTargetOfOpeningAnAppGoesTheWayItSays() {
    data class Target(val json: String, val target: PhoneTarget, val inside: String?)
    val table = listOf(
      Target("""{"kind":"medra","id":"agua","name":"Agua"}""", PhoneTarget.Medra("agua", "Agua"), "agua"),
      Target("""{"kind":"installed"}""", PhoneTarget.Installed, null),
      // A Medra app without an id, or a kind this phone does not know, is looked for among the installed apps.
      Target("""{"kind":"medra","name":"Agua"}""", PhoneTarget.Installed, null),
      Target("""{"kind":"web"}""", PhoneTarget.Installed, null),
    )
    for (row in table) {
      val asked = params("""{"id":"q","kind":"phone","action":"open_app","params":{"name":"WhatsApp"},"title":"Abrir","target":${row.json},"until":"2026-10-23T22:00:00+02:00"}""")
      val action = PhoneAction.of(asked)!!
      assertEquals(row.json, row.target, action.target)
      assertEquals("2026-10-23T22:00:00+02:00", action.until)
      val opened = ArrayList<String>()
      val started = ArrayList<Intent>()
      val result = runBlocking { PhoneActions.perform(context, action, { apps }, start = { started += it }, shown = { true }, launch = launch, inside = { opened += it }, insideShown = { it == "agua" }) }
      assertTrue(row.json, result.done)
      if (row.inside != null) {
        assertEquals(listOf(row.inside), opened)
        assertTrue("nothing installed is started for one of Medra's apps", started.isEmpty())
        assertEquals("Agua", result.app)
      } else {
        assertTrue(opened.isEmpty())
        assertEquals("WhatsApp", result.app)
      }
    }
    // Opened, but its screen never came up: it says so, and is not done.
    val agua = PhoneAction("open_app", params("""{"name":"Agua"}"""), "Abrir Agua", PhoneTarget.Medra("agua", "Agua"))
    val unseen = runBlocking { PhoneActions.perform(context, agua, { apps }, inside = {}, insideShown = { false }) }
    assertEquals(PhoneResult.NOT_SHOWN, unseen.why)
    // One of the person's apps wins over an installed app of the same name, and needs no list of installed apps.
    val both = runBlocking { PhoneActions.perform(context, agua, { error("the installed apps are not read") }, inside = {}, insideShown = { true }) }
    assertTrue(both.done)
  }

  @Test
  fun everyServerToolNamesItsKind() {
    for (kind in PhoneKind.entries) assertEquals(kind, PhoneKind.ofTool(kind.tool))
    assertEquals(PhoneKind.Url, PhoneKind.ofTool("phone_open_url"))
    assertNull(PhoneKind.ofTool("phone_teleport"))
  }

  @Test
  fun anActionAndWhatCameOfItReadAsTheServerWritesThem() {
    val asked = params("""{"id":"ask_1","kind":"phone","action":"alarm","params":{"hour":7,"minute":0},"title":"Poner una alarma a las 7:00","detail":""}""")
    val card = dev.medra.app.data.AskCards.card(asked) as dev.medra.app.data.AskCard.Phone
    assertEquals(PhoneAction("alarm", params("""{"hour":7,"minute":0}"""), "Poner una alarma a las 7:00"), card.action)
    val result = PhoneResult(false, PhoneResult.SEVERAL, name = "goo", candidates = listOf("Google", "Google Maps"))
    val sent = dev.medra.app.data.AskCards.json(dev.medra.app.data.CardAnswer.Phone(result))
    assertEquals(dev.medra.app.data.CardAnswer.Phone(result), dev.medra.app.data.AskCards.answer(card, sent))
  }
}
