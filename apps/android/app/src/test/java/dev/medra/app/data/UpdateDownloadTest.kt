package dev.medra.app.data

import dev.medra.app.settings.ConnectionSettings
import dev.medra.app.settings.UpdateSettings
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The APK download over a network that breaks: a server written on a bare socket, so a test decides exactly which bytes
 * go out, with or without a length, and where the stream stops.
 */
class UpdateDownloadTest {
  private data class Req(val path: String, val headers: Map<String, String>)

  /** Answers every request with [respond] on its own connection, then closes it. */
  private class RawServer(val respond: (Req, OutputStream) -> Unit) : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val requests = CopyOnWriteArrayList<Req>()
    val url get() = "http://127.0.0.1:${socket.localPort}"
    fun apkRequests() = requests.filter { it.path == "/app/latest.apk" }

    init {
      thread(isDaemon = true) {
        while (!socket.isClosed) {
          val client = runCatching { socket.accept() }.getOrNull() ?: break
          thread(isDaemon = true) { client.use { handle(it) } }
        }
      }
    }

    private fun handle(client: Socket) {
      val input = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
      val line = input.readLine() ?: return
      val headers = generateSequence { input.readLine() }.takeWhile { it.isNotEmpty() }
        .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
      val req = Req(line.split(' ')[1], headers)
      requests += req
      val out = client.getOutputStream()
      respond(req, out)
      out.flush()
    }

    override fun close() = socket.close()
  }

  private fun OutputStream.answer(code: Int, headers: List<String>, body: ByteArray) {
    val head = (listOf("HTTP/1.1 $code X") + headers + "Connection: close").joinToString("\r\n", postfix = "\r\n\r\n")
    write(head.toByteArray(Charsets.ISO_8859_1))
    write(body)
  }

  private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

  private val apk = ByteArray(300_000) { (it * 31 % 251).toByte() }
  private val etag = "\"v1\""

  /** The version file describing [described], and the APK as [apkAnswer] sends it on its [n]th request. */
  private fun server(described: ByteArray = apk, apkAnswer: (n: Int, Req, OutputStream) -> Unit): RawServer {
    var n = 0
    return RawServer { req, out ->
      if (req.path == "/app/latest") {
        out.answer(200, listOf("Content-Length: ${releaseJson(described).size}"), releaseJson(described))
      } else {
        apkAnswer(++n, req, out)
      }
    }
  }

  private fun releaseJson(bytes: ByteArray) = """{"version_code": 9, "size": ${bytes.size}, "sha256": "${sha(bytes)}"}""".toByteArray()

  /** The file the way FileResponse sends it: all of it, or the range asked for while the ETag still holds. */
  private fun OutputStream.file(req: Req, body: ByteArray = apk, tag: String = etag, cutAt: Int? = null, length: Boolean = true) {
    val range = req.headers["range"]?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull()
    if (range != null && req.headers["if-range"] == tag) {
      val rest = body.copyOfRange(range, body.size)
      answer(206, listOf("Content-Range: bytes $range-${body.size - 1}/${body.size}", "Content-Length: ${rest.size}", "ETag: $tag"), rest.copyOf(cutAt ?: rest.size))
    } else {
      answer(200, listOfNotNull("Content-Length: ${body.size}".takeIf { length }, "ETag: $tag".takeIf { tag.isNotEmpty() }), body.copyOf(cutAt ?: body.size))
    }
  }

  private class FakeInstaller : Installer {
    val installed = mutableListOf<File>()
    override fun canInstall() = true
    override fun askPermission() = Unit
    override fun install(file: File) { installed += file }
  }

  private class Clock : CheckClock {
    var at: Long? = null
    override fun last() = at
    override fun checked(atMillis: Long) { at = atMillis }
  }

  private fun TestScope.connection(server: RawServer) =
    Connection(ConnectionSettings(defaultAddress = null), MemoryCredentials(Server(server.url, null)), { NetworkView(true, false) }, backgroundScope, probe = { _, _ -> Probe.Answered })

  private suspend fun TestScope.waitFor(condition: () -> Boolean) {
    repeat(250) {
      testScheduler.advanceUntilIdle()
      if (condition()) return
      withContext(Dispatchers.Default) { delay(20) }
    }
    throw AssertionError("it did not happen")
  }

  private class Run(val updater: Updater, val installer: FakeInstaller, val folder: File)

  /** Offers the build, says Update and waits until it is installing or failed. */
  private suspend fun TestScope.update(server: RawServer, settings: UpdateSettings = UpdateSettings(), taps: Int = 1): Run {
    val folder = Files.createTempDirectory("updates").toFile()
    val installer = FakeInstaller()
    val updater = Updater(connection(server), settings, installed = 8, folder, Clock(), installer, this)
    updater.checkIfDue()
    waitFor { updater.state.value is UpdateState.Available }
    repeat(taps) { updater.update() }
    waitFor { updater.state.value.let { it is UpdateState.Installing || it is UpdateState.Failed } }
    return Run(updater, installer, folder)
  }

  private fun Run.installedTheBuild() {
    assertTrue("state was ${updater.state.value}", updater.state.value is UpdateState.Installing)
    assertTrue(installer.installed.single().readBytes().contentEquals(apk))
  }

  private fun Run.failed(why: UpdateFailure) {
    assertEquals(UpdateState.Failed::class, updater.state.value::class)
    assertEquals(why, (updater.state.value as UpdateState.Failed).why)
    assertTrue(installer.installed.isEmpty())
    assertTrue("left ${folder.listFiles()?.toList()}", folder.listFiles().isNullOrEmpty())
  }

  @Test
  fun a_download_cut_short_with_its_length_said_is_picked_up_where_it_stopped() = runTest {
    server { n, req, out -> out.file(req, cutAt = if (n == 1) 120_000 else null) }.use { http ->
      val run = update(http)
      run.installedTheBuild()
      val asked = http.apkRequests()
      assertEquals(2, asked.size)
      assertEquals("bytes=120000-", asked[1].headers["range"])
      assertEquals(etag, asked[1].headers["if-range"])
      assertEquals("identity", asked[0].headers["accept-encoding"])
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun a_stream_that_ends_quietly_with_no_length_is_seen_as_short_and_resumed() = runTest {
    // What the old download took as the whole file, and then reported as a file that does not match.
    server { n, req, out -> out.file(req, cutAt = if (n == 1) 120_000 else null, length = false) }.use { http ->
      val run = update(http)
      run.installedTheBuild()
      assertEquals(2, http.apkRequests().size)
      assertEquals("bytes=120000-", http.apkRequests()[1].headers["range"])
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun a_cut_while_resuming_is_resumed_again() = runTest {
    server { n, req, out -> out.file(req, cutAt = if (n < 3) 50_000 else null) }.use { http ->
      val run = update(http)
      run.installedTheBuild()
      assertEquals(listOf(null, "bytes=50000-", "bytes=100000-"), http.apkRequests().map { it.headers["range"] })
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun a_server_that_ignores_ranges_or_has_no_etag_starts_over() = runTest {
    server { n, req, out -> out.file(req, tag = if (n == 1) "" else etag, cutAt = if (n == 1) 120_000 else null) }.use { http ->
      val run = update(http)
      run.installedTheBuild()
      assertNull(http.apkRequests()[1].headers["range"])
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun a_download_cut_every_time_fails_after_the_attempts_the_settings_allow() = runTest {
    server { _, req, out -> out.file(req, cutAt = 10_000) }.use { http ->
      val run = update(http, UpdateSettings(downloadAttempts = 3))
      run.failed(UpdateFailure.Download)
      assertEquals(3, http.apkRequests().size)
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun a_whole_file_that_does_not_match_fails_at_once_and_is_not_kept() = runTest {
    val other = apk.copyOf().also { it[1000] = (it[1000] + 1).toByte() }
    server { _, req, out -> out.file(req, body = other) }.use { http ->
      val run = update(http)
      run.failed(UpdateFailure.Mismatch)
      // One download of a wrong file is enough: asking again would only spend the person's data on the same bytes.
      assertEquals(1, http.apkRequests().size)
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun a_longer_file_than_the_release_says_is_a_mismatch() = runTest {
    server { _, req, out -> out.file(req, body = apk + ByteArray(10)) }.use { http ->
      update(http).run { failed(UpdateFailure.Mismatch); folder.deleteRecursively() }
    }
  }

  @Test
  fun a_file_pieced_from_two_builds_is_fetched_once_more_whole() = runTest {
    // A server that keeps the ETag while its file changed: the joined bytes do not match, and a whole download does.
    val before = ByteArray(apk.size) { 7 }
    server { n, req, out ->
      when (n) {
        1 -> out.file(req, body = before, cutAt = 120_000)
        else -> out.file(req)
      }
    }.use { http ->
      val run = update(http)
      run.installedTheBuild()
      assertEquals(listOf(null, "bytes=120000-", null), http.apkRequests().map { it.headers["range"] })
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun a_refused_download_fails_without_asking_again() = runTest {
    server { _, _, out -> out.answer(404, listOf("Content-Length: 0"), ByteArray(0)) }.use { http ->
      val run = update(http)
      run.failed(UpdateFailure.Download)
      assertEquals(1, http.apkRequests().size)
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun two_taps_on_update_download_it_once() = runTest {
    server { _, req, out -> out.file(req) }.use { http ->
      val run = update(http, taps = 2)
      run.installedTheBuild()
      assertEquals(1, http.apkRequests().size)
      run.folder.deleteRecursively()
    }
  }

  @Test
  fun a_picture_cut_short_is_not_kept() = runTest {
    server { _, req, out -> out.file(req, cutAt = 1_000, length = true) }.use { http ->
      val file = File(Files.createTempDirectory("pictures").toFile(), "p.png")
      assertFalse(connection(http).download("/app/latest.apk", file, 10_000))
      assertFalse(file.exists())
      assertTrue(connection(http).download("/app/latest", file, 10_000))
      file.parentFile?.deleteRecursively()
    }
  }

  @Test
  fun a_content_range_counts_only_when_it_continues_the_kept_bytes() {
    assertEquals(300L, rangeTotal("bytes 100-299/300", 100))
    assertNull(rangeTotal("bytes 0-299/300", 100))
    assertNull(rangeTotal("bytes 100-199/300", 100))
    assertEquals(300L, rangeTotal("bytes 100-299/*", 100))
    assertNull(rangeTotal(null, 100))
    assertNull(rangeTotal("nonsense", 100))
  }
}
