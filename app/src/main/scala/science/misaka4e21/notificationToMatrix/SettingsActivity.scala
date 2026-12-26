package science.misaka4e21.notificationToMatrix

import android.content.{ActivityNotFoundException, Intent}
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.{Button, TextView, Toast}
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.preference.PreferenceFragmentCompat

private object SettingsActivity {
  val PendingEnableKey = "pending_enable_after_settings"

  class SettingsFragment extends PreferenceFragmentCompat {
    override def onCreatePreferences(savedInstanceState: Bundle, rootKey: String): Unit = {
      setPreferencesFromResource(R.xml.root_preferences, rootKey)
    }
  }
}

class SettingsActivity extends AppCompatActivity {
  private var startButton: Button = _
  private var statusView: TextView = _
  private var pendingEnableAfterSettings = false

  override protected def onCreate(savedInstanceState: Bundle): Unit = {
    super.onCreate(savedInstanceState)
    if (savedInstanceState != null) {
      pendingEnableAfterSettings =
        savedInstanceState.getBoolean(SettingsActivity.PendingEnableKey, false)
    }
    setContentView(R.layout.settings_activity)

    startButton = findViewById(R.id.btnStart).asInstanceOf[Button]
    statusView = findViewById(R.id.statusText).asInstanceOf[TextView]

    if (savedInstanceState == null) {
      getSupportFragmentManager
        .beginTransaction()
        .replace(R.id.settings, new SettingsActivity.SettingsFragment)
        .commit()
    }

    startButton.setOnClickListener(new View.OnClickListener {
      override def onClick(view: View): Unit = {
        if (ForwardPreferences.isEnabled(SettingsActivity.this)) stopForwarding()
        else startForwarding()
      }
    })
  }

  override protected def onSaveInstanceState(outState: Bundle): Unit = {
    outState.putBoolean(SettingsActivity.PendingEnableKey, pendingEnableAfterSettings)
    super.onSaveInstanceState(outState)
  }

  override protected def onResume(): Unit = {
    super.onResume()
    if (pendingEnableAfterSettings) {
      pendingEnableAfterSettings = false
      if (hasNotificationAccess) {
        ForwardPreferences.setEnabled(this, true)
        Toast.makeText(this, R.string.forwarding_started, Toast.LENGTH_SHORT).show()
      }
    }
    refreshUi()
  }

  private def startForwarding(): Unit = {
    ForwardPreferences.loadConfig(this) match {
      case Left(error) =>
        val message = getString(R.string.configuration_error).format(error)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
      case Right(_) if !hasNotificationAccess =>
        pendingEnableAfterSettings = true
        Toast.makeText(this, R.string.notification_access_required, Toast.LENGTH_LONG).show()
        openNotificationAccessSettings()
      case Right(_) =>
        ForwardPreferences.setEnabled(this, true)
        Toast.makeText(this, R.string.forwarding_started, Toast.LENGTH_SHORT).show()
        refreshUi()
    }
  }

  private def stopForwarding(): Unit = {
    ForwardPreferences.setEnabled(this, false)
    Toast.makeText(this, R.string.forwarding_stopped, Toast.LENGTH_SHORT).show()
    refreshUi()
  }

  private def refreshUi(): Unit = {
    val enabled = ForwardPreferences.isEnabled(this)
    startButton.setText(
      if (enabled) R.string.stop_forwarding else R.string.start_forwarding
    )

    val access = getString(
      if (hasNotificationAccess) R.string.access_granted else R.string.access_missing
    )
    val forwarding = getString(
      if (enabled) R.string.forwarding_enabled else R.string.forwarding_disabled
    )
    statusView.setText(getString(R.string.status_format).format(access, forwarding))
  }

  private def hasNotificationAccess: Boolean =
    NotificationManagerCompat
      .getEnabledListenerPackages(this)
      .contains(getPackageName)

  private def openNotificationAccessSettings(): Unit = {
    try {
      startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    } catch {
      case _: ActivityNotFoundException =>
        pendingEnableAfterSettings = false
        Toast
          .makeText(this, R.string.notification_access_unavailable, Toast.LENGTH_LONG)
          .show()
    }
  }
}
