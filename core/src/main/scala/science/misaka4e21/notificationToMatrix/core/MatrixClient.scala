package science.misaka4e21.notificationToMatrix.core

import java.nio.charset.StandardCharsets
import java.util.UUID
import scala.collection.mutable

final class MatrixClient(
    config: MatrixConfig,
    transport: MatrixHttpTransport = new UrlConnectionMatrixTransport,
    transactionId: () => String = () => UUID.randomUUID().toString,
    retryPolicy: RetryPolicy = RetryPolicy(),
    waitForRetry: Long => Unit = millis => Thread.sleep(millis)
) {
  import MatrixClient._

  @volatile private var resolvedRoomId: Option[String] =
    if (config.room.startsWith("!")) Some(config.room) else None
  @volatile private var encryptedRoomConfirmed = false
  private val uploadedImageCache = mutable.LinkedHashMap.empty[String, String]

  def send(content: OutgoingContent): Either[String, SentMessage] = synchronized {
    for {
      roomId <- resolveRoomId()
      _ <- requirePlaintextRoom(roomId)
      rendered <- renderContent(content)
      response <- executeSend(roomId, rendered.json)
      eventId <- eventIdFrom(response)
    } yield SentMessage(eventId, rendered.actualContent)
  }

  def sendText(text: String): Either[String, Unit] =
    send(TextContent(text)).map(_ => ())

  def editMessage(
      originalEventId: String,
      content: OutgoingContent
  ): Either[String, OutgoingContent] = synchronized {
    if (originalEventId == null || originalEventId.trim.isEmpty) {
      return Left("Original Matrix event ID is required.")
    }
    for {
      roomId <- resolveRoomId()
      _ <- requirePlaintextRoom(roomId)
      rendered <- renderContent(content)
      response <- executeSend(roomId, renderEdit(rendered, originalEventId))
      _ <- responseToUnit("Edit message", response)
    } yield rendered.actualContent
  }

  def redact(
      eventId: String,
      reason: String = "Notification removed by source app"
  ): Either[String, Unit] = synchronized {
    if (eventId == null || eventId.trim.isEmpty) {
      return Left("Matrix event ID is required.")
    }
    val body = jsonObjectRaw(Seq("reason" -> JsonSupport.quote(reason)))
    for {
      roomId <- resolveRoomId()
      response <- executeWithRetry(
        "Redact message",
        buildRequest(
          method = "PUT",
          path = apiPrefix + "/rooms/" + encodePathSegment(roomId) +
            "/redact/" + encodePathSegment(eventId) + "/" +
            encodePathSegment(transactionId()),
          body = Some(body)
        )
      )
      result <- responseToUnit("Redact message", response)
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
        executeWithRetry("Resolve room alias", request).flatMap { response =>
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
    executeWithRetry("Check room encryption", request) match {
      case Left(error) =>
        Left("Could not verify room encryption state: " + error)
      case Right(response)
          if response.statusCode == 404 && isMissingEncryptionState(response.body) =>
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

  private def renderContent(content: OutgoingContent): Either[String, RenderedContent] =
    content match {
      case TextContent(body) =>
        if (body.trim.isEmpty) Left("Text message body is required.")
        else Right(renderText(body))
      case image: ImageContent =>
        uploadImage(image) match {
          case Right(mxcUri) =>
            Right(renderImage(image, mxcUri))
          case Left(uploadError) =>
            image.caption.map(_.trim).filter(_.nonEmpty) match {
              case Some(caption) => Right(renderText(caption))
              case None          => Left(uploadError)
            }
        }
    }

  private def renderText(body: String): RenderedContent = {
    val content = TextContent(body)
    val json = jsonObjectRaw(
      Seq(
        "msgtype" -> JsonSupport.quote("m.text"),
        "body" -> JsonSupport.quote(body)
      )
    )
    RenderedContent(content, body, json)
  }

  private def renderImage(image: ImageContent, mxcUri: String): RenderedContent = {
    val info = jsonObjectRaw(
      Seq(
        "mimetype" -> JsonSupport.quote(image.mimeType),
        "w" -> image.width.toString,
        "h" -> image.height.toString,
        "size" -> image.bytes.length.toString
      )
    )
    val json = jsonObjectRaw(
      Seq(
        "msgtype" -> JsonSupport.quote("m.image"),
        "body" -> JsonSupport.quote(image.body),
        "url" -> JsonSupport.quote(mxcUri),
        "info" -> info
      )
    )
    RenderedContent(image, image.body, json)
  }

  private def renderEdit(rendered: RenderedContent, originalEventId: String): String = {
    val relatesTo = jsonObjectRaw(
      Seq(
        "rel_type" -> JsonSupport.quote("m.replace"),
        "event_id" -> JsonSupport.quote(originalEventId)
      )
    )
    val fallbackBody = if (rendered.body.trim.nonEmpty) rendered.body else "edited message"
    jsonObjectRaw(
      Seq(
        "msgtype" -> JsonSupport.quote("m.text"),
        "body" -> JsonSupport.quote("* " + fallbackBody),
        "m.relates_to" -> relatesTo,
        "m.new_content" -> rendered.json
      )
    )
  }

  private def uploadImage(image: ImageContent): Either[String, String] = {
    if (image.bytes.isEmpty) return Left("Notification image is empty.")
    if (image.mimeType.trim.isEmpty) return Left("Notification image MIME type is required.")
    if (image.width <= 0 || image.height <= 0) {
      return Left("Notification image dimensions are invalid.")
    }

    val cacheKey = NotificationFingerprint.ofImageUpload(image)
    uploadedImageCache.get(cacheKey) match {
      case Some(contentUri) => return Right(contentUri)
      case None             => ()
    }

    val filename =
      if (image.filename.trim.nonEmpty) image.filename else "notification.jpg"
    val request = MatrixHttpRequest(
      method = "POST",
      url = config.baseUrl + mediaPrefix + "/upload?filename=" +
        encodePathSegment(filename),
      headers = authHeaders(Some(image.mimeType)),
      bodyBytes = Some(image.bytes)
    )
    executeWithRetry("Upload notification image", request).flatMap { response =>
      if (!isSuccess(response.statusCode)) {
        Left(describeError("Upload notification image", response))
      } else {
        JsonSupport
          .stringField(response.body, "content_uri")
          .filter(_.startsWith("mxc://")) match {
          case Some(contentUri) =>
            rememberUploadedImage(cacheKey, contentUri)
            Right(contentUri)
          case None             => Left("Matrix media upload returned no valid content_uri.")
        }
      }
    }
  }

  private def rememberUploadedImage(cacheKey: String, contentUri: String): Unit = {
    uploadedImageCache.remove(cacheKey)
    uploadedImageCache.put(cacheKey, contentUri)
    while (uploadedImageCache.size > MatrixClient.MaxUploadedImageCacheEntries) {
      uploadedImageCache.remove(uploadedImageCache.head._1)
    }
  }

  private def executeSend(
      roomId: String,
      body: String
  ): Either[String, MatrixHttpResponse] =
    executeWithRetry(
      "Send message",
      buildRequest(
        method = "PUT",
        path = apiPrefix + "/rooms/" + encodePathSegment(roomId) +
          "/send/m.room.message/" + encodePathSegment(transactionId()),
        body = Some(body)
      )
    )

  private def executeWithRetry(
      operation: String,
      request: MatrixHttpRequest
  ): Either[String, MatrixHttpResponse] = {
    var attempt = 1
    var lastResult: Either[String, MatrixHttpResponse] =
      Left("Matrix request was not executed.")
    var done = false

    while (!done) {
      val result = transport.execute(request)
      val retryable = result match {
        case Left(error)     => MatrixTransportErrors.isRetryable(error)
        case Right(response) => retryPolicy.shouldRetryStatus(response.statusCode)
      }

      if (!retryable || attempt >= retryPolicy.maxAttempts) {
        lastResult = result
        done = true
      } else {
        val delayMillis = retryPolicy.delayForRetry(attempt)
        try {
          waitForRetry(delayMillis)
          attempt += 1
        } catch {
          case _: InterruptedException =>
            Thread.currentThread().interrupt()
            return Left(operation + " interrupted while waiting to retry.")
        }
      }
    }
    lastResult
  }

  private def eventIdFrom(response: MatrixHttpResponse): Either[String, String] =
    responseToUnit("Send message", response).flatMap { _ =>
      JsonSupport.stringField(response.body, "event_id").filter(_.nonEmpty) match {
        case Some(eventId) => Right(eventId)
        case None =>
          Left("Matrix accepted the message but returned no event_id.")
      }
    }

  private def responseToUnit(
      operation: String,
      response: MatrixHttpResponse
  ): Either[String, Unit] =
    if (isSuccess(response.statusCode)) Right(())
    else Left(describeError(operation, response))

  private def buildRequest(
      method: String,
      path: String,
      body: Option[String] = None
  ): MatrixHttpRequest = {
    val contentType =
      if (body.nonEmpty) Some("application/json; charset=utf-8") else None
    MatrixHttpRequest(
      method = method,
      url = config.baseUrl + path,
      headers = authHeaders(contentType),
      bodyBytes = body.map(_.getBytes(StandardCharsets.UTF_8))
    )
  }

  private def authHeaders(contentType: Option[String]): Map[String, String] = {
    val headers = Map(
      "Authorization" -> ("Bearer " + config.accessToken),
      "Accept" -> "application/json",
      "User-Agent" -> "NotificationToMatrix/1.0"
    )
    contentType.fold(headers)(value => headers + ("Content-Type" -> value))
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
      case 413 => "Uploaded content is too large (HTTP 413)" + detail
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
  private val mediaPrefix = "/_matrix/media/v3"
  private val EncryptedRoomError =
    "Encrypted Matrix rooms are not supported. This app sends plaintext messages only."
  private val HexDigits = "0123456789ABCDEF"
  private val MaxUploadedImageCacheEntries = 8

  private final case class RenderedContent(
      actualContent: OutgoingContent,
      body: String,
      json: String
  )

  private def isSuccess(statusCode: Int): Boolean =
    statusCode >= 200 && statusCode < 300

  private def isMissingEncryptionState(body: String): Boolean = {
    val trimmed = Option(body).getOrElse("").trim
    trimmed.isEmpty ||
    JsonSupport.stringField(trimmed, "errcode").contains("M_NOT_FOUND")
  }

  private def jsonObjectRaw(fields: Seq[(String, String)]): String =
    fields
      .map { case (key, value) => JsonSupport.quote(key) + ":" + value }
      .mkString("{", ",", "}")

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
