package science.misaka4e21.notificationToMatrix

import android.content.Context
import androidx.preference.PreferenceManager
import science.misaka4e21.notificationToMatrix.core.MatrixConfig

private[notificationToMatrix] object ForwardPreferences {
  private val KeyEnabled = "forwarding_enabled"
  private val KeyGeneration = "forwarding_generation"
  private val KeyHostname = "hostname"
  private val KeyAccessToken = "access_token"
  private val KeyRoom = "room"

  def isEnabled(context: Context): Boolean =
    preferences(context).getBoolean(KeyEnabled, false)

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

  private def preferences(context: Context) =
    PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext)
}
