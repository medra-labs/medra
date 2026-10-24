package dev.medra.app.features

import dev.medra.app.data.AddOffer
import dev.medra.app.data.AwayEntry
import dev.medra.app.data.FeaturesClient
import dev.medra.app.data.KnownItem
import dev.medra.app.data.KnownSection
import dev.medra.app.learning.PhonePermission
import dev.medra.app.learning.ServerSignals
import dev.medra.app.learning.SignalKind
import dev.medra.app.learning.collecting
import dev.medra.app.phone.CapCaller
import dev.medra.app.phone.CapGrant
import dev.medra.app.phone.CapVerdict
import dev.medra.app.phone.Capability
import dev.medra.app.phone.capabilityAllowed
import dev.medra.app.ui.home.HomeFeed
import dev.medra.app.ui.learning.Known
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every optional piece of the phone off, one at a time (docs/plans/v1-and-phase-6.md, batch V2): with its feature off,
 * nothing of it is collected or sent, and the screen that would show it leaves it out; with every feature on, or with
 * features not heard yet (an older server), it is as before.
 */
class PhonePiecesTest {
  /** The ids of services/src/medra/features.py's table (FEATURES) when V2 was built. */
  private val serverFeatures =
    ("learning signal.screen signal.app_use signal.notifications signal.calendar signal.location signal.points signal.reading " +
      "learner.sleep learner.routines learner.apps learner.day learning.inferred learning.alarm alarm_clock learning.sleep.hmm " +
      "learning.visits learning.visits.events learning.places learning.places.ask learning.segments learning.segments.refine " +
      "morning offers routines notify day_card day_card.schedule connectors memory.provenance memory.invalidate memory.view " +
      "memory.digest memory.proposals memory.search router router.llm router.share_text gate.log gate.model capabilities.ocr " +
      "capabilities.listen capabilities.speak capabilities.translate form form.cap_tokens form.interrupt_holds form.compare sycophancy")
      .split(' ').toSet()

  private val allOn = FeatureStates(emptySet())

  private fun offOnly(piece: PhonePiece) = FeatureStates(setOf(piece.feature))

  /** Whether [piece] shows, collects or goes on under [states], through the gate its screen or collector uses. */
  private fun probe(piece: PhonePiece, states: FeatureStates): Boolean = when (piece.where) {
    PhoneWhere.Collect -> {
      val kind = SignalKind.entries.first { PhonePiece.of(it) == piece }
      kind in collecting(ServerSignals(true, SignalKind.entries.map { it.id }.toSet()), PhonePermission.entries.toSet(), states)
    }
    PhoneWhere.Home -> when (piece) {
      PhonePiece.HomeOffer -> feedShown(HomeFeed(offer = AddOffer("morning", "morning")), states).offer != null
      PhonePiece.AwayProposals -> awayShown(listOf(AwayEntry("p", "proposal", "info")), states).isNotEmpty()
      PhonePiece.AwayPlaces -> awayShown(listOf(AwayEntry("q", "place", "info")), states).isNotEmpty()
      else -> pieceOn(piece, states)
    }
    PhoneWhere.Known -> {
      val kind = listOf(Known.DIMENSION, Known.NOTE_PROPOSAL, Known.PLACE).first { PhonePiece.ofKnown(it) == piece }
      knownShown(listOf(KnownSection("s", items = listOf(KnownItem(kind, "1")))), states).single().items.isNotEmpty()
    }
    PhoneWhere.Routines, PhoneWhere.WakeLog -> pieceOn(piece, states)
    PhoneWhere.Capability -> {
      val cap = Capability.entries.first { PhonePiece.of(it) == piece }
      capabilityAllowed(CapCaller.Agent, cap.id, null, states) == CapVerdict.Go &&
        capabilityAllowed(CapCaller.App, cap.id, CapGrant("allow"), states) == CapVerdict.Go
    }
  }

  @Test
  fun every_piece_off_alone_is_hidden_and_the_rest_stay() {
    for (piece in PhonePiece.entries) {
      assertFalse("$piece shows with ${piece.feature} off", probe(piece, offOnly(piece)))
      assertTrue("$piece is gone with every feature on", probe(piece, allOn))
      assertTrue("$piece is gone before the phone heard the features", probe(piece, FeatureStates.Unknown))
      for (other in PhonePiece.entries.filter { it.feature != piece.feature }) {
        assertTrue("$other goes with ${piece.feature} off", probe(other, offOnly(piece)))
      }
    }
  }

  @Test
  fun every_piece_follows_a_feature_the_server_has() {
    for (piece in PhonePiece.entries) assertTrue("${piece.feature} is not in the server's table", piece.feature in serverFeatures)
  }

  @Test
  fun every_signal_kind_and_capability_has_its_piece() {
    for (kind in SignalKind.entries) assertEquals("signal.${kind.id}", PhonePiece.of(kind).feature)
    for (cap in Capability.entries) assertEquals("capabilities.${cap.id}", PhonePiece.of(cap).feature)
  }

  @Test
  fun what_always_shows_stays_with_everything_off() {
    val everythingOff = FeatureStates(serverFeatures)
    val kept = listOf(AwayEntry("r", "routine", "done"), AwayEntry("a", "app", "done"), AwayEntry("c", "change", "approval"))
    assertEquals(kept, awayShown(kept, everythingOff))
    val facts = listOf(KnownSection("facts", items = listOf(KnownItem(Known.FACT, "f"), KnownItem(Known.NOTE, "n"))))
    assertEquals(facts, knownShown(facts, everythingOff))
  }

  @Test
  fun a_feature_off_through_what_it_needs_hides_its_pieces_too() {
    // The server's `on` already counts what a feature needs: learning off turns every signal off in the listing.
    val listing = """{"features": [
      {"id": "learning", "on": false, "settings": [{"name": "learning.enabled", "kind": "switch", "editable": true, "value": false}]},
      {"id": "signal.screen", "on": false, "depends": ["learning"], "person": {"kind": "kinds", "name": "screen"}},
      {"id": "signal.reading", "on": false, "depends": ["learning"]},
      {"id": "form", "on": true, "sends": []},
      {"id": "memory.digest", "on": true, "sends": [{"to": "model", "role": "memory", "host": "api.example.org"}]}
    ]}"""
    val rows = FeaturesClient.listing(listing).features
    val states = FeatureStates.of(rows)
    assertEquals(setOf("learning", "signal.screen", "signal.reading"), states.off)
    assertFalse(probe(PhonePiece.SignalScreen, states))
    assertFalse(probe(PhonePiece.SignalReading, states))
    assertTrue(probe(PhonePiece.KnownDimensions, states))
    assertEquals("api.example.org", rows.last().sends.single().host)
  }
}
