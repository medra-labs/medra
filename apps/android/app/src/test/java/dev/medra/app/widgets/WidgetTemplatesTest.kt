package dev.medra.app.widgets

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import dev.medra.app.contract.Piece
import dev.medra.app.data.OpenUiMapper
import dev.medra.app.data.OpenUiSessions
import dev.medra.app.settings.WidgetSettings
import dev.openui.lang.Library
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every widget template at every size, measured with the real font (Robolectric's native graphics): the key figure is
 * there, every text fits its room at the size and lines the plan gives it, with no word broken and nothing cut, and the
 * parts of each column add up to no more than its height. Run at 360 dp wide and 480 dpi, as Jose's phone is set, at
 * the normal font size and a larger one.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "es-w360dp-h780dp-xxhdpi")
class WidgetTemplatesTest {
  private val library = Library.parse(File("../../../packages/library/generated/library.json").readText())
  private val context: Context get() = ApplicationProvider.getApplicationContext()

  private fun read(program: String): Piece? {
    val session = OpenUiSessions.open(library, null) { }
    session.push(program)
    session.end()
    return OpenUiMapper.screen(session).piece
  }

  private val days = "[\"L\", \"M\", \"X\", \"J\", \"V\", \"S\", \"D\"]"

  /** One app of each sector, with its widget program as the backend fills it, in Spanish and with long words where they come. */
  private val samples: Map<String, AppFace> by lazy {
    fun face(template: String, id: String, name: String, icon: String, program: String, liveLine: String? = null) =
      appFace(id, name, icon, read(program), null, program, template = template).copy(liveLine = liveLine)
    mapOf(
      "hydration" to face("hydration", "agua", "Agua", "droplet", """
        root = Reply([glass, left, streak, week, add])
        glass = Ring(0.625, "1.250 ml", "de 2.000 ml")
        left = Text("Te faltan 750 ml")
        streak = Stat("Racha", "12 días")
        week = Bars([1800, 2100, 2000, 1500, 2200, 1900, 1250], "Media de 1.821 ml al día", $days, 6, 2000, 2200, "ml")
        add = Button("+250 ml", @ToAssistant("+250 ml", {"app": "agua", "entry": {"value": 250}}))
      """.trimIndent()),
      "counter" to face("counter", "estirar", "Estirar por la mañana", "repeat", """
        root = Reply([ring, streak, week, log])
        ring = Ring(0.5, "1 / 2", "Toca hoy")
        streak = Stat("Racha", "5 días")
        week = Bars([2, 2, 1, 2, 0, 2, 1], "Estirar", $days, 6, 2, 2)
        log = Button("+1", @ToAssistant("Estirar +1", {"app": "estirar", "entry": {"value": 1}}))
      """.trimIndent()),
      "meditation" to face("meditation", "meditar", "Meditar", "wind", """
        root = Reply([minutes, streak, week])
        minutes = Stat("Esta semana", "1 h 15 min", "Hoy, 10 min")
        streak = Stat("Racha", "4 días")
        week = Bars([10, 15, 0, 20, 10, 10, 10], "Semana", $days, 6, null, 20)
      """.trimIndent()),
      "mood" to face("mood", "animo", "Ánimo", "smile", """
        root = Reply([face, streak, week])
        face = Ring(1, "Genial", "a las 21:30", 1)
        streak = Stat("Días seguidos", "6 días")
        week = Bars([1, 1, 0, 1, 1, 1, 1], "Esta semana", $days, 6, null, 1, null, [0.25, 0.75, 0, 0.5, 1, 0.75, 1])
      """.trimIndent()),
      "workout" to face("workout", "gimnasio", "Gimnasio", "dumbbell", """
        root = Reply([volume, last, week])
        volume = Stat("Volumen de la semana", "12.450 kg", "3 de 7 días")
        last = Text("Última: Press banca 60 kg × 8, hoy")
        week = Bars([3200, 0, 4100, 0, 0, 5150, 0], "Volumen por día", $days, 6, null, 5150, "kg")
      """.trimIndent()),
      "tracker" to face("tracker", "peso", "Peso", "scale", """
        root = Reply([now, logged, week])
        now = Stat("Peso", "72,4 kg", "hoy")
        logged = Text("en 6 de los últimos 7 días")
        week = Line([72.9, 72.8, 72.8, 72.6, 72.7, 72.5, 72.4], "Peso", $days, "kg")
      """.trimIndent()),
      "countdown" to face("countdown", "viaje", "Viaje a Lisboa", "calendar", """
        root = Reply([ring, date])
        ring = Ring(0.4, "38", "días que faltan")
        date = Text("24 dic")
      """.trimIndent()),
      "checklist" to face("checklist", "compra", "Lista de la compra", "list-checks", """
        root = Reply([ring, next])
        ring = Ring(0.4, "3 pendientes", "2 de 5 hechos")
        next = Checklist([{"text": "Leche"}, {"text": "Pan integral de centeno"}, {"text": "Huevos camperos"}])
      """.trimIndent()),
      "weather" to face("weather", "tiempo", "Tiempo en Vigo", "cloud-sun", """
        root = Reply([hero, now, rain])
        hero = Hero("cloud-sun", "18°", "Vigo")
        now = Stat("Vigo", "18°", "12° / 21°")
        rain = Stat("Lluvia", "20 %")
      """.trimIndent()),
      // Jose's widget that showed "Entrenos de la s…", "Actualizado a las 14:…" and "Descanso · 1" centred.
      "live" to face("live", "entrenos", "Entrenos de la semana", "sparkles", """
        root = Reply([now, rest])
        now = Stat("Entrenos de la semana", "3", "Entrenos esta semana según tus notas")
        rest = Stat("Descanso", "1")
      """.trimIndent(), liveLine = "Actualizado a las 14:05"),
    )
  }

  /** Sizes a widget gets at 360 dp wide: the launcher's smallest, its 2 by 2, 4 by 2 and 4 by 4, and Medra's own home's. */
  private val sizes = listOf(
    110f to 110f, 140f to 140f, 156f to 170f, 170f to 184f,
    300f to 140f, 320f to 150f, 340f to 172f,
    300f to 300f, 320f to 330f, 340f to 372f,
    // A narrow tall one: two cells wide and four high, on Medra's home and on the launcher.
    144f to 360f, 156f to 330f,
  )

  private val radius = 24f

  private fun check(fontScale: Float) {
    RuntimeEnvironment.setFontScale(fontScale)
    val measure = PaintMeasure(context.resources)
    val problems = mutableListOf<String>()
    for ((template, face) in samples) {
      for ((w, h) in sizes) {
        val plan = planWidget(face, w, h, measure, WidgetSettings(), radius, footerForms(context, face, System.currentTimeMillis()))
        val where = "$template at ${w.toInt()}x${h.toInt()} (font ×$fontScale)"
        val first = plan.columns.firstOrNull()?.parts?.firstOrNull()
        if (first !is Part.Figure) problems += "$where: the key figure is missing (${plan.dropped})"
        // A figure with a unit keeps it: "1.250" alone means nothing.
        if (template in listOf("hydration", "workout", "tracker") && first is Part.Figure && first.value.text.none { it == ' ' || it == '\u00A0' }) problems += "$where: the figure lost its unit (${first.value.text})"
        for (t in plan.texts()) {
          val m = measure.measure(t.text, t.sp, t.medium, t.widthDp)
          if (!m.wordsFit || m.lines > t.lines) problems += "$where: \"${t.text}\" does not fit at ${t.sp} sp in ${t.widthDp} dp"
          if ('…' in t.text) problems += "$where: \"${t.text}\" is cut"
          if (t.sp !in listOf(28, 20, 16, 14, 12)) problems += "$where: \"${t.text}\" takes ${t.sp} sp, not one of Medra's sizes"
        }
        val top = (plan.header?.let { it.heightDp + plan.gapDp } ?: 0f) + (plan.footer?.let { it.heightDp + plan.gapDp } ?: 0f)
        for (c in plan.columns) {
          val used = c.parts.sumOf { it.heightDp.toDouble() }.toFloat() + plan.gapDp * (c.parts.size - 1).coerceAtLeast(0)
          if (used + top > plan.innerHeightDp + 0.5f) problems += "$where: a column takes ${used + top} dp of ${plan.innerHeightDp}"
          for (p in c.parts) if (p is Part.Figure && p.visualWidthDp + (if (p.visual != null) WidgetSettings().figureGapDp else 0) + p.value.widthDp > c.widthDp + 0.5f) problems += "$where: the figure is wider than its column"
        }
        val widths = plan.columns.sumOf { it.widthDp.toDouble() } + WidgetSettings().columnGapDp * (plan.columns.size - 1)
        if (widths > plan.innerWidthDp + 0.5f) problems += "$where: the columns are wider than the widget"
      }
    }
    assertTrue(problems.joinToString("\n"), problems.isEmpty())
  }

  @Test
  fun `every template fits every size at the normal font size`() = check(1f)

  @Test
  fun `every template fits every size with a larger font`() = check(1.3f)

  private fun plan(template: String, w: Float, h: Float): WidgetPlan {
    val face = samples.getValue(template)
    return planWidget(face, w, h, PaintMeasure(context.resources), WidgetSettings(), radius, footerForms(context, face, System.currentTimeMillis()))
  }

  private fun parts(plan: WidgetPlan) = plan.columns.flatMap { it.parts }

  @Test
  fun dump() {
    val measure = PaintMeasure(context.resources)
    for ((t, face) in samples) for ((w, h) in listOf(140f to 140f, 156f to 170f, 320f to 150f, 320f to 330f)) {
      val p = planWidget(face, w, h, measure, WidgetSettings(), radius, footerForms(context, face, System.currentTimeMillis()))
      println("DUMP $t ${w.toInt()}x${h.toInt()} ${p.size} pad=${p.paddingDp} header=${p.header?.name?.let { it.text + "@" + it.sp + "/" + it.lines }} footer=${p.footer?.text} dropped=${p.dropped}")
      p.columns.forEach { c -> println("DUMP    col w=${c.widthDp} h=${c.heightDp} used=${c.usedDp}: " + c.parts.joinToString(" | ") { part -> when (part) {
        is Part.Figure -> "FIG(${part.visual?.javaClass?.simpleName} ${part.visualWidthDp}) ${part.value.text}@${part.value.sp}/${part.value.lines} cap=${part.caption?.text} note=${part.note?.text}"
        is Part.Line -> "LINE ${part.text.text}@${part.text.sp}/${part.text.lines}"
        is Part.Item -> "ITEM ${part.text.text}"
        is Part.Picture -> "CHART ${part.chart.javaClass.simpleName} ${part.heightDp}"
        is Part.Bar -> "BAR"
        is Part.Button -> "BTN ${part.label.text}"
      } }) }
    }
  }

  @Test
  fun `each sector leads with its own picture`() {
    assertTrue((parts(plan("hydration", 156f, 170f)).first() as Part.Figure).visual is Visual.Glass)
    assertTrue((parts(plan("counter", 156f, 170f)).first() as Part.Figure).visual is Visual.Ring)
    val mood = (parts(plan("mood", 156f, 170f)).first() as Part.Figure).visual
    assertEquals(Visual.Face(1.0), mood)
    assertTrue((parts(plan("weather", 156f, 170f)).first() as Part.Figure).visual is Visual.Icon)
    assertEquals("38", (parts(plan("countdown", 156f, 170f)).first() as Part.Figure).value.text)
  }

  @Test
  fun `the larger sizes add the week, and the checklist its next items`() {
    for (t in listOf("hydration", "counter", "meditation", "mood", "workout", "tracker")) {
      assertTrue(t, parts(plan(t, 320f, 150f)).any { it is Part.Picture })
      assertTrue(t, parts(plan(t, 320f, 330f)).any { it is Part.Picture })
    }
    assertTrue(parts(plan("checklist", 320f, 150f)).count { it is Part.Item } >= 2)
    assertEquals(3, parts(plan("checklist", 320f, 330f)).count { it is Part.Item })
    assertTrue(parts(plan("tracker", 320f, 150f)).any { it is Part.Picture && it.chart is Chart.Spark })
  }

  @Test
  fun `the week's widget says its whole name and when it was made, and the rest day starts at the left like the rest`() {
    val plan = plan("live", 156f, 170f)
    val texts = plan.texts().map { it.text }
    assertTrue(texts.toString(), "Entrenos de la semana" in texts)
    // The footer gives its whole line where it fits, and the time alone where it does not; never a cut one.
    assertTrue(texts.toString(), texts.any { it == "Actualizado a las 14:05" || it == "a las 14:05" || it == "14:05" })
    assertTrue(texts.toString(), "Descanso · 1" in texts)
    val wide = plan("live", 320f, 150f).texts().map { it.text }
    assertTrue(wide.toString(), "Actualizado a las 14:05" in wide)
  }

  @Test
  fun `a text that does not fit takes a smaller size, then a shorter form, and is never cut`() {
    val measure = PaintMeasure(context.resources)
    val spec = TextSpec(listOf("Actualizado a las 14:05", "14:05"), listOf(12), 1)
    assertEquals("Actualizado a las 14:05", fitText(spec, 200f, measure)?.text)
    assertEquals("14:05", fitText(spec, 60f, measure)?.text)
    assertEquals(null, fitText(spec, 10f, measure))
    val figure = fitText(TextSpec("12.450 kg", listOf(28, 20, 16)), 90f, measure)!!
    assertTrue(figure.sp < 28)
    assertFalse(fitText(TextSpec("Pan integral de centeno", listOf(14), 1), 80f, measure) != null)
  }

  @Test
  fun `a quiet line shortens at its separators and words, keeping the failure before the time`() {
    assertEquals(
      listOf("No se pudo actualizar · Actualizado a las 14:05", "No se pudo actualizar · 14:05", "Actualizado a las 14:05", "a las 14:05", "14:05"),
      lineForms("No se pudo actualizar · Actualizado a las 14:05"),
    )
    assertEquals(listOf("Updated at 09:00", "at 09:00", "09:00"), lineForms("Updated at 09:00"))
  }

  @Test
  fun `the size of a widget follows its room`() {
    assertEquals(WidgetSize.SMALL, widgetSizeOf(170f, 184f))
    assertEquals(WidgetSize.LARGE, widgetSizeOf(144f, 360f))
    assertEquals(WidgetSize.MEDIUM, widgetSizeOf(320f, 150f))
    assertEquals(WidgetSize.LARGE, widgetSizeOf(320f, 330f))
    assertEquals(Sector.WATER, sectorOf("hydration"))
    assertEquals(Sector.PLAIN, sectorOf("live"))
    assertEquals(Sector.PLAIN, sectorOf("something-new"))
    assertEquals(Sector.PLAIN, sectorOf(null))
  }

  @Test
  fun `the padding follows the system's corner within its limits`() {
    assertEquals(14.4f, paddingFor(24f), 0.01f)
    assertEquals(12f, paddingFor(8f), 0.01f)
    assertEquals(18f, paddingFor(40f), 0.01f)
  }
}
