package dev.medra.app.data

import java.io.File
import java.security.MessageDigest

/**
 * The part of the person's data a kept read belongs to (docs/plans/v1-and-phase-6.md, batch V4). [forgottenWithServer]
 * says whether it goes when the server reports it forgot everything (POST /forget-everything): what the server forgot, the
 * phone forgets too; the features are how the person set Medra up, which the server keeps.
 */
enum class KeptKind(val forgottenWithServer: Boolean) {
  Home(true),
  Conversations(true),
  Known(true),
  Signals(true),
  Agents(true),
  Routines(true),
  Wakes(true),
  Apps(true),
  Features(false),
}

/** What a call to the server does while the server cannot be reached. */
sealed interface Offline {
  /** A read a screen shows: its last answer is kept on the phone and shown, as it was, while the server cannot be reached. */
  data class Keep(val kind: KeptKind) : Offline

  /** A read nobody needs from before (a check, a search, an update): it fails as it always did. */
  data object Live : Offline

  /** A write the phone holds and sends again by itself (the signals' batch, a line written while a turn works). */
  data object Queue : Offline

  /** A write whose screen already says why it was not done and offers to try again (a chat message, unpairing). */
  data object Own : Offline

  /** A write the phone makes on its own (a notification seen, the push address): it is tried again later, nothing is said. */
  data object Background : Offline

  /** A write the person asked for: it is not done, and the phone says so (the line "Sin conexión: no se ha hecho"). */
  data object Refuse : Offline
}

/** The reads that are kept, by path without its query; `*` is one segment (an id). The first that matches wins. */
private val KEPT: List<Pair<String, KeptKind>> = listOf(
  "/widgets" to KeptKind.Home,
  "/away" to KeptKind.Home,
  "/conversations" to KeptKind.Conversations,
  "/offers" to KeptKind.Known,
  "/learning" to KeptKind.Known,
  "/memory/about" to KeptKind.Known,
  "/memory" to KeptKind.Known,
  "/signals" to KeptKind.Signals,
  "/agents" to KeptKind.Agents,
  "/agents/*" to KeptKind.Agents,
  "/agents/*/tools" to KeptKind.Agents,
  "/agents/*/routines" to KeptKind.Routines,
  "/routines/schedules" to KeptKind.Routines,
  "/router/agents/*" to KeptKind.Routines,
  "/wakes" to KeptKind.Wakes,
  "/wakes/away" to KeptKind.Wakes,
  "/features" to KeptKind.Features,
  "/apps" to KeptKind.Apps,
  "/apps/*" to KeptKind.Apps,
  "/apps/*/versions" to KeptKind.Apps,
  // The Despertador's alarms (ui/alarms): shown as they were while the server cannot be reached. Its rings are a live read.
  "/alarms" to KeptKind.Apps,
  "/alarms/actions" to KeptKind.Apps,
)

/** Writes that are not the person's own refusal to make, by method and path pattern. Any other write is [Offline.Refuse]. */
private val WRITES: List<Triple<String, String, Offline>> = listOf(
  Triple("POST", "/signals", Offline.Queue),
  Triple("POST", "/conversations/*/steer", Offline.Queue),
  Triple("POST", "/runs", Offline.Own),
  Triple("POST", "/chat", Offline.Own),
  Triple("DELETE", "/devices/me", Offline.Own),
  Triple("POST", "/notifications/delivered", Offline.Background),
  Triple("POST", "/notifications/outcome", Offline.Background),
  Triple("POST", "/notifications/push", Offline.Background),
  Triple("DELETE", "/notifications/push", Offline.Background),
  Triple("POST", "/away/seen", Offline.Background),
  // What memory made of a conversation deleted here is owed and asked again (ConversationStore.memoryOwed).
  Triple("DELETE", "/conversations/*/memory", Offline.Background),
  // A choice in a turn's screen is already on the phone; its line in the log is a record.
  Triple("POST", "/conversations/*/events", Offline.Background),
  // A change the phone heard for a routine waits on the phone and goes when it can (routines/RoutineWatch.kt).
  Triple("POST", "/routines/fired", Offline.Queue),
  Triple("POST", "/routines/grants", Offline.Background),
  // A phone step's answer and a «Hecho» wait on the phone and go at the next check (routines/PhoneStepRunner.kt).
  Triple("POST", "/routines/phone-steps/*", Offline.Background),
  Triple("POST", "/routines/phone-steps/*/done", Offline.Background),
  // What the phone heard of a ring (it rang, music played) is a record: tried again later, nothing is said.
  Triple("POST", "/alarms/rings", Offline.Background),
)

private fun matches(pattern: String, path: String): Boolean {
  val p = pattern.trim('/').split('/')
  val s = path.trim('/').split('/')
  return p.size == s.size && p.zip(s).all { (a, b) -> a == "*" && b.isNotEmpty() || a == b }
}

/**
 * The one rule for every call while the server cannot be reached: what [method] on [path] does then. Every client goes
 * through [Connection.request], which asks this; OfflineRuleTest runs the whole table of screens and their calls.
 */
fun offlineRule(method: String, path: String): Offline {
  val bare = path.substringBefore('?')
  return if (method.equals("GET", ignoreCase = true)) {
    KEPT.firstOrNull { matches(it.first, bare) }?.let { Offline.Keep(it.second) } ?: Offline.Live
  } else {
    WRITES.firstOrNull { it.first.equals(method, ignoreCase = true) && matches(it.second, bare) }?.third ?: Offline.Refuse
  }
}

/** The last answers of the kept reads, by server and path (with its query: another language is another answer). */
interface KeptReads {
  /** The kept answer, with [Reply.keptAt] set; null when there is none. */
  fun get(server: String, path: String): Reply?

  fun put(server: String, path: String, kind: KeptKind, body: String, at: Long)

  /** Drops every kept answer of [kinds]. */
  fun forget(kinds: Set<KeptKind>)

  object None : KeptReads {
    override fun get(server: String, path: String): Reply? = null
    override fun put(server: String, path: String, kind: KeptKind, body: String, at: Long) = Unit
    override fun forget(kinds: Set<KeptKind>) = Unit
  }
}

/** Kept answers in memory, for tests. */
class MemoryKeptReads : KeptReads {
  private val kept = HashMap<String, Triple<KeptKind, String, Long>>()

  @Synchronized override fun get(server: String, path: String): Reply? = kept["$server$path"]?.let { Reply(200, it.second, keptAt = it.third) }

  @Synchronized override fun put(server: String, path: String, kind: KeptKind, body: String, at: Long) { kept["$server$path"] = Triple(kind, body, at) }

  @Synchronized override fun forget(kinds: Set<KeptKind>) { kept.values.removeAll { it.first in kinds } }
}

/** Kept answers as files in the app's private storage, one folder per [KeptKind], so a kind is forgotten by its folder. */
class FileKeptReads(private val dir: File) : KeptReads {
  private fun name(server: String, path: String): String =
    MessageDigest.getInstance("SHA-1").digest("$server$path".toByteArray()).joinToString("") { "%02x".format(it) }

  @Synchronized override fun get(server: String, path: String): Reply? {
    val kind = offlineRule("GET", path) as? Offline.Keep ?: return null
    val file = File(File(dir, kind.kind.name), name(server, path))
    if (!file.exists()) return null
    return runCatching { Reply(200, file.readText(), keptAt = file.lastModified()) }.getOrNull()
  }

  @Synchronized override fun put(server: String, path: String, kind: KeptKind, body: String, at: Long) {
    val folder = File(dir, kind.name).apply { mkdirs() }
    val file = File(folder, name(server, path))
    val tmp = File(folder, "${file.name}.tmp")
    runCatching {
      tmp.writeText(body)
      tmp.renameTo(file)
      file.setLastModified(at)
    }
  }

  @Synchronized override fun forget(kinds: Set<KeptKind>) {
    kinds.forEach { File(dir, it.name).deleteRecursively() }
  }
}
