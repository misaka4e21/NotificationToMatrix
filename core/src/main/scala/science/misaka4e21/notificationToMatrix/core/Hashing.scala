package science.misaka4e21.notificationToMatrix.core

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object Hashing {
  def sha256Hex(chunks: Seq[Array[Byte]]): String = {
    val digest = MessageDigest.getInstance("SHA-256")
    chunks.foreach { chunk =>
      digest.update(chunk)
      digest.update(0.toByte)
    }
    digest.digest().map(byte => "%02x".format(byte & 0xff)).mkString
  }
}

object NotificationFingerprint {
  def ofImageUpload(content: ImageContent): String =
    Hashing.sha256Hex(
      Seq(
        "image-upload".getBytes(StandardCharsets.UTF_8),
        content.mimeType.getBytes(StandardCharsets.UTF_8),
        content.width.toString.getBytes(StandardCharsets.UTF_8),
        content.height.toString.getBytes(StandardCharsets.UTF_8),
        content.bytes
      )
    )

  def of(content: OutgoingContent): String = content match {
    case TextContent(body) =>
      Hashing.sha256Hex(
        Seq("text".getBytes(StandardCharsets.UTF_8), body.getBytes(StandardCharsets.UTF_8))
      )
    case ImageContent(bytes, mimeType, _, width, height, caption) =>
      Hashing.sha256Hex(
        Seq(
          "image".getBytes(StandardCharsets.UTF_8),
          mimeType.getBytes(StandardCharsets.UTF_8),
          width.toString.getBytes(StandardCharsets.UTF_8),
          height.toString.getBytes(StandardCharsets.UTF_8),
          caption.getOrElse("").getBytes(StandardCharsets.UTF_8),
          bytes
        )
      )
  }
}

object LedgerScope {
  def key(config: MatrixConfig, notificationKey: String, generation: Long): String =
    Hashing.sha256Hex(
      Seq(
        "notification-to-matrix-v1".getBytes(StandardCharsets.UTF_8),
        config.baseUrl.getBytes(StandardCharsets.UTF_8),
        config.accessToken.getBytes(StandardCharsets.UTF_8),
        config.room.getBytes(StandardCharsets.UTF_8),
        generation.toString.getBytes(StandardCharsets.UTF_8),
        notificationKey.getBytes(StandardCharsets.UTF_8)
      )
    )
}
