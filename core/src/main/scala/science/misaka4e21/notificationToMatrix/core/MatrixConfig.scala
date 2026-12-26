package science.misaka4e21.notificationToMatrix.core

import java.net.{URI, URISyntaxException}

final case class MatrixConfig(baseUrl: String, accessToken: String, room: String)

object MatrixConfig {
  def parse(
      rawHomeServer: String,
      rawAccessToken: String,
      rawRoom: String
  ): Either[String, MatrixConfig] = {
    val homeServer = Option(rawHomeServer).getOrElse("").trim
    val accessToken = Option(rawAccessToken).getOrElse("").trim
    val room = Option(rawRoom).getOrElse("").trim

    for {
      base <- normalizeBaseUrl(homeServer)
      _ <- if (accessToken.nonEmpty) Right(()) else Left("Access token is required.")
      roomId <- normalizeRoom(room, base.serverName)
    } yield MatrixConfig(base.baseUrl, accessToken, roomId)
  }

  private final case class NormalizedBase(baseUrl: String, serverName: String)

  private def normalizeBaseUrl(raw: String): Either[String, NormalizedBase] = {
    if (raw.isEmpty) return Left("Home server URL is required.")

    val candidate = if (raw.contains("://")) raw else "https://" + raw
    val uri =
      try new URI(candidate)
      catch {
        case _: URISyntaxException => return Left("Home server URL is invalid.")
      }

    if (!Option(uri.getScheme).exists(_.equalsIgnoreCase("https"))) {
      return Left("Home server URL must use https://.")
    }
    if (Option(uri.getRawUserInfo).nonEmpty) {
      return Left("Home server URL must not contain credentials.")
    }
    if (Option(uri.getRawQuery).nonEmpty || Option(uri.getRawFragment).nonEmpty) {
      return Left("Home server URL must not contain a query string or fragment.")
    }

    val host = Option(uri.getHost).getOrElse("")
    val authority = Option(uri.getRawAuthority).getOrElse("")
    if (host.isEmpty || authority.isEmpty) {
      return Left("Home server URL must contain a valid host name.")
    }

    val rawPath = Option(uri.getRawPath).getOrElse("")
    val normalizedPath = rawPath.reverse.dropWhile(_ == '/').reverse
    if (normalizedPath.split("/").exists(segment => segment == ".." || segment == ".")) {
      return Left("Home server URL must not contain relative path segments.")
    }

    Right(NormalizedBase("https://" + authority + normalizedPath, authority))
  }

  private def normalizeRoom(raw: String, serverName: String): Either[String, String] = {
    if (raw.isEmpty) return Left("Room ID is required.")
    if (raw.exists(ch => ch.isWhitespace || Character.isISOControl(ch))) {
      return Left("Room ID must not contain whitespace or control characters.")
    }

    if (raw.startsWith("!")) {
      if (raw.length > 1) Right(raw)
      else Left("Room ID must contain a local part.")
    } else if (raw.startsWith("#")) {
      if (raw.indexOf(':') > 1 && raw.lastIndexOf(':') < raw.length - 1) Right(raw)
      else Left("Room aliases must include a server name, for example #alerts:example.org.")
    } else if (raw.contains(":")) {
      if (raw.indexOf(':') > 0 && raw.lastIndexOf(':') < raw.length - 1) Right("!" + raw)
      else Left("Room ID must include a non-empty local part and server name.")
    } else {
      Right("!" + raw + ":" + serverName)
    }
  }
}
