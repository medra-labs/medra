package dev.medra.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A licence as the Licensee plugin names it: its SPDX id, its name and where its text is. */
@Serializable
data class Licence(val identifier: String = "", val name: String = "", val url: String = "")

/** A licence Licensee found only by its URL (Google's terms for Play services). */
@Serializable
data class LicenceLink(val name: String? = null, val url: String = "")

/** One third-party library in the app, from the report the build writes (`app/cash/licensee/artifacts.json`). */
@Serializable
data class Library(
  val groupId: String,
  val artifactId: String,
  val version: String = "",
  val name: String? = null,
  val spdxLicenses: List<Licence> = emptyList(),
  val unknownLicenses: List<LicenceLink> = emptyList(),
) {
  /** Every licence it has, as (name, url): the SPDX ones by their name, the others by the name or the URL they gave. */
  fun licences(): List<Pair<String, String>> =
    spdxLicenses.map { (it.name.ifBlank { it.identifier }) to it.url } + unknownLicenses.map { (it.name?.takeIf { n -> n.isNotBlank() } ?: it.url) to it.url }
}

/** The libraries of one group (`androidx.compose.ui`), with the licences they have between them. */
data class LibraryGroup(val group: String, val libraries: List<Library>) {
  val licences: List<Pair<String, String>> get() = libraries.flatMap { it.licences() }.distinct()
}

private val reportJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** The libraries in Licensee's report, or none when it cannot be read. */
fun librariesOf(text: String?): List<Library> =
  text?.let { runCatching { reportJson.decodeFromString<List<Library>>(it) }.getOrNull() }.orEmpty()

/** The libraries by group, groups in alphabetical order and each group's libraries by artifact. */
fun groupedLibraries(libraries: List<Library>): List<LibraryGroup> =
  libraries.groupBy { it.groupId }.toSortedMap().map { (group, list) -> LibraryGroup(group, list.sortedBy { it.artifactId }) }

/** One photo of the examples: its name in the scenarios, the file it is on Wikimedia Commons, its licence and author. */
data class PhotoCredit(val name: String, val file: String, val licence: String, val author: String)

/**
 * The photos in the table of `photos/CREDITS.md` (`| Name | File on Commons | Licence | Author |`). The header and the
 * line under it are left out, and so is a row without four cells.
 */
fun photoCreditsOf(markdown: String?): List<PhotoCredit> =
  markdown.orEmpty().lines().map { it.trim() }.filter { it.startsWith("|") }.drop(2).mapNotNull { line ->
    val cells = line.trim('|').split('|').map { it.trim() }
    if (cells.size < 4 || cells.any { it.isEmpty() }) null else PhotoCredit(cells[0], cells[1], cells[2], cells[3])
  }
