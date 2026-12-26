package science.misaka4e21.notificationToMatrix.core

import org.junit.Assert._
import org.junit.Test

class NotificationFormatterSpec {
  @Test
  def prefersBigTextOverShortText(): Unit = {
    val result = NotificationFormatter.format(
      Some(" Title "),
      Some("short"),
      Some(" full body ")
    )

    assertEquals(Some("Title" + 10.toChar + "full body"), result)
  }

  @Test
  def fallsBackToShortTextAndSingleValue(): Unit = {
    assertEquals(
      Some("Title" + 10.toChar + "short"),
      NotificationFormatter.format(Some("Title"), Some("short"), None)
    )
    assertEquals(Some("Only title"), NotificationFormatter.format(Some("Only title"), None, None))
    assertEquals(Some("Only text"), NotificationFormatter.format(None, Some("Only text"), None))
  }

  @Test
  def avoidsDuplicateLinesAndEmptyMessages(): Unit = {
    assertEquals(
      Some("Same"),
      NotificationFormatter.format(Some("Same"), Some("Same"), Some("Same"))
    )
    assertEquals(None, NotificationFormatter.format(Some("  "), Some(""), None))
    assertEquals(None, NotificationFormatter.format(None, None, None))
  }
}
