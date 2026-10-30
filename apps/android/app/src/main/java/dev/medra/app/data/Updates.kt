package dev.medra.app.data

import dev.medra.app.settings.UpdateSettings
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** The newest build the server has, as `GET /app/latest` describes it. */
data class Release(val versionCode: Long, val versionName: String, val size: Long, val sha256: String, val notes: String = "", val whatsNew: WhatsNew? = null)

/** What a release brings, as its notes say: a title, a few items with an icon each, and pictures the server serves. */
@Serializable
data class WhatsNew(val title: String, val items: List<WhatsNewItem> = emptyList(), val images: List<String> = emptyList())

@Serializable
data class WhatsNewItem(val icon: String, val text: String)

/** The release notes of `GET /app/latest`, or null when it has none worth a page. A picture must be one the server serves. */
fun parseWhatsNew(o: JsonObject?): WhatsNew? {
  o ?: return null
  fun s(e: kotlinx.serialization.json.JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
  val items = (o["items"] as? JsonArray)?.mapNotNull { item ->
    val x = item as? JsonObject ?: return@mapNotNull null
    s(x["text"]).takeIf { it.isNotEmpty() }?.let { WhatsNewItem(s(x["icon"]).ifEmpty { "sparkles" }, it) }
  }.orEmpty()
  val images = (o["images"] as? JsonArray)?.map { s(it) }?.filter { it.startsWith("/app/notes/") && !it.contains("..") }.orEmpty()
  val title = s(o["title"])
  return if (title.isEmpty() && items.isEmpty()) null else WhatsNew(title, items, images)
}

/**
 * The notes of a release the person chose to install, kept until Medra opens on that version (or a newer one) and shows
 * them once. [keep] when the update starts; [due] on the first open after it. Once shown they stay, as [last], so About
 * can open them again.
 */
interface NotesKeeper {
  fun keep(versionCode: Long, notes: WhatsNew)
  fun due(installed: Long): WhatsNew?
  /** The notes of the version installed now, shown or not; null when this version came with none. */
  fun last(installed: Long): WhatsNew? = null
}

/** Kept in shared preferences, as one JSON value. */
class PrefsNotesKeeper(private val prefs: android.content.SharedPreferences) : NotesKeeper {
  @Serializable private data class Kept(val versionCode: Long, val notes: WhatsNew)

  override fun keep(versionCode: Long, notes: WhatsNew) {
    prefs.edit().putString("notes", Json.encodeToString(Kept.serializer(), Kept(versionCode, notes))).apply()
  }

  override fun due(installed: Long): WhatsNew? {
    val kept = read("notes") ?: return null
    if (installed < kept.versionCode) return null
    // Shown now, and kept as the installed version's notes for About.
    prefs.edit().remove("notes").putString("shown", Json.encodeToString(Kept.serializer(), kept)).apply()
    return kept.notes
  }

  override fun last(installed: Long): WhatsNew? =
    listOfNotNull(read("notes"), read("shown")).filter { it.versionCode <= installed }.maxByOrNull { it.versionCode }?.notes

  private fun read(key: String): Kept? = prefs.getString(key, null)?.let { runCatching { Json.decodeFromString(Kept.serializer(), it) }.getOrNull() }
}

/** Why an update did not go through. */
enum class UpdateFailure { Download, Mismatch, Install }

sealed interface UpdateState {
  data object Idle : UpdateState
  data class Available(val release: Release) : UpdateState
  data class Downloading(val release: Release, val done: Long) : UpdateState
  /** Android has to allow Medra to install apps first; the person is sent to that setting. */
  data class NeedsPermission(val release: Release, val file: File) : UpdateState
  data class Installing(val release: Release) : UpdateState
  data class Failed(val release: Release, val why: UpdateFailure) : UpdateState
}

fun parseRelease(text: String): Release? =
  runCatching {
    val o = Json.parseToJsonElement(text).jsonObject
    fun s(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
    fun n(key: String) = (o[key] as? JsonPrimitive)?.longOrNull
    val sha = s("sha256")?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } } ?: return null
    Release(n("version_code") ?: return null, s("version_name").orEmpty(), n("size") ?: 0, sha, s("notes").orEmpty(), parseWhatsNew(o["whats_new"] as? JsonObject))
  }.getOrNull()

fun isNewer(release: Release?, installed: Long): Boolean = release != null && release.versionCode > installed

/** Whether it is time to ask again, [everyHours] after the last time. */
fun checkDue(lastMillis: Long?, nowMillis: Long, everyMinutes: Int): Boolean = lastMillis == null || nowMillis - lastMillis >= everyMinutes * 60_000L

fun sha256Of(file: File): String {
  val digest = MessageDigest.getInstance("SHA-256")
  file.inputStream().use { input ->
    val buffer = ByteArray(64 * 1024)
    while (true) {
      val n = input.read(buffer)
      if (n < 0) break
      digest.update(buffer, 0, n)
    }
  }
  return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Whether the downloaded [file] is exactly the build the server described. */
fun matches(file: File, release: Release): Boolean = file.isFile && (release.size <= 0 || file.length() == release.size) && sha256Of(file) == release.sha256

/** The system side of an update: whether Medra may install apps, asking for it, and handing a file to the installer. */
interface Installer {
  fun canInstall(): Boolean
  fun askPermission()
  fun install(file: File)
}

/** When the server was last asked, kept between runs. */
interface CheckClock {
  fun last(): Long?
  fun checked(atMillis: Long)
}

/**
 * Asks the person's server for a newer build when the app starts and then when it comes to the front [UpdateSettings.checkEveryMinutes] after the last answer, and
 * when the person says Update: downloads it into [folder] (picking up a download that broke off), checks its SHA-256 and
 * hands it to the system installer.
 */
class Updater(
  private val connection: Connection,
  private val settings: UpdateSettings,
  private val installed: Long,
  private val folder: File,
  private val clock: CheckClock,
  private val installer: Installer,
  private val scope: CoroutineScope,
  private val now: () -> Long = System::currentTimeMillis,
  /** Where the notes of the release being installed wait for the first open after it. */
  private val notes: NotesKeeper? = null,
) {
  /** The notes of the update just installed, once: null when there are none, or they were shown. */
  fun notesAfterUpdate(): WhatsNew? = notes?.due(installed)

  /** The notes of the version installed now, to read again from About. */
  fun installedNotes(): WhatsNew? = notes?.last(installed)

  /** The connection the notes' pictures come through. */
  val server: Connection get() = connection
  private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
  val state: StateFlow<UpdateState> = _state.asStateFlow()
  private var checkedThisRun = false
  private var checking = false

  /** Asks the server when it is due: the first time in this run of the app, then once the interval since the last answer has passed. */
  fun checkIfDue() {
    if (!settings.enabled || checking || _state.value !is UpdateState.Idle && _state.value !is UpdateState.Available) return
    if (checkedThisRun && !checkDue(clock.last(), now(), settings.checkEveryMinutes)) return
    checking = true
    scope.launch {
      try {
        val reply = connection.request("GET", settings.latestPath) ?: return@launch
        checkedThisRun = true
        clock.checked(now())
        val release = if (reply.code == 200) parseRelease(reply.body) else null
        _state.value = if (isNewer(release, installed)) UpdateState.Available(release!!) else UpdateState.Idle
      } finally {
        checking = false
      }
    }
  }

  /** The person said Update. A second tap while it starts is the same update: two downloads into one file spoil both. */
  @Synchronized
  fun update() {
    val offered = when (val s = _state.value) {
      is UpdateState.Available -> s.release
      is UpdateState.Failed -> s.release
      is UpdateState.NeedsPermission -> {
        if (installer.canInstall()) install(s.release, s.file) else installer.askPermission()
        return
      }
      else -> return
    }
    _state.value = UpdateState.Downloading(offered, 0)
    scope.launch {
      // The server may have been given a newer build since it was offered: its size and SHA-256 are read again, so the
      // download is checked against the file the server serves now, never against a description kept from before.
      val release = freshest(offered)
      // What it brings is shown once more on the first open after it is installed.
      release.whatsNew?.let { notes?.keep(release.versionCode, it) }
      _state.value = UpdateState.Downloading(release, 0)
      withContext(Dispatchers.IO) { folder.listFiles()?.forEach { it.delete() } }
      val file = File(folder, "medra-${release.versionCode}.apk")
      val why = fetchChecked(release, file)
      if (why == null) install(release, file) else _state.value = UpdateState.Failed(release, why)
    }
  }

  /**
   * Gets the build into [file] and checks it, asking up to [UpdateSettings.downloadAttempts] times. A download that broke
   * off, or came shorter than the release says, is picked up where it stopped; a file pieced together that does not match
   * is fetched once more whole. A file that came whole in one go and does not match is the wrong file, and fails at once.
   * Null when [file] is the build; otherwise why not, with nothing left behind.
   */
  private suspend fun fetchChecked(release: Release, file: File): UpdateFailure? {
    var etag: String? = null
    var attempt = 0
    while (true) {
      attempt++
      val got = connection.fetch(settings.apkPath, file, settings.downloadReadTimeoutMillis, resume = etag) { done -> _state.value = UpdateState.Downloading(release, done) }
      if (got.outcome == Fetched.Refused) return UpdateFailure.Download
      val short = got.outcome == Fetched.Cut || release.size > 0 && withContext(Dispatchers.IO) { file.length() } < release.size
      val last = attempt >= settings.downloadAttempts
      if (!short) {
        if (withContext(Dispatchers.IO) { matches(file, release) }) return null
        withContext(Dispatchers.IO) { file.delete() }
        if (!got.appended || last) return UpdateFailure.Mismatch
        etag = null
        continue
      }
      if (last) {
        withContext(Dispatchers.IO) { file.delete() }
        return UpdateFailure.Download
      }
      // Without an ETag the server cannot say whether its file is still the one begun, so the next try starts over.
      etag = got.etag
      if (etag == null) withContext(Dispatchers.IO) { file.delete() }
      delay(settings.downloadRetryDelayMillis)
    }
  }

  private suspend fun freshest(offered: Release): Release {
    val reply = runCatching { connection.request("GET", settings.latestPath) }.getOrNull()
    val now = if (reply?.code == 200) parseRelease(reply.body) else null
    return if (now != null && now.versionCode >= offered.versionCode) now else offered
  }

  private fun install(release: Release, file: File) {
    if (!installer.canInstall()) {
      _state.value = UpdateState.NeedsPermission(release, file)
      installer.askPermission()
      return
    }
    _state.value = UpdateState.Installing(release)
    runCatching { installer.install(file) }.onFailure { _state.value = UpdateState.Failed(release, UpdateFailure.Install) }
  }

  /** The person came back to Medra, maybe from the setting that lets it install apps. */
  fun permissionMaybeGiven() {
    val s = _state.value as? UpdateState.NeedsPermission ?: return
    if (installer.canInstall()) install(s.release, s.file)
  }

  /** The system installer answered: [cancelled] when the person said no, otherwise it failed. */
  fun installEnded(cancelled: Boolean) {
    val release = (_state.value as? UpdateState.Installing)?.release ?: return
    _state.value = if (cancelled) UpdateState.Available(release) else UpdateState.Failed(release, UpdateFailure.Install)
  }

  companion object {
    @Volatile private var shared: Updater? = null

    fun shared(): Updater? = shared

    fun install(updater: Updater) { shared = updater }
  }
}
