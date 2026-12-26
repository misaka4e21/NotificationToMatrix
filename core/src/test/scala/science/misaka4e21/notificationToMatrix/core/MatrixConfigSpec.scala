package science.misaka4e21.notificationToMatrix.core

import org.junit.Assert._
import org.junit.Test

class MatrixConfigSpec {
  @Test
  def normalizesHomeServerAndLocalRoomPart(): Unit = {
    val config = MatrixConfig
      .parse("matrix.example.org/", "  token-123  ", " Ro0M ")
      .getOrElse(throw new AssertionError("Expected valid configuration"))

    assertEquals("https://matrix.example.org", config.baseUrl)
    assertEquals("token-123", config.accessToken)
    assertEquals("!Ro0M:matrix.example.org", config.room)
  }

  @Test
  def preservesFullRoomIdsAndAliases(): Unit = {
    val fullId = MatrixConfig
      .parse("https://matrix.example.org", "token", "!AbCdEf:example.org")
      .getOrElse(throw new AssertionError("Expected valid room ID"))
    val alias = MatrixConfig
      .parse("https://matrix.example.org", "token", "#alerts:example.org")
      .getOrElse(throw new AssertionError("Expected valid room alias"))
    val qualifiedLocalPart = MatrixConfig
      .parse("https://matrix.example.org", "token", "alerts:example.org")
      .getOrElse(throw new AssertionError("Expected valid qualified room ID"))

    assertEquals("!AbCdEf:example.org", fullId.room)
    assertEquals("#alerts:example.org", alias.room)
    assertEquals("!alerts:example.org", qualifiedLocalPart.room)
  }

  @Test
  def keepsHomeServerPathPrefixAndPortForLocalRoomParts(): Unit = {
    val config = MatrixConfig
      .parse("https://matrix.example.org:8443/subpath/", "token", "general")
      .getOrElse(throw new AssertionError("Expected valid configuration"))

    assertEquals("https://matrix.example.org:8443/subpath", config.baseUrl)
    assertEquals("!general:matrix.example.org:8443", config.room)
  }

  @Test
  def rejectsUnsafeOrIncompleteConfiguration(): Unit = {
    assertLeftContains(MatrixConfig.parse("", "token", "room"), "Home server")
    assertLeftContains(MatrixConfig.parse("http://matrix.example.org", "token", "room"), "https")
    assertLeftContains(MatrixConfig.parse("https://user:pass@matrix.example.org", "token", "room"), "credentials")
    assertLeftContains(MatrixConfig.parse("https://matrix.example.org/path?x=1", "token", "room"), "query")
    assertLeftContains(MatrixConfig.parse("https://matrix.example.org", "", "room"), "Access token")
    assertLeftContains(MatrixConfig.parse("https://matrix.example.org", "token", " "), "Room ID")
    assertLeftContains(MatrixConfig.parse("https://matrix.example.org", "token", "!"), "local part")
    assertLeftContains(MatrixConfig.parse("https://matrix.example.org", "token", "room name"), "whitespace")
    assertLeftContains(MatrixConfig.parse("https://matrix.example.org", "token", "#alerts"), "server name")
  }

  private def assertLeftContains(
      result: Either[String, MatrixConfig],
      expectedFragment: String
  ): Unit = {
    result match {
      case Left(message) =>
        assertTrue(
          "Expected error containing [" + expectedFragment + "], got [" + message + "]",
          message.contains(expectedFragment)
        )
      case Right(value) =>
        fail("Expected configuration error, got " + value)
    }
  }
}
