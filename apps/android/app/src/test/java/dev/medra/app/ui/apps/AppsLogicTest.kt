package dev.medra.app.ui.apps

import dev.medra.app.data.MedraApp
import dev.medra.app.data.MedraAppDetail
import dev.medra.app.settings.AppsSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppsLogicTest {
  private fun summary(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun app(id: String, template: String = "tracker", paused: Boolean = false) = MedraApp(id, id.replaceFirstChar { it.uppercase() }, "notebook-text", template, template, paused = paused)

  @Test
  fun `an app's kind is said only when it adds something, in every place that says it`() {
    // Every place under an app's name (list row, the app's bar, app card, chat card) goes through kindLabel.
    val cases = listOf(
      MedraApp("agua", "Agua", "droplet", "hydration", "Agua") to null,
      MedraApp("agua", " agua ", "droplet", "hydration", "Agua") to null,
      MedraApp("x", "Mi app", "sparkles", "live", "") to null,
      MedraApp("x", "Mi app", "sparkles", "live", "   ") to null,
      MedraApp("meditar", "Meditar", "repeat", "habit", "Hábito") to "Hábito",
      // The name says it: the same word, a word that starts the same, accents and case aside.
      MedraApp("t", "Tiempo en Vigo", "sun", "weather", " Tiempo ") to null,
      MedraApp("m", "Meditar", "flower", "meditation", "Meditación") to null,
      MedraApp("e", "ENTRENO de pierna", "dumbbell", "workout", "Entreno") to null,
      // The icon says it: the app kept its template's own icon.
      MedraApp("b", "Boxeo", "dumbbell", "workout", "Entreno", templateIcon = "dumbbell") to null,
      // Neither does: the kind adds something.
      MedraApp("b", "Boxeo", "hand", "workout", "Entreno", templateIcon = "dumbbell") to "Entreno",
      MedraApp("g", "Gastos", "wallet", "tracker", "Seguimiento", templateIcon = "chart-line") to "Seguimiento",
      MedraApp("l", "Lista de la compra", "list", "checklist", "Lista") to null,
      // A word shorter than the stem must be the same word, not a prefix of one.
      MedraApp("a", "Agua", "droplet", "x", "Agu") to "Agu",
    )
    for ((app, said) in cases) assertEquals(app.toString(), said, kindLabel(app))
  }

  @Test
  fun `one function decides an app's header for every kind of app, with two actions in sight and the rest in the menu`() {
    val bar = listOf(AppAction.Medra, AppAction.More)
    val cases = listOf(
      // A note template, on Medra's home, with a widget it can add.
      AppHeaderFacts(loaded = true, onHome = true, canAddWidget = true) to
        AppHeaderPlan(bar, listOf(AppAction.RemoveFromHome, AppAction.AddWidget, AppAction.Versions, AppAction.Duplicate, AppAction.Pause, AppAction.Delete)),
      // A canvas, off the home, while Medra is not the launcher.
      AppHeaderFacts(loaded = true, canPinToPhone = true, hasGrants = true) to
        AppHeaderPlan(bar, listOf(AppAction.AddToHome, AppAction.PinToPhone, AppAction.Versions, AppAction.Duplicate, AppAction.Pause, AppAction.ForgetAnswers, AppAction.Delete)),
      // A live screen: refreshing is the menu's first item, not a button in the header.
      AppHeaderFacts(loaded = true, live = true) to
        AppHeaderPlan(bar, listOf(AppAction.Refresh, AppAction.AddToHome, AppAction.Versions, AppAction.Duplicate, AppAction.Pause, AppAction.Delete)),
      // Paused, live or not: its versions and a copy are still there.
      AppHeaderFacts(loaded = true, live = true, paused = true) to
        AppHeaderPlan(bar, listOf(AppAction.Refresh, AppAction.AddToHome, AppAction.Versions, AppAction.Duplicate, AppAction.Resume, AppAction.Delete)),
      AppHeaderFacts(loaded = true, paused = true, onHome = true) to
        AppHeaderPlan(bar, listOf(AppAction.RemoveFromHome, AppAction.Versions, AppAction.Duplicate, AppAction.Resume, AppAction.Delete)),
      // Still being read, or deleted elsewhere: nothing to act on.
      AppHeaderFacts(loaded = false, live = true) to AppHeaderPlan(emptyList(), emptyList()),
      AppHeaderFacts(loaded = true, gone = true) to AppHeaderPlan(emptyList(), emptyList()),
    )
    for ((facts, plan) in cases) {
      val made = appHeaderPlan(facts)
      assertEquals(facts.toString(), plan, made)
      // Whatever the kind, at most two actions sit in the header, and delete is the menu's last item.
      assert(made.bar.size <= 2)
      if (made.menu.isNotEmpty()) assertEquals(AppAction.Delete, made.menu.last())
      // Every app that can be acted on lists its versions and can be copied.
      if (made.menu.isNotEmpty()) assert(AppAction.Versions in made.menu && AppAction.Duplicate in made.menu)
    }
  }

  @Test
  fun `each template's line is made of its own figures`() {
    assertEquals("1.5 L / 2 L", summaryLine("tracker", summary("""{"ring_sub": "1.5 L / 2 L", "avg_text": "1 L"}""")))
    assertEquals("2 / 3 · 4 days", summaryLine("counter", summary("""{"today_text": "2 / 3", "streak_text": "4 days"}""")))
    assertEquals("12 days left", summaryLine("countdown", summary("""{"days_text": "12", "state_text": "days left"}""")))
    assertEquals("3 left", summaryLine("checklist", summary("""{"left_text": "3 left"}""")))
  }

  @Test
  fun `the backend's own line wins, and a figure that is missing or a dash is left out`() {
    assertEquals("Today 1 L", summaryLine("tracker", summary("""{"line": "Today 1 L", "ring_sub": "1 L"}""")))
    assertEquals("2 / 3", summaryLine("counter", summary("""{"today_text": "2 / 3", "streak_text": "-"}""")))
    assertNull(summaryLine("tracker", summary("""{}""")))
    assertNull(summaryLine("unknown", summary("""{"ring_sub": "1"}""")))
  }

  @Test
  fun `a row says its template and figures, never the app's own name again`() {
    // Jose's water app is named after its template: the row read "Agua · Agua".
    val water = MedraApp("agua", "Agua", "droplet", "hydration", "Agua")
    assertNull(rowSubline(AppRow(water)))
    assertEquals("1 L / 2 L", rowSubline(AppRow(water, "1 L / 2 L")))
    val habit = MedraApp("meditar", "Meditar", "repeat", "habit", "Hábito")
    assertEquals("Hábito", rowSubline(AppRow(habit)))
    assertEquals("Hábito · 1 / 1", rowSubline(AppRow(habit, "1 / 1")))
    // A live app says its figure, or its template while it has none.
    val live = MedraApp("tiempo", "Vigo", "sun", "weather", "Tiempo", templateKind = "live")
    assertEquals("Tiempo", rowSubline(AppRow(live)))
    // Named "Tiempo en Vigo", the name already says the kind.
    assertNull(rowSubline(AppRow(live.copy(name = "Tiempo en Vigo"))))
    assertEquals("14 °C", rowSubline(AppRow(live, "14 °C")))
    assertNull(rowSubline(AppRow(MedraApp("x", "Pantalla viva", "sparkles", "live", " pantalla viva ", templateKind = "live"))))
  }

  @Test
  fun `the keys of a line are a setting`() {
    val settings = AppsSettings(summaryKeys = mapOf("tracker" to listOf("avg_text")))
    assertEquals("1 L", summaryLine("tracker", summary("""{"ring_sub": "1.5 L", "avg_text": "1 L"}"""), settings))
  }

  @Test
  fun `rows keep the list's order and take a line only from a detail of the same app`() {
    val apps = listOf(app("agua"), app("correr", "counter"))
    val details = mapOf(
      "correr" to MedraAppDetail(apps[1], "", summary("""{"today_text": "1 / 1", "streak_text": "4 days"}""")),
      "gone" to MedraAppDetail(app("gone"), "", summary("""{"ring_sub": "x"}""")),
    )
    val rows = appRows(apps, details)
    assertEquals(listOf("agua", "correr"), rows.map { it.app.id })
    assertNull(rows[0].line)
    assertEquals("1 / 1 · 4 days", rows[1].line)
  }

  @Test
  fun `a change in an app's page reaches only its row`() {
    val rows = appRows(listOf(app("agua"), app("te")), emptyMap())
    val after = rowsAfter(rows, MedraAppDetail(app("agua", paused = true), "", summary("""{"ring_sub": "1 L / 2 L"}""")))
    assertEquals(true, after[0].app.paused)
    assertEquals("1 L / 2 L", after[0].line)
    assertEquals(rows[1], after[1])
  }
}
