package science.misaka4e21.notificationToMatrix.core

import java.nio.charset.StandardCharsets
import java.util.UUID

final class MatrixClient(
    config: MatrixConfig,
    transport: MatrixHttpTransport = new UrlConnectionMatrixTransport,
    transactionId: () => String = () => UUID.randomUUID().toString
) {
  import MatrixClient._

  @volatile private var resolvedRoomId: Option[String] =
    if (config.room.startsWith("!")) Some(config.room) else None
  @volatile private var encryptedRoomConfirmed = false

  def sendText(text: String): Either[String, Unit] = synchronized {
    for {
      roomId <- resolveRoomId()
      _ <- requirePlaintextRoom(roomId)
      response <- transport.execute(
        buildRequest(
          method = "PUT",
          path = apiPrefix + "/rooms/" + encodePathSegment(roomId) +
            "/send/m.room.message/" + encodePathSegment(transactionId()),
          body = Some(buildMessageBody(text))
        )
      )
      result <- responseToUnit("Send message", response)
    } yield result
  }

  private def resolveRoomId(): Either[String, String] = {
    resolvedRoomId match {
      case Some(roomId) => Right(roomId)
      case None =>
        val request = buildRequest(
          method = "GET",
          path = apiPrefix + "/directory/room/" + encodePathSegment(config.room)
        )
        transport.execute(request).flatMap { response =>
          if (isSuccess(response.statusCode)) {
            JsonSupport.stringField(response.body, "room_id").filter(_.nonEmpty) match {
              case Some(roomId) =>
                resolvedRoomId = Some(roomId)
                Right(roomId)
              case None =>
                Left("Room alias resolution returned no room_id.")
            }
          } else {
            Left(describeError("Resolve room alias", response))
          }
        }
    }
  }

  private def requirePlaintextRoom(roomId: String): Either[String, Unit] = {
    if (encryptedRoomConfirmed) return Left(EncryptedRoomError)

    val request = buildRequest(
      method = "GET",
      path = apiPrefix + "/rooms/" + encodePathSegment(roomId) + "/state/m.room.encryption"
    )
    transport.execute(request) match {
      case Left(error) =>
        Left("Could not verify room encryption state: " + error)
      case Right(response) if response.statusCode == 404 =>
        Right(())
      case Right(response) if isSuccess(response.statusCode) =>
        encryptedRoomConfirmed = true
        val algorithm =
          JsonSupport.stringField(response.body, "algorithm").getOrElse("unknown")
        Left(
          "Encrypted Matrix rooms are not supported (algorithm: " + algorithm +
            "). Configure an unencrypted room."
        )
      case Right(response) =>
        Left(
          "Could not verify room encryption state: " +
            describeError("Check room encryption", response)
        )
    }
  }

  private def responseToUnit(operation: String, response: MatrixHttpResponse): Either[String, Unit] =
    if (isSuccess(response.statusCode)) Right(())
    else Left(describeError(operation, response))

  private def buildRequest(
      method: String,
      path: String,
      body: Option[String] = None
  ): MatrixHttpRequest = {
    val headers = Map(
      "Authorization" -> ("Bearer " + config.accessToken),
      "Accept" -> "application/json",
      "User-Agent" -> "NotificationToMatrix/1.0"
    ) ++ body.map(_ => "Content-Type" -> "application/json; charset=utf-8")
    MatrixHttpRequest(method, config.baseUrl + path, headers, body)
  }

  private def describeError(operation: String, response: MatrixHttpResponse): String = {
    val serverMessage = JsonSupport
      .stringField(response.body, "error")
      .filter(_.nonEmpty)
      .map(_.take(300))
    val detail = serverMessage.fold("")(": " + _)

    response.statusCode match {
      case 401 => "Access token is invalid or expired (HTTP 401)" + detail
      case 403 => "Matrix rejected the request (HTTP 403)" + detail
      case 404 => "Matrix resource not found (HTTP 404)" + detail
      case 429 => "Matrix rate limit reached (HTTP 429)" + detail
      case code if code >= 500 =>
        "Matrix server error (HTTP " + code + ")" + detail
      case code if code >= 300 && code < 400 =>
        "Unexpected Matrix redirect (HTTP " + code + "). Check the home server URL."
      case code =>
        operation + " failed (HTTP " + code + ")" + detail
    }
  }
}

object MatrixClient {
  private val apiPrefix = "/_matrix/client/v3"
  private val EncryptedRoomError =
    "Encrypted Matrix rooms are not supported. This app sends plaintext messages only."
  private val HexDigits = "0123456789ABCDEF"

  private def isSuccess(statusCode: Int): Boolean =
    statusCode >= 200 && statusCode < 300

  private def buildMessageBody(text: String): String =
    "{" +
      JsonSupport.quote("msgtype") + ":" + JsonSupport.quote("m.text") + "," +
      JsonSupport.quote("body") + ":" + JsonSupport.quote(text) +
      "}"

  private def encodePathSegment(value: String): String = {
    val bytes = value.getBytes(StandardCharsets.UTF_8)
    val builder = new StringBuilder(bytes.length)
    var index = 0
    while (index < bytes.length) {
      val unsigned = bytes(index) & 0xff
      if (
        (unsigned >= 'A' && unsigned <= 'Z') ||
        (unsigned >= 'a' && unsigned <= 'z') ||
        (unsigned >= '0' && unsigned <= '9') ||
        unsigned == '-' || unsigned == '.' || unsigned == '_' || unsigned == '~'
      ) {
        builder.append(unsigned.toChar)
      } else {
        builder.append('%')
        builder.append(HexDigits.charAt(unsigned >>> 4))
        builder.append(HexDigits.charAt(unsigned & 0x0f))
      }
      index += 1
    }
    builder.toString()
  }
}
