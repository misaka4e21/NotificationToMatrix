package science.misaka4e21.notificationToMatrix.core

import java.io.{ByteArrayOutputStream, IOException, InputStream}
import java.net.{HttpURLConnection, URL}
import java.nio.charset.StandardCharsets

final class UrlConnectionMatrixTransport(
    connectTimeoutMs: Int = 10000,
    readTimeoutMs: Int = 15000
) extends MatrixHttpTransport {

  override def execute(request: MatrixHttpRequest): Either[String, MatrixHttpResponse] = {
    var connection: HttpURLConnection = null
    try {
      val url = new URL(request.url)
      if (!"https".equalsIgnoreCase(url.getProtocol)) {
        return Left("Refusing to send a Matrix request over a non-HTTPS connection.")
      }

      connection = url.openConnection().asInstanceOf[HttpURLConnection]
      connection.setRequestMethod(request.method)
      connection.setInstanceFollowRedirects(false)
      connection.setConnectTimeout(connectTimeoutMs)
      connection.setReadTimeout(readTimeoutMs)
      connection.setUseCaches(false)
      request.headers.foreach { case (name, value) =>
        connection.setRequestProperty(name, value)
      }

      request.body.foreach { body =>
        val bytes = body.getBytes(StandardCharsets.UTF_8)
        connection.setDoOutput(true)
        connection.setFixedLengthStreamingMode(bytes.length)
        val output = connection.getOutputStream
        try output.write(bytes)
        finally output.close()
      }

      val statusCode = connection.getResponseCode
      val stream =
        if (statusCode >= 200 && statusCode < 300) connection.getInputStream
        else connection.getErrorStream
      Right(MatrixHttpResponse(statusCode, readFully(stream)))
    } catch {
      case exception: IOException =>
        val detail = Option(exception.getMessage).filter(_.nonEmpty).fold("")(": " + _)
        Left("Network error" + detail)
    } finally {
      if (connection != null) connection.disconnect()
    }
  }

  private def readFully(stream: InputStream): String = {
    if (stream == null) return ""

    val buffer = new Array[Byte](4096)
    val output = new ByteArrayOutputStream()
    try {
      var count = stream.read(buffer)
      while (count != -1) {
        output.write(buffer, 0, count)
        count = stream.read(buffer)
      }
      new String(output.toByteArray, StandardCharsets.UTF_8)
    } finally {
      stream.close()
    }
  }
}
