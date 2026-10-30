package dev.medra.app.data

import dev.medra.app.settings.ConnectionSettings
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlin.math.min
import kotlin.math.pow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Why the server cannot be reached now. */
enum class Reason {
  /** The phone has no network at all. */
  NoNetwork,
  /** The server's address is a private one (a tailnet) and no VPN is on. */
  NoVpn,
  /** There is a network, and the server does not answer. */
  NoAnswer,
  /** The server answers and no longer lets this device in: it has to pair again. */
  Refused,
}

/** Whether the app can talk to the person's server. */
sealed interface Reach {
  /** The first probe has not answered yet. Nothing is said about it. */
  data object Checking : Reach
  /** The app has no server yet: it has to pair. */
  data object NotPaired : Reach
  data object Reachable : Reach
  data class Unreachable(val reason: Reason) : Reach
}

/** What the phone's network looks like now. */
data class NetworkView(val online: Boolean, val vpn: Boolean)

/** The person's server and this device's token for it. */
data class Server(val url: String, val token: String?)

/**
 * Where the server and the token come from. Today pairing fills it (kept encrypted on the phone); a sign-in could fill it
 * the same way later, and nothing else in the app would change.
 */
interface Credentials {
  fun server(): Server?
  fun save(server: Server?)
}

class MemoryCredentials(private var current: Server? = null) : Credentials {
  override fun server(): Server? = current
  override fun save(server: Server?) { current = server }
}

/** What a probe of the server came to. */
enum class Probe { Answered, Refused, Failed }

/**
 * A response: its status, its body as text, and its `Retry-After` in seconds when it has one. [keptAt] is set when the
 * server could not be reached and this is the answer kept on the phone ([offlineRule]), from that time.
 */
data class Reply(val code: Int, val body: String, val retryAfter: Int? = null, val keptAt: Long? = null)

/** How long to wait before the next try after [attempt] tries failed in a row. */
fun backoffMillis(attempt: Int, settings: ConnectionSettings): Long {
  val wait = settings.firstRetryMillis * settings.retryFactor.pow(attempt.coerceAtLeast(0).coerceAtMost(30))
  return min(wait, settings.maxRetryMillis.toDouble()).toLong()
}

/** Why a server that did not answer could not be reached, from what the network looks like. */
fun reasonFor(network: NetworkView, privateAddress: Boolean): Reason =
  when {
    !network.online -> Reason.NoNetwork
    privateAddress && !network.vpn -> Reason.NoVpn
    else -> Reason.NoAnswer
  }

/** Whether [url] only works inside a private network: a host with one of the suffixes, or an IPv4 address in one of the ranges. */
fun isPrivateAddress(url: String, settings: ConnectionSettings): Boolean {
  val host = runCatching { URI(url.trim()).host }.getOrNull()?.lowercase()?.trimEnd('.') ?: return false
  if (settings.privateHostSuffixes.any { host.endsWith(it.lowercase()) }) return true
  val ip = ipv4(host) ?: return false
  return settings.privateRanges.any { range ->
    val (base, bits) = range.split('/').let { it[0] to (it.getOrNull(1)?.toIntOrNull() ?: 32) }
    val start = ipv4(base) ?: return@any false
    val mask = if (bits == 0) 0L else (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
    (ip and mask) == (start and mask)
  }
}

private fun ipv4(text: String): Long? {
  val parts = text.split('.')
  if (parts.size != 4) return null
  return parts.fold(0L) { acc, p -> val n = p.toIntOrNull()?.takeIf { it in 0..255 } ?: return null; (acc shl 8) or n.toLong() }
}

/** The address as the person typed it, made into one the app can call: a scheme, and no slash at the end. */
fun cleanAddress(text: String): String? {
  val t = text.trim().trimEnd('/')
  if (t.isEmpty() || t.any { it.isWhitespace() }) return null
  val withScheme = if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
  return withScheme.takeIf { runCatching { URI(it).host }.getOrNull()?.isNotBlank() == true }
}

/**
 * The one way the app reaches the person's server. Every client asks it for the address and the token, and tells it
 * how each call went. It keeps [state]: it probes the server, says why it cannot be reached (no network, no VPN for a
 * private address, no answer, a token that is refused), probes again when the network changes and, while the server
 * cannot be reached, with a growing wait. When it turns reachable again, [recovered] fires and screens read again what
 * they need. While nobody watches [state], it does not probe on its own.
 */
class Connection(
  val settings: ConnectionSettings,
  private val credentials: Credentials,
  private val network: () -> NetworkView,
  private val scope: CoroutineScope,
  private val probe: suspend (Server, ConnectionSettings) -> Probe = ::httpProbe,
  /** The last answers of the reads the screens show, given back while the server cannot be reached (batch V4). */
  private val kept: KeptReads = KeptReads.None,
  /** How a call goes out; null is HTTP. Tests pass their own. */
  private val transport: (suspend (method: String, path: String, body: String?, readTimeoutMillis: Int, connectTimeoutMillis: Int) -> Reply?)? = null,
  private val clock: () -> Long = System::currentTimeMillis,
) {
  private val _state = MutableStateFlow<Reach>(Reach.Checking)
  val state: StateFlow<Reach> = _state.asStateFlow()

  private val _recovered = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
  /** Fires each time the server can be reached again after it could not, or is reached after pairing with another one. */
  val recovered: SharedFlow<Unit> = _recovered

  private val _refusals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
  /** Fires when something the person asked for was not done because the server could not be reached ([Offline.Refuse]). */
  val refusals: SharedFlow<Unit> = _refusals

  private val kicks = Channel<Unit>(Channel.CONFLATED)
  private var attempt = 0
  private var loop: Job? = null
  @Volatile private var serverChanged = false

  /** The server the app talks to now: the paired one or, in a debug build, the built-in address. */
  fun server(): Server? = credentials.server() ?: settings.defaultAddress?.let { Server(it.trimEnd('/'), null) }

  /** Whether the app has paired, as opposed to using the built-in development address. */
  fun paired(): Boolean = credentials.server() != null

  fun start() {
    if (loop?.isActive == true) return
    loop = scope.launch { run() }
  }

  private suspend fun run() {
    while (true) {
      val reach = check()
      if (reach is Reach.Unreachable && reach.reason != Reason.Refused) {
        val wait = backoffMillis(attempt++, settings)
        val kicked = withTimeoutOrNull(wait) { kicks.receive() } != null
        // Nobody is looking: the next probe waits for someone to look, or for a kick.
        if (!kicked && _state.subscriptionCount.value == 0) merge(kicks.receiveAsFlow(), _state.subscriptionCount.filter { it > 0 }.map { }).first()
      } else {
        attempt = 0
        kicks.receive()
      }
    }
  }

  /** Probes now and says what came of it. */
  suspend fun check(): Reach {
    val server = server() ?: return Reach.NotPaired.also { publish(it) }
    val reach = when (probe(server, settings)) {
      Probe.Answered -> Reach.Reachable
      Probe.Refused -> Reach.Unreachable(Reason.Refused)
      Probe.Failed -> Reach.Unreachable(reasonFor(network(), isPrivateAddress(server.url, settings)))
    }
    publish(reach)
    return reach
  }

  private fun publish(reach: Reach) {
    val before = _state.value
    _state.value = reach
    val changed = serverChanged
    if (reach == Reach.Reachable) serverChanged = false
    if (reach == Reach.Reachable && (changed || before != Reach.Reachable && before != Reach.Checking)) _recovered.tryEmit(Unit)
  }

  /** Probe again now: the person asked, or something suggests the state changed. */
  fun recheck() { kicks.trySend(Unit) }

  /** The network changed: the wait starts over and the server is probed at once. */
  fun networkChanged() {
    attempt = 0
    recheck()
  }

  /** The server forgot everything it knew (ServerEpoch): every screen reads again, as after being away. */
  fun readAgain() { _recovered.tryEmit(Unit) }

  /** Drops the kept answers of [kinds]. */
  fun forgetKept(kinds: Set<KeptKind>) = kept.forget(kinds)

  /** A call got an answer: the server is there. */
  fun answered() { if (_state.value !is Reach.Reachable && _state.value != Reach.NotPaired) publish(Reach.Reachable) }

  /** A call could not reach the server. */
  fun failed() = recheck()

  /** The server refused this device's token. */
  fun refused() = publish(Reach.Unreachable(Reason.Refused))

  /** Pairing worked: from now on the app talks to [server] with its token. */
  fun pair(server: Server) {
    credentials.save(server)
    serverChanged = true
    networkChanged()
  }

  /** Forgets the server and the token. */
  fun unpair() {
    credentials.save(null)
    serverChanged = true
    networkChanged()
  }

  /** Opens a call to [path] on the server, with the token. Null when there is no server. The caller reports how it went. */
  fun open(path: String, method: String = "GET", readTimeoutMillis: Int = 10_000, connectTimeoutMillis: Int = settings.connectTimeoutMillis): HttpURLConnection? {
    val server = server() ?: return null
    return (URL("${server.url}$path").openConnection() as HttpURLConnection).apply {
      requestMethod = method
      connectTimeout = connectTimeoutMillis
      readTimeout = readTimeoutMillis
      server.token?.let { setRequestProperty("authorization", "Bearer $it") }
    }
  }

  /** Reads the status of an opened call and tells the connection: any answer is the server, 401 is a refused token. */
  fun status(connection: HttpURLConnection): Int = connection.responseCode.also { if (it == 401) refused() else answered() }

  /**
   * One call with a JSON body or none. Null when the server could not be reached (and the connection knows why); any
   * answer, even an error, is a [Reply]. While the server cannot be reached, each call does what [offlineRule] says: a read
   * a screen shows gives back its last answer (with [Reply.keptAt]), at once when the server is already known to be out of
   * reach; a write the person asked for fires [refusals].
   */
  suspend fun request(method: String, path: String, body: String? = null, readTimeoutMillis: Int = 10_000, connectTimeoutMillis: Int = settings.connectTimeoutMillis): Reply? {
    val server = server() ?: return null
    val rule = offlineRule(method, path)
    val out = _state.value.let { it is Reach.Unreachable && it.reason != Reason.Refused }
    if (rule is Offline.Keep && out) kept.get(server.url, path)?.let { recheck(); return it }
    val send = transport
    val reply = if (send != null) send(method, path, body, readTimeoutMillis, connectTimeoutMillis) else http(method, path, body, readTimeoutMillis, connectTimeoutMillis)
    if (rule is Offline.Keep) {
      if (reply == null) return kept.get(server.url, path)
      if (reply.code == 200) kept.put(server.url, path, rule.kind, reply.body, clock())
    }
    if (reply == null && rule == Offline.Refuse) _refusals.tryEmit(Unit)
    return reply
  }

  private suspend fun http(method: String, path: String, body: String?, readTimeoutMillis: Int, connectTimeoutMillis: Int): Reply? =
    withContext(Dispatchers.IO) {
      val connection = open(path, method, readTimeoutMillis, connectTimeoutMillis) ?: return@withContext null
      try {
        if (body != null) {
          connection.doOutput = true
          connection.setRequestProperty("content-type", "application/json")
          connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = status(connection)
        val text = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        Reply(code, text, connection.getHeaderField("Retry-After")?.trim()?.toIntOrNull())
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        if (e is IOException) failed()
        null
      } finally {
        connection.disconnect()
      }
    }

  /** Saves what [path] answers into [into]. False when it could not, or not all of it came, and nothing is left behind. */
  suspend fun download(path: String, into: File, readTimeoutMillis: Int, progress: (Long) -> Unit = {}): Boolean {
    val got = fetch(path, into, readTimeoutMillis, progress = progress)
    if (got.outcome != Fetched.Whole) withContext(Dispatchers.IO) { into.delete() }
    return got.outcome == Fetched.Whole
  }

  /**
   * Saves what [path] answers into [into] and says whether every byte the server announced arrived. With [resume] (the
   * ETag of the answer that left [into] part-way) only the missing bytes are asked for, and a server whose file changed
   * since sends all of it again instead. A stream that ends or breaks early keeps what came, for the next call.
   */
  suspend fun fetch(path: String, into: File, readTimeoutMillis: Int, resume: String? = null, progress: (Long) -> Unit = {}): Fetch =
    withContext(Dispatchers.IO) {
      val connection = open(path, readTimeoutMillis = readTimeoutMillis) ?: return@withContext Fetch(Fetched.Refused)
      var etag: String? = null
      var appended = false
      try {
        val have = if (resume != null && into.isFile) into.length() else 0L
        // The bytes as they are on the server, never compressed on the way, so sizes and ranges count the same bytes.
        connection.setRequestProperty("accept-encoding", "identity")
        if (have > 0) {
          connection.setRequestProperty("range", "bytes=$have-")
          connection.setRequestProperty("if-range", resume)
        }
        val code = status(connection)
        etag = connection.getHeaderField("ETag")?.takeIf { it.isNotBlank() }
        val total = when {
          code == 200 -> connection.contentLengthLong
          code == 206 && have > 0 -> rangeTotal(connection.getHeaderField("Content-Range"), have) ?: return@withContext dropped(into, etag)
          // Bytes past the end were asked for: what is kept is no part of the file the server has now.
          code == 416 && have > 0 -> return@withContext dropped(into, etag)
          else -> return@withContext Fetch(Fetched.Refused).also { into.delete() }
        }
        appended = code == 206
        into.parentFile?.mkdirs()
        var read = if (appended) have else 0L
        connection.inputStream.use { input ->
          FileOutputStream(into, appended).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
              val n = input.read(buffer)
              if (n < 0) break
              output.write(buffer, 0, n)
              read += n
              progress(read)
            }
          }
        }
        // A server that said how long the file is and sent less broke off; one that did not say ends the file with the stream.
        Fetch(if (total < 0 || read == total) Fetched.Whole else Fetched.Cut, etag, appended)
      } catch (e: Exception) {
        if (e is CancellationException) {
          into.delete()
          throw e
        }
        if (e is IOException) {
          failed()
          Fetch(Fetched.Cut, etag, appended)
        } else {
          into.delete()
          Fetch(Fetched.Refused)
        }
      } finally {
        connection.disconnect()
      }
    }

  private fun dropped(into: File, etag: String?): Fetch {
    into.delete()
    return Fetch(Fetched.Cut, etag)
  }

  companion object {
    @Volatile private var shared: Connection? = null

    /** The app's one connection, made when the app starts (MedraApplication). */
    fun shared(): Connection = shared ?: error("The connection is made when the app starts")

    fun install(connection: Connection) {
      shared = connection
    }
  }
}

/** How a [Connection.fetch] ended. */
enum class Fetched {
  /** Every byte the server announced is in the file. */
  Whole,
  /** The stream ended or broke before that: what came is kept, so the next call asks only for the rest. */
  Cut,
  /** No server, or an answer that is not the file: nothing is left behind. */
  Refused,
}

/** What a [Connection.fetch] got: how it ended, the answer's ETag to resume with, and whether it added to bytes kept from before. */
data class Fetch(val outcome: Fetched, val etag: String? = null, val appended: Boolean = false)

/** The full size a `Content-Range: bytes start-end/total` names when it continues right after the [have] bytes kept, or null. */
fun rangeTotal(header: String?, have: Long): Long? {
  val m = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""").matchEntire(header?.trim() ?: return null) ?: return null
  if (m.groupValues[1].toLongOrNull() != have) return null
  val end = m.groupValues[2].toLongOrNull() ?: return null
  val total = m.groupValues[3].toLongOrNull() ?: return end + 1
  return if (end + 1 == total) total else null
}

/** Asks the server for [ConnectionSettings.probePath]: any status is an answer, 401 is a refused token. */
suspend fun httpProbe(server: Server, settings: ConnectionSettings): Probe =
  withContext(Dispatchers.IO) {
    runCatching {
      (URL("${server.url}${settings.probePath}").openConnection() as HttpURLConnection).run {
        connectTimeout = settings.probeTimeoutMillis
        readTimeout = settings.probeTimeoutMillis
        server.token?.let { setRequestProperty("authorization", "Bearer $it") }
        try { if (responseCode == 401) Probe.Refused else Probe.Answered } finally { disconnect() }
      }
    }.getOrDefault(Probe.Failed)
  }
