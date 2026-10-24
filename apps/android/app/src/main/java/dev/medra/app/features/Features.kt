package dev.medra.app.features

import android.content.Context
import dev.medra.app.data.AwayEntry
import dev.medra.app.data.FeatureRow
import dev.medra.app.data.FeaturesClient
import dev.medra.app.data.KnownSection
import dev.medra.app.learning.SignalKind
import dev.medra.app.phone.Capability
import dev.medra.app.ui.home.HomeFeed
import dev.medra.app.ui.learning.Known
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The phone's side of the optional features (docs/plans/v1-and-phase-6.md, batch V2). The server keeps one table of what
 * may be off (services/src/medra/features.py, `GET /features`); every piece of the phone that shows, collects or sends for
 * one of them is a row of [PhonePiece], and [pieceOn] is the one rule all of them go through. A feature the phone has not
 * heard of yet, or a server that does not answer `GET /features`, leaves the piece to the gates it had before.
 */

/** The features the server said are off, or null when the phone has not heard (an older server, or not reached yet). */
data class FeatureStates(val off: Set<String>? = null) {
  companion object {
    val Unknown = FeatureStates()

    fun of(rows: List<FeatureRow>): FeatureStates = FeatureStates(rows.filterNot { it.on }.map { it.id }.toSet())
  }
}

/** Where on the phone a piece lives: what it collects, or the screen that shows it. */
enum class PhoneWhere { Collect, Home, Known, Routines, WakeLog, Capability }

/** Every optional piece of the phone, by the server's feature it follows. */
enum class PhonePiece(val feature: String, val where: PhoneWhere) {
  SignalScreen("signal.screen", PhoneWhere.Collect),
  SignalAppUse("signal.app_use", PhoneWhere.Collect),
  SignalNotifications("signal.notifications", PhoneWhere.Collect),
  SignalCalendar("signal.calendar", PhoneWhere.Collect),
  SignalLocation("signal.location", PhoneWhere.Collect),
  SignalPoints("signal.points", PhoneWhere.Collect),
  /** How the person reads in Medra's chat, for the learned form. */
  SignalReading("signal.reading", PhoneWhere.Collect),
  /** "Añadir a Medra" at the end of "Mientras no estabas". */
  HomeOffer("offers", PhoneWhere.Home),
  /** The count of changes proposed to the person's notes, in "Mientras no estabas". */
  AwayProposals("memory.proposals", PhoneWhere.Home),
  /** The count of places that wait for a name, in "Mientras no estabas". */
  AwayPlaces("learning.places.ask", PhoneWhere.Home),
  DayCard("day_card", PhoneWhere.Home),
  /** The learned form's sliders in "Lo que sé de ti". */
  KnownDimensions("form", PhoneWhere.Known),
  KnownNoteProposals("memory.proposals", PhoneWhere.Known),
  KnownPlaces("learning.visits", PhoneWhere.Known),
  /** What the router learned of an agent, in its routines. */
  RouterView("router", PhoneWhere.Routines),
  /** "Not for this agent" and where it should have gone, on a wake the router caused. */
  RouterCorrections("router", PhoneWhere.WakeLog),
  CapabilityOcr("capabilities.ocr", PhoneWhere.Capability),
  CapabilityListen("capabilities.listen", PhoneWhere.Capability),
  CapabilitySpeak("capabilities.speak", PhoneWhere.Capability),
  CapabilityTranslate("capabilities.translate", PhoneWhere.Capability);

  companion object {
    fun of(kind: SignalKind): PhonePiece = entries.first { it.feature == "signal.${kind.id}" }

    fun of(capability: Capability): PhonePiece = entries.first { it.feature == "capabilities.${capability.id}" }

    /** The piece an entry of "Mientras no estabas" belongs to, by its source; null for one that is always there. */
    fun ofAway(source: String): PhonePiece? = when (source) {
      "proposal" -> AwayProposals
      "place" -> AwayPlaces
      else -> null
    }

    /** The piece an item of "Lo que sé de ti" belongs to, by its kind; null for one that is always there. */
    fun ofKnown(kind: String): PhonePiece? = when (kind) {
      Known.DIMENSION -> KnownDimensions
      Known.NOTE_PROPOSAL -> KnownNoteProposals
      Known.PLACE -> KnownPlaces
      else -> null
    }
  }
}

/** The one rule for every piece: it is on unless the server said its feature is off. */
fun pieceOn(piece: PhonePiece, states: FeatureStates): Boolean = states.off?.contains(piece.feature) != true

/** The home's feed with what belongs to a feature that is off left out: its rows of "Mientras no estabas" and the offer. */
fun feedShown(feed: HomeFeed, states: FeatureStates): HomeFeed =
  feed.copy(
    away = feed.away.filter { e -> PhonePiece.ofAway(e.source)?.let { pieceOn(it, states) } ?: true },
    offer = feed.offer?.takeIf { pieceOn(PhonePiece.HomeOffer, states) },
  )

/** The entries of "Mientras no estabas" that show, by [feedShown]'s rule. */
fun awayShown(entries: List<AwayEntry>, states: FeatureStates): List<AwayEntry> = feedShown(HomeFeed(away = entries), states).away

/** The sections of "Lo que sé de ti" with the items of a feature that is off left out. */
fun knownShown(sections: List<KnownSection>, states: FeatureStates): List<KnownSection> =
  sections.map { s -> s.copy(items = s.items.filter { i -> PhonePiece.ofKnown(i.kind)?.let { pieceOn(it, states) } ?: true }) }

/**
 * What the phone last heard of the features, for every screen and for the collectors. It is kept with the signals
 * (learning/SignalKeep.kt), so the background batch follows it too, and read again whenever the server is reached and
 * after a change in Ajustes.
 */
object Features {
  private val state = MutableStateFlow(FeatureStates.Unknown)
  val states: StateFlow<FeatureStates> = state.asStateFlow()
  val now: FeatureStates get() = state.value

  /** Starts from what was kept, before the server answers. */
  fun start(context: Context) {
    state.value = dev.medra.app.learning.SignalKeep(context).features
  }

  /** Takes what the server listed: every screen follows it, and the collectors start or stop by it. */
  fun heard(context: Context, rows: List<FeatureRow>) {
    val next = FeatureStates.of(rows)
    val keep = dev.medra.app.learning.SignalKeep(context)
    val changed = keep.features != next
    keep.features = next
    state.value = next
    if (changed) dev.medra.app.learning.Collectors.sync(context)
  }

  /** Reads the features again. Null when the server could not be reached; what was heard before stays. */
  suspend fun refresh(context: Context, client: FeaturesClient = FeaturesClient()): List<FeatureRow>? =
    client.list()?.also { heard(context, it) }
}
