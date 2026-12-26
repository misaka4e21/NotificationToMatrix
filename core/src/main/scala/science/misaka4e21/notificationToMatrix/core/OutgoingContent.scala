package science.misaka4e21.notificationToMatrix.core

final case class EncodedImage(
    bytes: Array[Byte],
    mimeType: String,
    width: Int,
    height: Int
)

sealed trait OutgoingContent {
  def body: String
}

final case class TextContent(body: String) extends OutgoingContent

final case class ImageContent(
    bytes: Array[Byte],
    mimeType: String,
    filename: String,
    width: Int,
    height: Int,
    caption: Option[String]
) extends OutgoingContent {
  override def body: String =
    caption.map(_.trim).filter(_.nonEmpty).getOrElse(filename)
}

final case class SentMessage(eventId: String, actualContent: OutgoingContent)
