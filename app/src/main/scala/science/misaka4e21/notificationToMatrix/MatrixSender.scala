package science.misaka4e21.notificationToMatrix

import science.misaka4e21.notificationToMatrix.core.{
  MatrixClient,
  MatrixConfig,
  OutgoingContent,
  SentMessage
}

final class MatrixSender(config: MatrixConfig) {
  private val client = new MatrixClient(config)

  def sendMsg(text: String): Either[String, Unit] = client.sendText(text)

  def send(content: OutgoingContent): Either[String, SentMessage] =
    client.send(content)

  def edit(
      eventId: String,
      content: OutgoingContent
  ): Either[String, OutgoingContent] =
    client.editMessage(eventId, content)

  def redact(eventId: String): Either[String, Unit] =
    client.redact(eventId)
}
