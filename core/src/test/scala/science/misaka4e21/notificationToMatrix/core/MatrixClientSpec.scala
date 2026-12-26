package science.misaka4e21.notificationToMatrix.core

import org.junit.Assert._
import org.junit.Test

import java.nio.charset.StandardCharsets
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
    assertEquals(None, encryptionRequest.bodyBytes)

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
    assertEquals(Some(expectedMessageBody(text)), bodyText(sendRequest))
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
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      retryPolicy = RetryPolicy(maxAttempts = 1)
    )

    val result = client.sendText("message")
    assertLeftContains(result, "Could not verify room encryption state")
    assertEquals(1, transport.requests.size)
  }

  @Test
  def retriesTransientSendFailureWithStableTransactionId(): Unit = {
    val waits = ArrayBuffer.empty[Long]
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(500, jsonFields("error" -> "temporary failure"))),
        Right(MatrixHttpResponse(503, "")),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$event")))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      () => "txn-retry",
      RetryPolicy(maxAttempts = 3, initialDelayMillis = 500L, maxDelayMillis = 4000L),
      millis => waits += millis
    )

    assertTrue(client.sendText("message").isRight)
    assertEquals(4, transport.requests.size)
    val sendUrls = transport.requests.drop(1).map(_.url)
    assertEquals(1, sendUrls.distinct.size)
    assertTrue(sendUrls.forall(_.endsWith("/send/m.room.message/txn-retry")))
    assertEquals(Vector(500L, 1000L), waits.toVector)
  }

  @Test
  def retriesNetworkErrorThenSucceeds(): Unit = {
    val waits = ArrayBuffer.empty[Long]
    val transport = new FakeTransport(
      List(
        Left("Network error: timeout"),
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$event")))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      transactionId = () => "txn-network",
      waitForRetry = millis => waits += millis
    )

    assertTrue(client.sendText("message").isRight)
    assertEquals(3, transport.requests.size)
    assertEquals(Vector(500L), waits.toVector)
  }

  @Test
  def doesNotRetryForbiddenOrClientErrors(): Unit = {
    val waits = ArrayBuffer.empty[Long]
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(403, jsonFields("error" -> "not allowed")))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      waitForRetry = millis => waits += millis
    )

    val result = client.sendText("message")
    assertLeftContains(result, "HTTP 403")
    assertEquals(2, transport.requests.size)
    assertTrue(waits.isEmpty)
  }

  @Test
  def stopsRetryingAfterMaximumAttempts(): Unit = {
    val waits = ArrayBuffer.empty[Long]
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(503, "")),
        Right(MatrixHttpResponse(503, "")),
        Right(MatrixHttpResponse(503, ""))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      waitForRetry = millis => waits += millis
    )

    val result = client.sendText("message")
    assertLeftContains(result, "HTTP 503")
    assertEquals(4, transport.requests.size)
    assertEquals(Vector(500L, 1000L), waits.toVector)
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

  @Test
  def failsClosedForNonMatrix404DuringEncryptionCheck(): Unit = {
    val transport = new FakeTransport(
      List(Right(MatrixHttpResponse(404, "<html>not found</html>")))
    )
    val client = new MatrixClient(config("!room:matrix.example.org"), transport)

    val result = client.sendText("message")
    assertLeftContains(result, "Could not verify room encryption state")
    assertEquals(1, transport.requests.size)
  }

  @Test
  def uploadsImageAndSendsMImageEvent(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(
          MatrixHttpResponse(
            200,
            jsonFields("content_uri" -> "mxc://matrix.example.org/media123")
          )
        ),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$image-event")))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      () => "txn-image"
    )
    val imageBytes = Array[Byte](1, 2, 3)
    val image = ImageContent(
      bytes = imageBytes,
      mimeType = "image/jpeg",
      filename = "notification.jpg",
      width = 640,
      height = 480,
      caption = Some("caption")
    )

    val result = client.send(image)
    assertEquals(Right("$image-event"), result.map(_.eventId))
    result match {
      case Right(sent) =>
        assertEquals("caption", sent.actualContent.body)
      case Left(error) =>
        fail("Expected image send to succeed, got " + error)
    }
    assertEquals(3, transport.requests.size)

    val uploadRequest = transport.requests(1)
    assertEquals("POST", uploadRequest.method)
    assertEquals(
      "https://matrix.example.org/_matrix/media/v3/upload?filename=notification.jpg",
      uploadRequest.url
    )
    assertEquals(Some("image/jpeg"), uploadRequest.headers.get("Content-Type"))
    assertArrayEquals(imageBytes, uploadRequest.bodyBytes.getOrElse(Array.emptyByteArray))

    val sendRequest = transport.requests(2)
    assertEquals("PUT", sendRequest.method)
    assertTrue(sendRequest.url.endsWith("/send/m.room.message/txn-image"))
    assertEquals(Some(expectedImageBody(imageBytes.length)), bodyText(sendRequest))
  }

  @Test
  def reusesUploadedMediaUriForRepeatedImageContent(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(
          MatrixHttpResponse(
            200,
            jsonFields("content_uri" -> "mxc://matrix.example.org/media123")
          )
        ),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$first"))),
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$second")))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      () => "txn-image"
    )
    val image = ImageContent(
      Array[Byte](1, 2, 3),
      "image/jpeg",
      "notification.jpg",
      20,
      20,
      Some("caption")
    )

    assertTrue(client.send(image).isRight)
    assertTrue(client.send(image.copy(caption = Some("changed caption"))).isRight)
    assertEquals(
      Vector("GET", "POST", "PUT", "GET", "PUT"),
      transport.requests.map(_.method).toVector
    )
  }

  @Test
  def fallsBackToCaptionWhenImageUploadFails(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(
          MatrixHttpResponse(
            403,
            jsonFields("errcode" -> "M_FORBIDDEN", "error" -> "quota exceeded")
          )
        ),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$text-event")))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      () => "txn-text"
    )
    val image = ImageContent(
      Array[Byte](1, 2, 3),
      "image/jpeg",
      "notification.jpg",
      10,
      10,
      Some("fallback caption")
    )

    val result = client.send(image)
    result match {
      case Right(sent) =>
        assertEquals(TextContent("fallback caption"), sent.actualContent)
      case Left(error) =>
        fail("Expected text fallback, got " + error)
    }
    assertEquals(3, transport.requests.size)
    assertEquals(
      Some(expectedMessageBody("fallback caption")),
      bodyText(transport.requests(2))
    )
  }

  @Test
  def failsWhenImageUploadFailsWithoutCaption(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(
          MatrixHttpResponse(
            413,
            jsonFields("errcode" -> "M_TOO_LARGE", "error" -> "too large")
          )
        )
      )
    )
    val client = new MatrixClient(config("!room:matrix.example.org"), transport)
    val image = ImageContent(
      Array[Byte](1, 2, 3),
      "image/jpeg",
      "notification.jpg",
      10,
      10,
      None
    )

    val result = client.send(image)
    assertLeftContains(result, "HTTP 413")
    assertEquals(2, transport.requests.size)
  }

  @Test
  def editsExistingMessageWithReplaceRelation(): Unit = {
    val transport = new FakeTransport(
      List(
        Right(MatrixHttpResponse(404, "")),
        Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$edit-event")))
      )
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      () => "txn-edit"
    )

    val result = client.editMessage("$original", TextContent("updated"))
    assertEquals(Right(TextContent("updated")), result)
    assertEquals(2, transport.requests.size)

    val editRequest = transport.requests(1)
    assertEquals("PUT", editRequest.method)
    assertEquals(
      "https://matrix.example.org/_matrix/client/v3/rooms/" +
        "%21room%3Amatrix.example.org/send/m.room.message/txn-edit",
      editRequest.url
    )
    assertEquals(Some(expectedEditBody("$original", "updated")), bodyText(editRequest))
  }

  @Test
  def redactsMessageWhenSourceAppRemovesNotification(): Unit = {
    val transport = new FakeTransport(
      List(Right(MatrixHttpResponse(200, jsonFields("event_id" -> "$redaction"))))
    )
    val client = new MatrixClient(
      config("!room:matrix.example.org"),
      transport,
      () => "txn-redact"
    )

    val result = client.redact("$original", "Notification removed by source app")
    assertTrue(result.isRight)
    assertEquals(1, transport.requests.size)

    val redactionRequest = transport.requests(0)
    assertEquals("PUT", redactionRequest.method)
    assertEquals(
      "https://matrix.example.org/_matrix/client/v3/rooms/" +
        "%21room%3Amatrix.example.org/redact/%24original/txn-redact",
      redactionRequest.url
    )
    assertEquals(
      Some(jsonFields("reason" -> "Notification removed by source app")),
      bodyText(redactionRequest)
    )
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
    jsonObject(
      "msgtype" -> JsonSupport.quote("m.text"),
      "body" -> JsonSupport.quote(text)
    )

  private def expectedImageBody(size: Int): String = {
    val info = jsonObject(
      "mimetype" -> JsonSupport.quote("image/jpeg"),
      "w" -> "640",
      "h" -> "480",
      "size" -> size.toString
    )
    jsonObject(
      "msgtype" -> JsonSupport.quote("m.image"),
      "body" -> JsonSupport.quote("caption"),
      "url" -> JsonSupport.quote("mxc://matrix.example.org/media123"),
      "info" -> info
    )
  }

  private def expectedEditBody(originalEventId: String, newBody: String): String = {
    val relatesTo = jsonObject(
      "rel_type" -> JsonSupport.quote("m.replace"),
      "event_id" -> JsonSupport.quote(originalEventId)
    )
    val newContent = jsonObject(
      "msgtype" -> JsonSupport.quote("m.text"),
      "body" -> JsonSupport.quote(newBody)
    )
    jsonObject(
      "msgtype" -> JsonSupport.quote("m.text"),
      "body" -> JsonSupport.quote("* " + newBody),
      "m.relates_to" -> relatesTo,
      "m.new_content" -> newContent
    )
  }

  private def jsonObject(fields: (String, String)*): String =
    fields
      .map { case (key, value) => JsonSupport.quote(key) + ":" + value }
      .mkString("{", ",", "}")

  private def bodyText(request: MatrixHttpRequest): Option[String] =
    request.bodyBytes.map(bytes => new String(bytes, StandardCharsets.UTF_8))

  private def assertLeftContains(
      result: Either[String, _],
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
