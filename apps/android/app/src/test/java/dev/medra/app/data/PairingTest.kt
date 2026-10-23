package dev.medra.app.data

import com.sun.net.httpserver.HttpServer
import dev.medra.app.R
import dev.medra.app.ui.connection.LineAction
import dev.medra.app.ui.connection.topLine
import dev.medra.app.ui.connection.updateNotice
import dev.medra.app.widgets.WidgetLaunch
import dev.medra.app.widgets.parseLaunch
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingTest {
  @Test
  fun the_qr_link_holds_the_address_and_the_code() {
    val link = "medra://pair?url=https%3A%2F%2Fmedra.example.org%2F&code=ABCD2345"
    assertEquals(PairInvite("https://medra.example.org", "ABCD2345"), Pairing.invite(link))
    assertEquals(WidgetLaunch.Pair(PairInvite("https://medra.example.org", "ABCD2345")), parseLaunch(link))
    assertNull(Pairing.invite("medra://pair?code=X"))
    assertNull(Pairing.invite("https://medra.example.org"))
    assertNull(Pairing.invite("medra://app/agua"))
  }

  @Test
  fun the_token_comes_from_the_answer() {
    assertEquals("t0k", Pairing.token("""{"token": "t0k", "device": {"id": "a"}}"""))
    assertNull(Pairing.token("""{"detail": "the code is not right"}"""))
  }

  @Test
  fun pairing_sends_the_code_and_keeps_the_token() = runBlocking {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/pair") { exchange ->
      val body = exchange.requestBody.readBytes().decodeToString()
      val ok = body.contains("\"code\":\"GOOD1234\"") && body.contains("\"device_name\":\"Pixel\"")
      val answer = (if (ok) """{"token": "device-token"}""" else """{"detail": "no"}""").toByteArray()
      exchange.sendResponseHeaders(if (ok) 200 else 403, answer.size.toLong())
      exchange.responseBody.use { it.write(answer) }
    }
    server.start()
    try {
      val url = "http://127.0.0.1:${server.address.port}"
      assertEquals(PairResult.Paired(Server(url, "device-token")), Pairing.pair("$url/", " GOOD1234 ", "Pixel"))
      assertEquals(PairResult.WrongCode, Pairing.pair(url, "BAD", "Pixel"))
      assertEquals(PairResult.BadAddress, Pairing.pair("two words", "GOOD1234", "Pixel"))
    } finally {
      server.stop(0)
    }
    assertEquals(PairResult.NoAnswer, Pairing.pair("http://127.0.0.1:1", "GOOD1234", "Pixel", timeoutMillis = 500))
  }

  @Test
  fun the_line_says_the_reason_and_offers_its_one_action() {
    assertEquals(LineAction.NetworkSettings, topLine(Reach.Unreachable(Reason.NoNetwork))?.action)
    assertEquals(LineAction.OpenTailscale, topLine(Reach.Unreachable(Reason.NoVpn))?.action)
    assertEquals(LineAction.Retry, topLine(Reach.Unreachable(Reason.NoAnswer))?.action)
    assertEquals(LineAction.ConnectAgain, topLine(Reach.Unreachable(Reason.Refused))?.action)
    assertEquals(R.string.reach_checking, topLine(Reach.Unreachable(Reason.NoAnswer), retrying = true)?.text)
    // Nothing while the first probe runs, before pairing, or when all is well.
    assertNull(topLine(Reach.Checking))
    assertNull(topLine(Reach.NotPaired))
    assertNull(topLine(Reach.Reachable))
  }

  @Test
  fun a_new_version_is_a_notice_that_never_takes_the_line_and_can_be_put_away() {
    val release = Release(2, "", 1, "a".repeat(64))
    // Never in the line that moves every screen down.
    assertNull(topLine(Reach.Reachable))
    // A notice only while the server can be reached.
    assertEquals(LineAction.Update, updateNotice(Reach.Reachable, UpdateState.Available(release))?.action)
    assertNull(updateNotice(Reach.Unreachable(Reason.NoAnswer), UpdateState.Available(release)))
    assertNull(updateNotice(Reach.Reachable, UpdateState.Idle))
    // Put away, it stays away for that version, and comes back for a newer one.
    assertNull(updateNotice(Reach.Reachable, UpdateState.Available(release), dismissed = 2))
    assertEquals(LineAction.Update, updateNotice(Reach.Reachable, UpdateState.Available(release.copy(versionCode = 3)), dismissed = 2)?.action)
    // An update the person started shows until it ends, put away or not.
    assertEquals(true, updateNotice(Reach.Reachable, UpdateState.Downloading(release, 0), dismissed = 2)?.working)
    assertEquals(LineAction.Allow, updateNotice(Reach.Reachable, UpdateState.NeedsPermission(release, java.io.File("x")), dismissed = 2)?.action)
  }
}
