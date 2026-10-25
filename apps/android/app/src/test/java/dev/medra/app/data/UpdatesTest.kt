package dev.medra.app.data

import com.sun.net.httpserver.HttpServer
import dev.medra.app.settings.ConnectionSettings
import dev.medra.app.settings.UpdateSettings
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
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

class UpdatesTest {
  private val sha = "a".repeat(64)

  @Test
  fun the_server_s_description_is_read_and_a_bad_one_is_nothing() {
    val r = parseRelease("""{"version_code": 312, "version_name": "2026.10.19-abc1234", "size": 10, "sha256": "${sha.uppercase()}", "notes": "n"}""")
    assertEquals(Release(312, "2026.10.19-abc1234", 10, sha, "n"), r)
    assertNull(parseRelease("""{"version_name": "x", "sha256": "$sha"}"""))
    assertNull(parseRelease("""{"version_code": 1, "sha256": "short"}"""))
    assertNull(parseRelease("not json"))
  }

  @Test
  fun only_a_higher_version_code_is_newer() {
    val r = Release(312, "", 0, sha)
    assertTrue(isNewer(r, 311))
    assertFalse(isNewer(r, 312))
    assertFalse(isNewer(r, 400))
    assertFalse(isNewer(null, 1))
  }

  @Test
  fun a_check_is_due_once_a_day() {
    val day = 24 * 3_600_000L
    assertTrue(checkDue(null, 0, 30))
    assertFalse(checkDue(1_000, 1_000 + 30 * 60_000L - 1, 30))
    assertTrue(checkDue(1_000, 1_000 + 30 * 60_000L, 30))
  }

  @Test
  fun the_download_must_match_its_sha256_and_size() {
    val file = Files.createTempFile("medra", ".apk").toFile()
    file.writeText("abc")
    val good = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    assertEquals(good, sha256Of(file))
    assertTrue(matches(file, Release(2, "", 3, good)))
    assertFalse(matches(file, Release(2, "", 4, good)))
    assertFalse(matches(file, Release(2, "", 3, sha)))
    file.delete()
  }

  private class FakeInstaller(var allowed: Boolean) : Installer {
    val installed = mutableListOf<File>()
    var asked = 0
    override fun canInstall() = allowed
    override fun askPermission() { asked++ }
    override fun install(file: File) { installed += file }
  }

  private class Clock : CheckClock {
    var at: Long? = null
    override fun last() = at
    override fun checked(atMillis: Long) { at = atMillis }
  }

  /** A small server, from the JDK, that serves a build the way the backend does, and only with the token. */
  private fun serve(apk: ByteArray, release: String): HttpServer {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    fun route(path: String, body: ByteArray) = server.createContext(path) { exchange ->
      val ok = exchange.requestHeaders.getFirst("authorization") == "Bearer secret"
      val bytes = if (ok) body else ByteArray(0)
      exchange.sendResponseHeaders(if (ok) 200 else 401, if (bytes.isEmpty()) -1 else bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    route("/app/latest.apk", apk)
    route("/app/latest", release.toByteArray())
    server.start()
    return server
  }

  private fun TestScope.connection(http: HttpServer, token: String = "secret") =
    Connection(ConnectionSettings(defaultAddress = null), MemoryCredentials(Server("http://127.0.0.1:${http.address.port}", token)), { NetworkView(true, false) }, backgroundScope, probe = { _, _ -> Probe.Answered })

  /** The calls run on the IO dispatcher, outside the test's virtual time: wait for them for real, a little. */
  private suspend fun TestScope.waitFor(condition: () -> Boolean) {
    repeat(250) {
      testScheduler.advanceUntilIdle()
      if (condition()) return
      withContext(Dispatchers.Default) { delay(20) }
    }
    throw AssertionError("it did not happen")
  }

  @Test
  fun a_newer_build_is_offered_downloaded_checked_and_handed_to_the_installer() = runTest {
    val apk = "pretend this is an apk".repeat(500).toByteArray()
    val digest = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    val http = serve(apk, """{"version_code": 9, "version_name": "new", "size": ${apk.size}, "sha256": "$digest"}""")
    val folder = Files.createTempDirectory("updates").toFile()
    try {
      val installer = FakeInstaller(allowed = false)
      val clock = Clock()
      val updater = Updater(connection(http), UpdateSettings(), installed = 8, folder, clock, installer, this)
      updater.checkIfDue()
      waitFor { updater.state.value is UpdateState.Available }
      assertEquals(9L, (updater.state.value as UpdateState.Available).release.versionCode)
      assertTrue(clock.at != null)
      updater.update()
      waitFor { updater.state.value is UpdateState.NeedsPermission }
      assertEquals(1, installer.asked)
      updater.permissionMaybeGiven()
      assertTrue(installer.installed.isEmpty())
      installer.allowed = true
      updater.permissionMaybeGiven()
      assertTrue(updater.state.value is UpdateState.Installing)
      assertEquals(apk.size.toLong(), installer.installed.single().length())
      updater.installEnded(cancelled = true)
      assertTrue(updater.state.value is UpdateState.Available)
    } finally {
      http.stop(0)
      folder.deleteRecursively()
    }
  }

  @Test
  fun a_download_that_does_not_match_is_thrown_away() = runTest {
    val apk = "the real bytes".toByteArray()
    val http = serve(apk, """{"version_code": 9, "size": ${apk.size}, "sha256": "${"0".repeat(64)}"}""")
    val folder = Files.createTempDirectory("updates").toFile()
    try {
      val installer = FakeInstaller(allowed = true)
      val updater = Updater(connection(http), UpdateSettings(), installed = 8, folder, Clock(), installer, this)
      updater.checkIfDue()
      waitFor { updater.state.value is UpdateState.Available }
      updater.update()
      waitFor { updater.state.value is UpdateState.Failed }
      assertEquals(UpdateFailure.Mismatch, (updater.state.value as UpdateState.Failed).why)
      assertTrue(installer.installed.isEmpty())
      assertTrue(folder.listFiles().isNullOrEmpty())
    } finally {
      http.stop(0)
      folder.deleteRecursively()
    }
  }

  @Test
  fun a_build_deployed_after_the_offer_is_checked_against_its_own_sha256() = runTest {
    val apk = "the build deployed later".toByteArray()
    val digest = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    var release = """{"version_code": 9, "size": 3, "sha256": "${"0".repeat(64)}"}"""
    val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    fun route(path: String, body: () -> ByteArray) = http.createContext(path) { exchange ->
      val bytes = body()
      exchange.sendResponseHeaders(200, bytes.size.toLong())
      exchange.responseBody.use { it.write(bytes) }
    }
    route("/app/latest.apk") { apk }
    route("/app/latest") { release.toByteArray() }
    http.start()
    val folder = Files.createTempDirectory("updates").toFile()
    try {
      val installer = FakeInstaller(allowed = true)
      val updater = Updater(connection(http), UpdateSettings(), installed = 8, folder, Clock(), installer, this)
      updater.checkIfDue()
      waitFor { updater.state.value is UpdateState.Available }
      release = """{"version_code": 9, "size": ${apk.size}, "sha256": "$digest"}"""
      updater.update()
      waitFor { updater.state.value is UpdateState.Installing }
      assertEquals(apk.size.toLong(), installer.installed.single().length())
    } finally {
      http.stop(0)
      folder.deleteRecursively()
    }
  }

  @Test
  fun the_same_version_is_not_offered_and_a_wrong_token_is_refused() = runTest {
    val http = serve(ByteArray(1), """{"version_code": 9, "sha256": "${"0".repeat(64)}"}""")
    try {
      val same = connection(http)
      val clock = Clock()
      val updater = Updater(same, UpdateSettings(), installed = 9, Files.createTempDirectory("u").toFile(), clock, FakeInstaller(true), this)
      updater.checkIfDue()
      waitFor { clock.at != null }
      assertEquals(UpdateState.Idle, updater.state.value)
      val wrong = connection(http, token = "nope")
      assertEquals(401, wrong.request("GET", "/app/latest")?.code)
      assertEquals(Reach.Unreachable(Reason.Refused), wrong.state.value)
    } finally {
      http.stop(0)
    }
  }
}
