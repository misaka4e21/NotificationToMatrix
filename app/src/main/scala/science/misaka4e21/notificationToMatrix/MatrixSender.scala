package science.misaka4e21.notificationToMatrix

import science.misaka4e21.notificationToMatrix.core.{MatrixClient, MatrixConfig}

final class MatrixSender(config: MatrixConfig) {
  private val client = new MatrixClient(config)

  def sendMsg(text: String): Either[String, Unit] = client.sendText(text)
}
