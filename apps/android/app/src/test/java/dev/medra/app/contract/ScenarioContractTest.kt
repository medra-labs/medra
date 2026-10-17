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
