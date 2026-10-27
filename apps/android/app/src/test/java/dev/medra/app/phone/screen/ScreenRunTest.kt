package dev.medra.app.phone.screen

import dev.medra.app.data.AskCard
import dev.medra.app.data.AssistantClient
import dev.medra.app.data.AssistantEvent
import dev.medra.app.ui.chat.ChatTurn
import dev.medra.app.ui.chat.ScreenRunEnd
import dev.medra.app.ui.chat.screenRunOf
import dev.medra.app.ui.chat.stepsShown
import dev.medra.app.ui.chat.turnAfter
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the person sees of an agent using an app (batch 4): the notification's state and the conversation's block. */
class ScreenRunTest {
  private fun line(type: String, text: String) = "data: " + buildJsonObject { put("seq", 1); put("type", type); put("text", text); put("run", "r1") }.toString()

  private fun ask(id: String, kind: String, words: String) = AssistantClient.event(
    line("ask", buildJsonObject { put("id", id); put("kind", "phone"); put("action", kind); put("params", JsonObject(emptyMap())); put("title", "$words en com.android.contacts"); put("line", words) }.toString()),
  ) as AssistantEvent.Ask

  private fun answered(id: String, done: Boolean = true, pkg: String = "com.android.contacts", shot: String? = null) = AssistantClient.event(
    line(
      "answered",
      buildJsonObject {
        put("id", id); put("allow", true)
        put("answer", buildJsonObject {
          put("done", done)
          if (done) put("screen", buildJsonObject { put("id", "s$id"); put("package", pkg); put("elements", kotlinx.serialization.json.JsonArray(emptyList())) }) else put("why", "failed")
          shot?.let { put("shot", it) }
        })
      }.toString(),
    ),
  ) as AssistantEvent.Answered

  @Test
  fun aScreenStepCarriesItsFewWordsAndAStopItsReason() {
    val step = ask("a1", "screen_tap", "Pulsa «Guardar»")
    val action = (step.card as AskCard.Phone).action
    assertEquals("Pulsa «Guardar»", action.line)
    assertTrue(isScreenStep(action.kind))
    assertFalse(isScreenStep("alarm"))
    val stop = AssistantClient.event(line("screen_stop", """{"why": "checker", "package": "com.example", "field": "Fecha"}"""))
    assertEquals(AssistantEvent.ScreenStop("checker", "com.example", "Fecha"), stop)
    assertNull(AssistantClient.event(line("screen_stop", """{}""")))
  }

  @Test
  fun theNotificationFollowsTheRunFromItsFirstStepToItsEnd() {
    var d: Driving? = null
    d = drivingAfter(d, "c1", "Medra", ask("a1", "screen_read", "Mira la pantalla"))
    assertEquals(Driving("c1", "Medra", null, "Mira la pantalla"), d)
    d = drivingAfter(d, "c1", "Medra", answered("a1"))
    assertEquals("com.android.contacts", d!!.pkg)
    d = drivingAfter(d, "c1", "Medra", ask("a2", "screen_tap", "Pulsa «Crear contacto»"))
    assertEquals(Driving("c1", "Medra", "com.android.contacts", "Pulsa «Crear contacto»"), d)
    // Medra itself or the shade over the app never names the run.
    assertEquals(d, drivingAfter(d, "c1", "Medra", answered("x", pkg = "com.android.systemui")))
    assertEquals(d, drivingAfter(d, "c1", "Medra", answered("x", pkg = "dev.medra.app.q")))
    // An intent or a status changes nothing; another conversation's events leave this drive alone.
    assertEquals(d, drivingAfter(d, "c1", "Medra", ask("a3", "alarm", "Alarma")))
    assertEquals(d, drivingAfter(d, "c1", "Medra", AssistantEvent.Status("x")))
    assertEquals(d, drivingAfter(d, "c2", "Otra", AssistantEvent.Done("ok")))
    // Every way a run ends takes the notification away.
    for (end in listOf(AssistantEvent.Done("ok"), AssistantEvent.Failed("x"), AssistantEvent.Stopped, AssistantEvent.ScreenStop("steps"))) {
      assertNull(end.toString(), drivingAfter(d, "c1", "Medra", end))
    }
  }

  private fun turnOf(vararg events: AssistantEvent): ChatTurn = events.fold(ChatTurn("Crea un contacto")) { t, e -> turnAfter(t, e) }

  @Test
  fun theBlockIsOneRunWithItsStepsTheirPicturesAndHowItWent() {
    val running = turnOf(ask("a1", "screen_read", "Mira la pantalla"), answered("a1", shot = "AAAA"), ask("a2", "screen_tap", "Pulsa «Guardar»"))
    val view = screenRunOf(running)!!
    assertEquals(listOf("Mira la pantalla", "Pulsa «Guardar»"), view.steps.map { it.line })
    assertEquals(listOf("AAAA", null), view.steps.map { it.shot })
    assertEquals(listOf(false, true), view.steps.map { it.working })
    assertEquals("com.android.contacts", view.pkg)
    assertEquals(ScreenRunEnd.Working, view.end)

    val done = turnAfter(turnAfter(running, answered("a2")), AssistantEvent.Done("Hecho."))
    assertEquals(ScreenRunEnd.Finished, screenRunOf(done)!!.end)
    val failed = turnAfter(turnAfter(running, answered("a2", done = false)), AssistantEvent.Done("No pude."))
    assertEquals(ScreenRunEnd.Unfinished, screenRunOf(failed)!!.end)
    assertTrue(screenRunOf(failed)!!.steps.last().failed)
  }

  @Test
  fun aRunStoppedByThePersonOrByTheServerSaysWhy() {
    val running = turnOf(ask("a1", "screen_read", "Mira la pantalla"), answered("a1"))
    val parar = turnAfter(running, AssistantEvent.Stopped)
    assertEquals(ScreenRunEnd.Stopped(AssistantEvent.ScreenStop(SCREEN_STOPPED)), screenRunOf(parar)!!.end)
    val checker = turnAfter(turnAfter(running, AssistantEvent.ScreenStop("checker", "com.android.contacts", "Teléfono")), AssistantEvent.Done("Paré."))
    assertEquals(ScreenRunEnd.Stopped(AssistantEvent.ScreenStop("checker", "com.android.contacts", "Teléfono")), screenRunOf(checker)!!.end)
    // A turn that never used the screen has no block, and stopping it marks nothing.
    val plain = turnAfter(ChatTurn("hola"), AssistantEvent.Stopped)
    assertNull(screenRunOf(plain))
    assertNull(plain.screenStop)
  }

  @Test
  fun aRunStoppedAtAnAppItMayNotUseIsNamedByTheAppItWasUsing() {
    val run = turnOf(ask("a1", "screen_read", "Mira la pantalla"), answered("a1"), ask("a2", "screen_tap", "Pulsa «Añadir»"), answered("a2", pkg = "com.google.android.permissioncontroller"))
    val stopped = turnAfter(run, AssistantEvent.ScreenStop("not_granted", "com.google.android.permissioncontroller"))
    assertEquals("com.android.contacts", screenRunOf(stopped)!!.pkg)
    // Stopped at the first screen there is no app of its own to name it by.
    val first = turnAfter(turnOf(ask("a1", "screen_read", "Mira"), answered("a1", pkg = "com.whatsapp")), AssistantEvent.ScreenStop("not_granted", "com.whatsapp"))
    assertNull(screenRunOf(first)!!.pkg)
  }

  @Test
  fun onlyTheAppInUseNamesARun() {
    for ((pkg, names) in listOf("com.android.contacts" to true, "dev.medra.app" to false, "dev.medra.app.q" to false, "dev.medra.application" to true, "com.android.systemui" to false, "" to false, null to false)) {
      assertEquals(pkg.toString(), names, namesRun(pkg))
    }
    val shaded = turnAfter(turnOf(ask("a1", "screen_read", "Mira"), answered("a1"), ask("a2", "screen_read", "Mira")), answered("a2", pkg = "com.android.systemui"))
    assertEquals("com.android.contacts", screenRunOf(shaded)!!.pkg)
  }

  @Test
  fun aFieldThatFormatsWhatWasTypedStillShowsIt() {
    assertTrue(HostScreenDriver.sameTyped("600 12 34 56", "600123456"))
    assertTrue(HostScreenDriver.sameTyped("+34 600 123 456", "600123456"))
    assertTrue(HostScreenDriver.sameTyped("Prueba Medra", "prueba medra"))
    assertFalse(HostScreenDriver.sameTyped("600 12 34", "600123456"))
    assertFalse(HostScreenDriver.sameTyped("", "600123456"))
  }

  @Test
  fun theBlockShowsTheLatestStepsUntilOpened() {
    val many = turnOf(*(1..7).flatMap { listOf(ask("a$it", "screen_read", "Paso $it"), answered("a$it")) }.toTypedArray())
    val steps = screenRunOf(many)!!.steps
    assertEquals(listOf("Paso 4", "Paso 5", "Paso 6", "Paso 7"), stepsShown(steps, 4, all = false).map { it.line })
    assertEquals(7, stepsShown(steps, 4, all = true).size)
  }
}
