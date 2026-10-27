package dev.medra.app.phone.screen

import dev.medra.app.data.AskCards
import dev.medra.app.data.CardAnswer
import dev.medra.app.phone.PhoneAction
import dev.medra.app.settings.ScreenDriverSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A host that answers saved dumps in turn and keeps what was done on it. */
class FakeScreenHost(private val dumps: MutableList<String>, private val failInput: Boolean = false) : ScreenHost {
  val inputs = mutableListOf<List<String>>()
  val typed = mutableListOf<Triple<Int, Int, String>>()

  override suspend fun dump(): Result<String> = if (dumps.isEmpty()) Result.failure(IllegalStateException("no window")) else Result.success(if (dumps.size > 1) dumps.removeAt(0) else dumps[0])

  override suspend fun input(args: List<String>): Result<Unit> { inputs += args; return if (failInput) Result.failure(IllegalStateException("refused")) else Result.success(Unit) }

  override suspend fun setText(x: Int, y: Int, text: String): Result<Unit> { typed += Triple(x, y, text); return Result.success(Unit) }

  override suspend fun shot(maxSide: Int, quality: Int): Result<ByteArray> = Result.success(byteArrayOf(1, 2, 3))
}

class ScreenDriverTest {
  private fun dump(name: String): String = javaClass.getResource("/screens/$name.xml")!!.readText()

  private fun driver(vararg dumps: String, failInput: Boolean = false): Pair<HostScreenDriver, FakeScreenHost> {
    val host = FakeScreenHost(dumps.toMutableList(), failInput)
    return HostScreenDriver(host, ScreenDriverSettings(), pause = {}) to host
  }

  private fun read(d: HostScreenDriver) = kotlinx.coroutines.runBlocking { (d.read() as ScreenOutcome.Done).screen }

  @Test
  fun aTapGoesToTheMiddleOfTheElementAndAnswersWithANewRead() = runTest {
    val (d, host) = driver(dump("dialog"), dump("list"))
    val first = read(d)
    val ok = first.elements.single { it.text == "OK" }
    val after = d.tap(first.id, ok.i) as ScreenOutcome.Done
    assertEquals(listOf("tap", "840", "1368"), host.inputs.single())
    assertEquals("com.android.settings", after.screen.pkg)
    assertTrue(after.screen.id != first.id)
  }

  @Test
  fun anActionAnswersOnlyOnceTheScreenStoppedChanging() = runTest {
    // After the swipe, the first read is mid-fling (the form), the next two agree (the list).
    val (d, _) = driver(dump("dialog"), dump("form"), dump("list"))
    read(d)
    val after = d.swipe(SwipeDirection.Up) as ScreenOutcome.Done
    assertEquals("com.android.settings", after.screen.pkg)
    assertEquals(UiDump.parse(dump("list"))!!.elements, after.screen.elements)
  }

  @Test
  fun anActionOnAnOlderReadIsRefusedAndDoesNothing() = runTest {
    val (d, host) = driver(dump("dialog"), dump("dialog"))
    val first = read(d)
    val second = read(d)
    val stale = d.tap(first.id, 0) as ScreenOutcome.Failed
    assertEquals(ScreenWhy.STALE, stale.why)
    assertTrue(stale.error, stale.error.contains(second.id))
    assertTrue(host.inputs.isEmpty())
    // An index past the read's elements is refused the same way.
    assertEquals(ScreenWhy.NO_ELEMENT, (d.tap(second.id, 99) as ScreenOutcome.Failed).why)
    // After an action, the read before it is stale too.
    d.back()
    assertEquals(ScreenWhy.STALE, (d.tap(second.id, 0) as ScreenOutcome.Failed).why)
  }

  @Test
  fun aFailedReadLeavesNothingToActOn() = runTest {
    val (d, _) = driver("ERROR: could not get idle state.")
    assertEquals(ScreenWhy.READ_FAILED, (d.read() as ScreenOutcome.Failed).why)
    assertNull(d.last)
  }

  @Test
  fun typingGoesOnlyIntoAFieldAndIsDoneOnlyWhenTheFieldShowsIt() = runTest {
    val typedForm = dump("form").replaceFirst("text=\"Name\" resource-id=\"\" class=\"android.widget.EditText\"", "text=\"Ana\" resource-id=\"\" class=\"android.widget.EditText\"")
    val (d, host) = driver(dump("form"), typedForm)
    val form = read(d)
    val name = form.elements.first { it.role == ElementRole.Field }
    assertEquals(ScreenWhy.NOT_A_FIELD, (d.type(form.id, form.elements.first { it.role == ElementRole.Button }.i, "x") as ScreenOutcome.Failed).why)
    val done = d.type(form.id, name.i, "Ana")
    assertTrue(done.toString(), done is ScreenOutcome.Done)
    assertEquals(Triple(name.bounds.centerX, name.bounds.centerY, "Ana"), host.typed.single())

    val (d2, _) = driver(dump("form"), dump("form"))
    val again = read(d2)
    val missing = d2.type(again.id, again.elements.first { it.role == ElementRole.Field }.i, "Ñandú") as ScreenOutcome.Failed
    assertEquals(ScreenWhy.NOT_TYPED, missing.why)
  }

  @Test
  fun aSwipeCrossesTheMiddleOfTheScreen() = runTest {
    assertEquals(listOf(540, 1920, 540, 480), HostScreenDriver.swipeLine(SwipeDirection.Up, 1080, 2400, 0.6f))
    assertEquals(listOf(540, 480, 540, 1920), HostScreenDriver.swipeLine(SwipeDirection.Down, 1080, 2400, 0.6f))
    assertEquals(listOf(864, 1200, 216, 1200), HostScreenDriver.swipeLine(SwipeDirection.Left, 1080, 2400, 0.6f))
    assertEquals(listOf(216, 1200, 864, 1200), HostScreenDriver.swipeLine(SwipeDirection.Right, 1080, 2400, 0.6f))
    val (d, host) = driver(dump("list"))
    d.swipe(SwipeDirection.Up)
    assertEquals(listOf("swipe", "540", "1920", "540", "480", "300"), host.inputs.single())
  }

  @Test
  fun everyStatusOfShizukuHasOneMeaningAndOneFix() {
    // installed, running, granted -> status
    val table = listOf(
      Triple(false, false, false) to ShizukuStatus.NotInstalled,
      Triple(true, false, false) to ShizukuStatus.NotRunning,
      Triple(true, false, true) to ShizukuStatus.NotRunning,
      Triple(true, true, false) to ShizukuStatus.NoPermission,
      Triple(true, true, true) to ShizukuStatus.Ready,
      // Sui runs Shizuku without its app.
      Triple(false, true, false) to ShizukuStatus.NoPermission,
      Triple(false, true, true) to ShizukuStatus.Ready,
    )
    for ((input, expected) in table) assertEquals(input.toString(), expected, ShizukuStatus.of(input.first, input.second, input.third))
    assertEquals(ShizukuStatus.entries.size, ShizukuStatus.entries.map { it.fix }.distinct().size)
    assertEquals(ShizukuStatus.entries.size, ShizukuStatus.entries.map { it.wire }.distinct().size)
  }

  @Test
  fun theGateLetsAnAgentInOnlyWhenThePersonSaidYesHasNotStoppedItAndShizukuIsReady() {
    for (status in ShizukuStatus.entries) for (halted in listOf(false, true)) {
      assertEquals(SCREEN_OFF, screenGate(false, status, halted))
      val expected = when {
        halted -> SCREEN_STOPPED
        status == ShizukuStatus.Ready -> null
        else -> status.wire
      }
      assertEquals("$status halted=$halted", expected, screenGate(true, status, halted))
    }
  }

  @Test
  fun everyScreenActionAnswersAsTheServerReadsIt() = runTest {
    val (d, _) = driver(dump("dialog"), dump("list"))
    var gate: String? = null
    val actions = ScreenActions(d) { gate }
    fun act(kind: String, vararg fields: Pair<String, Any>) = PhoneAction(kind, JsonObject(fields.associate { (k, v) -> k to if (v is Number) JsonPrimitive(v) else if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v.toString()) }), "")

    val read = actions.perform(ScreenKind.Read, act("screen_read"))
    val wire = AskCards.json(CardAnswer.Phone(read))
    assertEquals(true, wire["done"]!!.jsonPrimitive.content.toBoolean())
    val screen = wire["screen"]!!.jsonObject
    assertEquals(setOf("id", "package", "elements"), screen.keys)
    val first = screen["elements"]!!.jsonArray.first().jsonObject
    assertEquals(setOf("i", "role", "text", "hint", "enabled", "focused", "bounds"), first.keys)
    assertEquals(4, (first["bounds"] as JsonArray).size)
    assertNull(wire["shot"])

    val id = screen["id"]!!.jsonPrimitive.content
    val tapped = AskCards.json(CardAnswer.Phone(actions.perform(ScreenKind.Tap, act("screen_tap", "screen_id" to id, "index" to 3, "shot" to true))))
    assertEquals("com.android.settings", tapped["screen"]!!.jsonObject["package"]!!.jsonPrimitive.content)
    assertEquals("AQID", tapped["shot"]!!.jsonPrimitive.content)

    val stale = actions.perform(ScreenKind.Tap, act("screen_tap", "screen_id" to id, "index" to 3))
    assertFalse(stale.done)
    assertEquals(ScreenWhy.STALE, stale.why)
    assertEquals(ScreenWhy.INVALID, actions.perform(ScreenKind.Swipe, act("screen_swipe", "direction" to "sideways")).why)

    gate = ShizukuStatus.NotRunning.wire
    val refused = AskCards.json(CardAnswer.Phone(actions.perform(ScreenKind.Read, act("screen_read"))))
    assertEquals("false", refused["done"]!!.jsonPrimitive.content)
    assertEquals("not_running", refused["why"]!!.jsonPrimitive.content)
    // Every kind the server sends is one the phone knows, and only screen actions skip waiting for Medra in front.
    assertEquals(listOf("screen_read", "screen_tap", "screen_type", "screen_swipe", "screen_back"), ScreenKind.entries.map { it.wire })
    assertTrue(ScreenKind.entries.none { act(it.wire).needsFront })
    assertTrue(act("open_app").needsFront)
  }
}
