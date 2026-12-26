package science.misaka4e21.notificationToMatrix.core

import org.junit.Assert._
import org.junit.Test

import scala.collection.mutable.ArrayBuffer

private[core] final class FakeTransport(
    initialResponses: List[Either[String, MatrixHttpResponse]]
) extends MatrixHttpTransport {
  val requests: ArrayBuffer[MatrixHttpRequest] = ArrayBuffer.empty
  private var remaining = initialResponses

  override def execute(request: MatrixHttpRequest): Either[String, MatrixHttpResponse] = {
    requests += request
    remaining match {
      case response :: rest =>
        remaining = rest
        response
      case Nil =>
        Left("Unexpected request: " + request.method + " " + request.url)
    }
  }
}

class MatrixClientSpec {
  @Test
  def sendsPlaintextMessageAfterCheckingRoomEncryption(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$event")))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org", "https://matrix.example.org/subpath/"),
      transport,
      () => "txn-1"
    )
    val text = "Hello" + 10.toChar + "World"

    assertTrue(client.sendText(text).isRight)
    assertEquals(2, transport.requests.size)

    val encryptionRequest = transport.requests(0)
    assertEquals("GET", encryptionRequest.method)
    assertEquals(
      "https://matrix.example.org/subpath/_matrix/client/v3/rooms/" +
        "%21room%3Amatrix.example.org/state/m.room.encryption",
      encryptionRequest.url
    )
    assertEquals(Some("Bearer secret-token"), encryptionRequest.headers.get("Authorization"))
    assertEquals(None, encryptionRequest.body)

    val sendRequest = transport.requests(1)
    assertEquals("PUT", sendRequest.method)
    assertEquals(
      "https://matrix.example.org/subpath/_matrix/client/v3/rooms/" +
        "%21room%3Amatrix.example.org/send/m.room.message/txn-1",
      sendRequest.url
    )
    assertEquals(Some("Bearer secret-token"), sendRequest.headers.get("Authorization"))
    assertEquals(
      Some("application/json; charset=utf-8"),
      sendRequest.headers.get("Content-Type")
    )
    assertEquals(Some(expectedMessageBody(text)), sendRequest.body)
  }

  @Test
  def refusesEncryptedRoomsAndCachesTheDecision(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(
          MatrixHttpResponse(200, jsonFields("algorithm" -> "m.megolm.v1.aes-sha2"))
        )
      )
    )
    val client = new MatrixClient(config("!room:matrix.example.org"), transport)

    val first = client.sendText("private notification")
    assertLeftContains(first, "Encrypted Matrix rooms are not supported")
    val second = client.sendText("another notification")
    assertLeftContains(second, "Encrypted Matrix rooms are not supported")

    assertEquals(1, transport.requests.size)
    assertEquals("GET", transport.requests(0).method)
  }

  @Test
  def rechecksPlaintextRoomBeforeEverySend(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$first"))),
        Right(
          MatrixHttpResponse(200, jsonFields("algorithm" -> "m.megolm.v1.aes-sha2"))
        )
      )
    )
    val client = new MatrixClient(config("!room:matrix.example.org"), transport)

    assertTrue(client.sendText("first message").isRight)
    val second = client.sendText("second message")
    assertLeftContains(second, "Encrypted Matrix rooms are not supported")

    assertEquals(3, transport.requests.size)
    assertEquals("GET", transport.requests(0).method)
    assertEquals("PUT", transport.requests(1).method)
    assertEquals("GET", transport.requests(2).method)
  }

  @Test
  def resolvesRoomAliasesBeforeSending(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(
          MatrixHttpResponse(
            200,
            jsonFields("room_id" -> "!resolved:matrix.example.org")
          )
        ),
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$alias-event")))
      )
    )
    val client = new MatrixClient(
      config("#alerts:matrix.example.org"),
      transport,
      () => "txn-alias"
    )

    assertTrue(client.sendText("alias test").isRight)
    assertEquals(3, transport.requests.size)
    assertEquals(
      "https://matrix.example.org/_matrix/client/v3/directory/room/" +
        "%23alerts%3Amatrix.example.org",
      transport.requests(0).url
    )
    assertEquals(
      "https://matrix.example.org/_matrix/client/v3/rooms/" +
        "%21resolved%3Amatrix.example.org/state/m.room.encryption",
      transport.requests(1).url
    )
    assertEquals(
      "https://matrix.example.org/_matrix/client/v3/rooms/" +
        "%21resolved%3Amatrix.example.org/send/m.room.message/txn-alias",
      transport.requests(2).url
    )
  }

  @Test
  def reportsApiErrorsWithoutLeakingTheToken(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(
          MatrixHttpResponse(
            401,
            jsonFields(
              "errcode" -> "M_UNKNOWN_TOKEN",
              "error" -> "Invalid access token passed."
            )
          )
        )
      )
    )
    val client = new MatrixClient(config("!room:matrix.example.org"), transport)

    val result = client.sendText("message")
    assertLeftContains(result, "HTTP 401")
    assertLeftContains(result, "Invalid access token passed.")

    result match {
      case Left(message) =>
        assertFalse(message.contains("secret-token"))
      case Right(_) =>
        fail("Expected an error")
    }
  }

  @Test
  def failsClosedWhenEncryptionStateCannotBeVerified(): Unit = {
    val transport = new FakeTransport(List(Left("Network error: timeout")))
    val client = new MatrixClient(config("!room:matrix.example.org"), transport)

    val result = client.sendText("message")
    assertLeftContains(result, "Could not verify room encryption state")
    assertEquals(1, transport.requests.size)
  }

  @Test
  def failsClosedWhenRoomStateIsForbidden(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(
          MatrixHttpResponse(403, jsonFields("error" -> "User is not in room"))
        )
      )
    )
    val client = new MatrixClient(config("!room:matrix.example.org"), transport)

    val result = client.sendText("message")
    assertLeftContains(result, "HTTP 403")
    assertLeftContains(result, "User is not in room")
    assertEquals(1, transport.requests.size)
  }

  private def config(
      room: String,
      homeServer: String = "https://matrix.example.org"
  ): MatrixConfig =
    MatrixConfig
      .parse(homeServer, "secret-token", room)
      .getOrElse(throw new AssertionError("Expected valid test configuration"))

  private def jsonFields(fields: (String, String)*): String =
    fields
      .map { case (key, value) =>
        JsonSupport.quote(key) + ":" + JsonSupport.quote(value)
      }
      .mkString("{", ",", "}")

  private def expectedMessageBody(text: String): String =
    "{" +
      JsonSupport.quote("msgtype") + ":" + JsonSupport.quote("m.text") + "," +
      JsonSupport.quote("body") + ":" + JsonSupport.quote(text) +
      "}"

  private def assertLeftContains(
      result: Either[String, Unit],
      expectedFragment: String
  ): Unit = {
    result match {
      case Left(message) =>
        assertTrue(
          "Expected error containing [" + expectedFragment + "], got [" + message + "]",
          message.contains(expectedFragment)
        )
      case Right(_) =>
        fail("Expected an error containing [" + expectedFragment + "]")
    }
  }
}
