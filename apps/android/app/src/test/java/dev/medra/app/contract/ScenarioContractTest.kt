package dev.medra.app.contract

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every scenario in the shared contract must parse with the Kotlin pieces, the same files the web demo plays. */
class ScenarioContractTest {
  private val dir = File("../../../packages/contract/scenarios")
  private val files = dir.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }

  private fun walk(blocks: List<Piece>): Sequence<Piece> =
    blocks.asSequence().flatMap { p ->
      sequenceOf(p) + when (p) {
        is Piece.Card -> walk(p.children)
        is Piece.Group -> walk(p.children)
        is Piece.Detail -> walk(p.children)
        else -> emptySequence()
      }
    }

  @Test
  fun theScenarioFolderIsFound() {
    assertTrue("looked in ${dir.absolutePath}", files.isNotEmpty())
  }

  @Test
  fun everyScenarioParses() {
    files.forEach { f ->
      val scenario = Contract.parse(f.readText())
      assertEquals(f.nameWithoutExtension, scenario.id)
      assertTrue("${f.name} has a tour step out of range", scenario.tour.all { it in scenario.steps.indices })
    }
  }

  @Test
  fun aPageWithImagesParsesAndKeepsTheLinksNextToThePhotos() {
    val page = Contract.json.decodeFromString(Page.serializer(), File("../../../packages/contract/fixtures/images.json").readText())
    val photos = page.blocks.filterIsInstance<Piece.Photo>()
    assertEquals(null, photos[0].name)
    assertEquals("https://upload.wikimedia.org/wikipedia/commons/a/a9/Example.jpg", photos[0].image)
    assertEquals("glove1", photos[1].name)
    assertEquals("Belém Tower Lisbon", photos[2].find)
    assertEquals(null, photos[2].image)
    val rows = page.blocks.filterIsInstance<Piece.Row>()
    assertEquals("glove1", rows[0].photo)
    assertEquals("https://example.com/gloves-small.jpg", rows[0].image)
    assertEquals(null, rows[0].find)
    assertEquals("Everlast Elite 2 12 oz boxing gloves", rows[1].find)
    assertEquals(null, rows[1].image)
    val items = page.blocks.filterIsInstance<Piece.Carousel>().single().items
    assertEquals(listOf("https://example.com/one.jpg", "https://example.com/two.jpg", null), items.map { it.image })
    assertEquals("Blade Runner 2049 poster", items[2].find)
    assertEquals(null, items[0].photo)
  }

  @Test
  fun thePiecesAppsAddParseFromTheSharedFixture() {
    val page = Contract.json.decodeFromString(Page.serializer(), File("../../../packages/contract/fixtures/apps.json").readText())
    val calendar = page.blocks.filterIsInstance<Piece.Calendar>().single()
    assertEquals(31, calendar.values.size)
    assertEquals(listOf(3, 4, 10, 11), calendar.off)
    assertEquals(listOf("Deporte"), page.blocks.filterIsInstance<Piece.Tags>().single().picked)
    val parts = page.blocks.filterIsInstance<Piece.Sandbox>()
    assertEquals(SandboxLayout.Box, parts[0].layout)
    assertEquals(320.0, parts[0].height)
    assertEquals(SandboxLayout.Background, parts[1].layout)
    assertEquals(listOf("weather", "network:api.open-meteo.com"), parts[1].tools)
  }

  @Test
  fun anOldPhotoByNameStillParses() {
    val piece = Contract.json.decodeFromString(Piece.serializer(), """{"type":"photo","name":"glove1"}""") as Piece.Photo
    assertEquals("glove1", piece.name)
    assertEquals(null, piece.image)
  }

  @Test
  fun everyJumpPointsAtAStep() {
    files.forEach { f ->
      val s = Contract.parse(f.readText())
      s.steps.forEachIndexed { i, step ->
        val jumps =
          (step.page.blocks + (step.sheet?.blocks ?: emptyList())).let(::walk).flatMap { p ->
            when (p) {
              is Piece.Button -> sequenceOf(p.to)
              is Piece.Row -> sequenceOf(p.to)
              is Piece.Profile -> sequenceOf(p.back) + (p.actions ?: emptyList()).map { it.to }
              is Piece.Carousel -> p.items.asSequence().map { it.to }
              is Piece.Chips -> p.options.asSequence().map { it.to }
              is Piece.Tabs -> p.options.asSequence().map { it.to }
              is Piece.Threads -> p.items.asSequence().map { it.to }
              is Piece.Days -> p.items.asSequence().map { it.to }
              is Piece.Slots -> p.items.asSequence().map { it.to }
              is Piece.Map -> p.pins.asSequence().map { it.to }
              else -> emptySequence()
            }
          }.filterNotNull()
        jumps.forEach { assertTrue("${f.name} step $i jumps to $it", it in s.steps.indices) }
        step.sheet?.let { assertTrue("${f.name} step $i closes to ${it.close}", it.close in s.steps.indices) }
      }
    }
  }
}
