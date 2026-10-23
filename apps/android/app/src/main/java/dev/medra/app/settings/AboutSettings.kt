package dev.medra.app.settings

import androidx.annotation.StringRes
import dev.medra.app.R

/** One thing to try at the end of the welcome: its icon and the request it sends, a string resource in each language. */
data class WelcomeTry(val icon: String, @StringRes val text: Int)

/**
 * The welcome Medra shows the first time it runs (docs/DECISIONS.md, "A short welcome"). Every text is a string resource;
 * which requests it offers and which role's model it names are here.
 */
data class WelcomeSettings(
  /** Show it the first time, before pairing. Off, Medra opens on pairing as before. It stays in Acerca de either way. */
  val enabled: Boolean = true,
  /** The requests it offers, in order; a tap starts a conversation with that request. */
  val tries: List<WelcomeTry> = listOf(
    WelcomeTry("layout-grid", R.string.welcome_try_app),
    WelcomeTry("notebook-pen", R.string.welcome_try_remember),
    WelcomeTry("cloud-sun", R.string.welcome_try_weather),
  ),
  /** The role whose model it names once paired: the agent a new conversation talks to. */
  val modelRole: String = "agent:general",
)

/** Where Acerca de reads its credits from, inside the app's assets. */
data class CreditsSettings(
  /** The libraries and their licences, written by the Licensee Gradle plugin at build time. */
  val librariesAsset: String = "app/cash/licensee/artifacts.json",
  /** Lucide's licence, kept with its icons. */
  val iconsLicenceAsset: String = "lucide/LICENSE",
  /** The photos of the examples and their credits, copied from apps/web/public/photos at build time. */
  val photoCreditsAsset: String = "photos/CREDITS.md",
)
