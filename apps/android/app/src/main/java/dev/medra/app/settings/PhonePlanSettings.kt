package dev.medra.app.settings

/**
 * How the phone runs the routines it holds by itself (routines/PhonePlanRunner.kt, docs/PLATFORM.md "How server and phone
 * split one routine"). What to run, and when, comes from the server (`GET /routines/phone-plan`); these say how the phone
 * keeps it and how the runs it did wait for the network.
 */
data class PhonePlanSettings(
  /** How long reading the plan waits for the server, in seconds. Unreachable, the plan last read keeps running. */
  val fetchTimeoutSeconds: Int = 10,
  /** How long one run sent back waits for the server, in seconds, before it waits for the network instead. */
  val sendTimeoutSeconds: Int = 10,
  /** How many runs wait on the phone, at most, while the server cannot be reached. The oldest go first. */
  val reportsMax: Int = 200,
  /** How many days of local runs each routine remembers, for the `ran` check ("ya se hizo hoy"). */
  val ranDaysKept: Int = 3,
  /** The longest one run may take on the phone, in minutes, before it is cut and sent back as interrupted. */
  val runMaxMinutes: Int = 70,
)
