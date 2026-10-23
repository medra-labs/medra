package dev.medra.app.settings

/**
 * How the phone performs what an agent asks it to do through an intent (phone/PhoneActions.kt, docs/DECISIONS.md "An agent
 * acts on the phone through intents first").
 */
data class PhoneActionSettings(
  /** How long the phone waits for the other app's screen to come up before it says nothing showed. */
  val shownMillis: Long = 4000,
  /**
   * Directions to a place, as a link the map app opens: {place} and {mode} (driving, walking, bicycling, transit) are filled
   * in. Google Maps takes it, and the browser opens it on a phone without that app.
   */
  val directionsUrl: String = "https://www.google.com/maps/dir/?api=1&destination={place}&travelmode={mode}",
  /** A place on the map, as a link any map app opens: {place} is filled in. */
  val placeUrl: String = "geo:0,0?q={place}",
  /** Whether an alarm or a timer is set without showing the clock app. Off, the clock shows it, so the person sees it set. */
  val clockSkipsScreen: Boolean = false,
  /** How many names an app search that matches several gives back to the agent. */
  val candidates: Int = 5,
  /** How long the queue waits for a Medra screen to be in front before it starts an action (Android starts one only from there). */
  val frontMillis: Long = 3000,
)
