package science.misaka4e21.notificationToMatrix.core

import org.junit.Assert._
import org.junit.Test

class NotificationLedgerSpec {
  private val now = 1000000L

  @Test
  def ignoresDuplicateAndClassifiesChangedContentAsEdit(): Unit = {
    val entries = Vector(record("key", "fingerprint-1", "$event-1", now - 1000L))

    val (duplicateEntries, duplicateDecision) =
      NotificationLedger.planPosting(entries, "key", "fingerprint-1", now)
    assertEquals(IgnoreDuplicate, duplicateDecision)
    assertEquals(
      now,
      duplicateEntries.find(_.ledgerKey == "key").get.updatedAtMillis
    )

    val (editEntries, editDecision) =
      NotificationLedger.planPosting(entries, "key", "fingerprint-2", now)
    assertEquals(EditExisting("$event-1"), editDecision)
    assertEquals(1, editEntries.size)
    assertEquals("$event-1", editEntries.head.eventId)
  }

  @Test
  def recordsPostsAndUpdatesEditedFingerprint(): Unit = {
    val posted = NotificationLedger.recordPosted(
      Vector.empty,
      "key",
      "fingerprint-1",
      "$event-1",
      now
    )
    assertEquals(1, posted.size)
    assertEquals("$event-1", NotificationLedger.find(posted, "key", now).get.eventId)

    val edited = NotificationLedger.recordPosted(
      posted,
      "key",
      "fingerprint-2",
      "$event-1",
      now + 1L
    )
    assertEquals(1, edited.size)
    assertEquals("fingerprint-2", edited.head.fingerprint)
    assertEquals("$event-1", edited.head.eventId)

    assertTrue(NotificationLedger.remove(edited, "key").isEmpty)
  }

  @Test
  def expiresOldEntriesAndEnforcesMaximumSize(): Unit = {
    val ttl = 1000L
    val entries = Vector(
      record("expired", "f", "$expired", now - ttl - 1L),
      record("newest", "f", "$newest", now),
      record("older", "f", "$older", now - 1L)
    )

    val updated = NotificationLedger.recordPosted(
      entries = entries,
      ledgerKey = "current",
      fingerprint = "f",
      eventId = "$current",
      nowMillis = now,
      ttlMillis = ttl,
      maxEntries = 2
    )

    assertEquals(2, updated.size)
    assertTrue(updated.exists(_.eventId == "$current"))
    assertTrue(updated.exists(_.eventId == "$newest"))
    assertFalse(updated.exists(_.eventId == "$expired"))
    assertFalse(updated.exists(_.eventId == "$older"))
  }

  @Test
  def scopesLedgerKeysByConfigurationAndGeneration(): Unit = {
    val first = config("token-a", "!room:matrix.example.org")
    val second = config("token-b", "!room:matrix.example.org")

    val key = LedgerScope.key(first, "notification-key", 1L)
    assertNotEquals(key, LedgerScope.key(second, "notification-key", 1L))
    assertNotEquals(key, LedgerScope.key(first, "notification-key", 2L))
    assertNotEquals(key, LedgerScope.key(first, "other-key", 1L))
  }

  @Test
  def fingerprintsTextAndImageContent(): Unit = {
    val text = NotificationFingerprint.of(TextContent("hello"))
    assertEquals(text, NotificationFingerprint.of(TextContent("hello")))
    assertNotEquals(text, NotificationFingerprint.of(TextContent("hello!")))

    val image = NotificationFingerprint.of(
      ImageContent(Array[Byte](1, 2), "image/jpeg", "a.jpg", 10, 10, Some("caption"))
    )
    val changedImage = NotificationFingerprint.of(
      ImageContent(Array[Byte](1, 3), "image/jpeg", "a.jpg", 10, 10, Some("caption"))
    )
    assertNotEquals(image, changedImage)
  }

  private def record(
      key: String,
      fingerprint: String,
      eventId: String,
      updatedAt: Long
  ): LedgerRecord =
    LedgerRecord(key, fingerprint, eventId, updatedAt)

  private def config(token: String, room: String): MatrixConfig =
    MatrixConfig
      .parse("https://matrix.example.org", token, room)
      .getOrElse(throw new AssertionError("Expected valid configuration"))
}
