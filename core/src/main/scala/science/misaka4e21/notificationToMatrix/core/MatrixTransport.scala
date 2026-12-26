package science.misaka4e21.notificationToMatrix.core

final case class MatrixHttpRequest(
    method: String,
    url: String,
    headers: Map[String, String],
    bodyBytes: Option[Array[Byte]] = None
)

final case class MatrixHttpResponse(statusCode: Int, body: String)

trait MatrixHttpTransport {
  def execute(request: MatrixHttpRequest): Either[String, MatrixHttpResponse]
}
