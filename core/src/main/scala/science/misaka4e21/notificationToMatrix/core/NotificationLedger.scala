package science.misaka4e21.notificationToMatrix.core

final case class LedgerRecord(
    ledgerKey: String,
    fingerprint: String,
    eventId: String,
    updatedAtMillis: Long
)

sealed trait LedgerDecision

case object IgnoreDuplicate extends LedgerDecision

case object SendNew extends LedgerDecision

final case class EditExisting(originalEventId: String) extends LedgerDecision

object NotificationLedger {
  val DefaultTtlMillis: Long = 24L * 60L * 60L * 1000L
  val DefaultMaxEntries: Int = 512

  def prune(
      entries: Vector[LedgerRecord],
      nowMillis: Long,
      ttlMillis: Long = DefaultTtlMillis,
      maxEntries: Int = DefaultMaxEntries
  ): Vector[LedgerRecord] = {
    val limit = math.max(0, maxEntries)
    entries
      .filter(record => isFresh(record, nowMillis, ttlMillis))
      .sortBy(record => -record.updatedAtMillis)
      .take(limit)
      .toVector
  }

  def find(
      entries: Vector[LedgerRecord],
      ledgerKey: String,
      nowMillis: Long,
      ttlMillis: Long = DefaultTtlMillis
  ): Option[LedgerRecord] =
    entries.find(record =>
      record.ledgerKey == ledgerKey && isFresh(record, nowMillis, ttlMillis)
    )

  def planPosting(
      entries: Vector[LedgerRecord],
      ledgerKey: String,
      fingerprint: String,
      nowMillis: Long,
      ttlMillis: Long = DefaultTtlMillis,
      maxEntries: Int = DefaultMaxEntries
  ): (Vector[LedgerRecord], LedgerDecision) = {
    val existing = find(entries, ledgerKey, nowMillis, ttlMillis)
    val withoutCurrent = prune(
      entries.filterNot(_.ledgerKey == ledgerKey),
      nowMillis,
      ttlMillis,
      math.max(0, maxEntries - 1)
    )

    existing match {
      case Some(record) if record.fingerprint == fingerprint =>
        (withoutCurrent :+ record.copy(updatedAtMillis = nowMillis), IgnoreDuplicate)
      case Some(record) =>
        (withoutCurrent :+ record, EditExisting(record.eventId))
      case None =>
        (withoutCurrent, SendNew)
    }
  }

  def recordPosted(
      entries: Vector[LedgerRecord],
      ledgerKey: String,
      fingerprint: String,
      eventId: String,
      nowMillis: Long,
      ttlMillis: Long = DefaultTtlMillis,
      maxEntries: Int = DefaultMaxEntries
  ): Vector[LedgerRecord] = {
    val withoutCurrent = prune(
      entries.filterNot(_.ledgerKey == ledgerKey),
      nowMillis,
      ttlMillis,
      math.max(0, maxEntries - 1)
    )
    withoutCurrent :+ LedgerRecord(ledgerKey, fingerprint, eventId, nowMillis)
  }

  def remove(
      entries: Vector[LedgerRecord],
      ledgerKey: String
  ): Vector[LedgerRecord] =
    entries.filterNot(_.ledgerKey == ledgerKey)

  private def isFresh(
      record: LedgerRecord,
      nowMillis: Long,
      ttlMillis: Long
  ): Boolean =
    record.updatedAtMillis <= nowMillis &&
      nowMillis - record.updatedAtMillis <= ttlMillis
}
