package dev.medra.app.contract

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// A scenario is a scripted moment of someone's day, as in packages/contract/src/scenario.ts.
// Each step is one page the agent could put in front of the person. Nothing here runs a model.

@Serializable data class Page(val type: String = "page", val title: String? = null, val blocks: List<Piece>)

/** A page made when something is tapped. It rises over the page and closes back to the step it names. */
@Serializable data class Sheet(val close: Int, val blocks: List<Piece>)

@Serializable
data class Step(
  val time: String,
  val caption: String,
  val why: String? = null,
  val trace: List<String>? = null,
  val aurora: Boolean? = null,
  /** Unread counts on the apps in the dock, by app name. */
  val badges: Map<String, Int>? = null,
  val page: Page,
  val sheet: Sheet? = null,
)

@Serializable
data class Scenario(
  val id: String,
  val title: String,
  val icon: String,
  val summary: String,
  /** The path the autoplay follows. Steps outside it are branches reached by tapping. */
  val tour: List<Int>,
  val steps: List<Step>,
)

object Contract {
  /** Strict on purpose: an unknown field is an error, so the Android client cannot drift from the contract. */
  val json = Json { ignoreUnknownKeys = false }

  fun parse(text: String): Scenario = json.decodeFromString(Scenario.serializer(), text)
}
