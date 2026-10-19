package dev.medra.app.data

import com.sun.net.httpserver.HttpServer
import dev.medra.app.R
import dev.medra.app.ui.connection.LineAction
import dev.medra.app.ui.connection.topLine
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
    assertEquals(LineAction.NetworkSettings, topLine(Reach.Unreachable(Reason.NoNetwork), UpdateState.Idle)?.action)
    assertEquals(LineAction.OpenTailscale, topLine(Reach.Unreachable(Reason.NoVpn), UpdateState.Idle)?.action)
    assertEquals(LineAction.Retry, topLine(Reach.Unreachable(Reason.NoAnswer), UpdateState.Idle)?.action)
    assertEquals(LineAction.ConnectAgain, topLine(Reach.Unreachable(Reason.Refused), UpdateState.Idle)?.action)
    assertEquals(R.string.reach_checking, topLine(Reach.Unreachable(Reason.NoAnswer), UpdateState.Idle, retrying = true)?.text)
    // Nothing while the first probe runs, before pairing, or when all is well.
    assertNull(topLine(Reach.Checking, UpdateState.Idle))
    assertNull(topLine(Reach.NotPaired, UpdateState.Idle))
    assertNull(topLine(Reach.Reachable, UpdateState.Idle))
    // An update shows only while the server can be reached; the connection comes first.
    val release = Release(2, "", 1, "a".repeat(64))
    assertEquals(LineAction.Update, topLine(Reach.Reachable, UpdateState.Available(release))?.action)
    assertEquals(LineAction.Retry, topLine(Reach.Unreachable(Reason.NoAnswer), UpdateState.Available(release))?.action)
    assertEquals(true, topLine(Reach.Reachable, UpdateState.Downloading(release, 0))?.working)
    assertEquals(LineAction.Allow, topLine(Reach.Reachable, UpdateState.NeedsPermission(release, java.io.File("x")))?.action)
  }
}
