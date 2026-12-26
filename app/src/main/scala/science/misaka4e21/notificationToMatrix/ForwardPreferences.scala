package science.misaka4e21.notificationToMatrix

import android.content.Context
import androidx.preference.PreferenceManager
import science.misaka4e21.notificationToMatrix.core.{JsonSupport, LedgerRecord, MatrixConfig}

import scala.jdk.CollectionConverters._

private[notificationToMatrix] object ForwardPreferences {
  private val KeyEnabled = "forwarding_enabled"
  private val KeyGeneration = "forwarding_generation"
  private val KeyHostname = "hostname"
  private val KeyAccessToken = "access_token"
  private val KeyRoom = "room"
  private val KeyAutoRedact = "auto_redact"
  private val LedgerPrefix = "ledger_v1_"

  def isEnabled(context: Context): Boolean =
    preferences(context).getBoolean(KeyEnabled, false)

  def isAutoRedactEnabled(context: Context): Boolean =
    preferences(context).getBoolean(KeyAutoRedact, true)

  def generation(context: Context): Long =
    preferences(context).getLong(KeyGeneration, 0L)

  def setEnabled(context: Context, enabled: Boolean): Unit = {
    val prefs = preferences(context)
    val editor = prefs.edit().putBoolean(KeyEnabled, enabled)
    if (enabled) {
      editor.putLong(KeyGeneration, prefs.getLong(KeyGeneration, 0L) + 1L)
    }
    editor.apply()
  }

  def loadConfig(context: Context): Either[String, MatrixConfig] = {
    val prefs = preferences(context)
    MatrixConfig.parse(
      prefs.getString(KeyHostname, ""),
      prefs.getString(KeyAccessToken, ""),
      prefs.getString(KeyRoom, "")
    )
  }

  def loadLedgerEntries(context: Context): Vector[LedgerRecord] = {
    val prefs = preferences(context)
    prefs.getAll.asScala.iterator.flatMap { case (key, value) =>
      if (
        key != null &&
        key.startsWith(LedgerPrefix) &&
        value.isInstanceOf[String]
      ) {
        decodeLedgerRecord(
          key.substring(LedgerPrefix.length),
          value.asInstanceOf[String]
        )
      } else {
        None
      }
    }.toVector
  }

  def saveLedgerEntries(context: Context, entries: Vector[LedgerRecord]): Unit = {
    val prefs = preferences(context)
    val editor = prefs.edit()
    prefs.getAll.asScala.keys.foreach { key =>
      if (key != null && key.startsWith(LedgerPrefix)) editor.remove(key)
    }
    entries.foreach { entry =>
      editor.putString(LedgerPrefix + entry.ledgerKey, encodeLedgerRecord(entry))
    }
    editor.apply()
  }

  private def encodeLedgerRecord(record: LedgerRecord): String =
    "{" +
      JsonSupport.quote("fingerprint") + ":" + JsonSupport.quote(record.fingerprint) + "," +
      JsonSupport.quote("event_id") + ":" + JsonSupport.quote(record.eventId) + "," +
      JsonSupport.quote("updated_at") + ":" +
      JsonSupport.quote(record.updatedAtMillis.toString) +
      "}"

  private def decodeLedgerRecord(
      ledgerKey: String,
      raw: String
  ): Option[LedgerRecord] = {
    for {
      fingerprint <- JsonSupport.stringField(raw, "fingerprint").filter(_.nonEmpty)
      eventId <- JsonSupport.stringField(raw, "event_id").filter(_.nonEmpty)
      updatedAt <- JsonSupport
        .stringField(raw, "updated_at")
        .flatMap(_.toLongOption)
    } yield LedgerRecord(ledgerKey, fingerprint, eventId, updatedAt)
  }

  private def preferences(context: Context) =
    PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext)
}
