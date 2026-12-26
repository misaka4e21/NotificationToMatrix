package science.misaka4e21.notificationToMatrix

import android.app.NotificationManager
import android.content.{ComponentName, Context, Intent, ServiceConnection}
import android.os.{Bundle, IBinder}
import android.util.Log
import android.view.View
import android.view.View.OnClickListener
import android.widget.Button
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceFragmentCompat



private object SettingsActivity {
  class SettingsFragment extends PreferenceFragmentCompat {
    override def onCreatePreferences(savedInstanceState: Bundle, rootKey: String): Unit = {
      setPreferencesFromResource(R.xml.root_preferences, rootKey)
    }
  }
}

class SettingsActivity extends AppCompatActivity {
  private val connection = new ServiceConnection {
    override def onServiceConnected(componentName: ComponentName, iBinder: IBinder): Unit = ()

    override def onServiceDisconnected(componentName: ComponentName): Unit = {
      isRunning = false
      val button = findViewById(R.id.btnStart).asInstanceOf[Button]
      button.setText("Start")
    }
  }
  private var isRunning = false
  // Register the permissions callback, which handles the user's response to the
  // system permissions dialog. Save the return value, an instance of
  // ActivityResultLauncher, as an instance variable.
  private val requestPermissionLauncher = registerForActivityResult(new RequestPermission().asInstanceOf[ActivityResultContract[String, Boolean]],
    (isGranted: Boolean) => {
    ()
  })

  override protected def onCreate(savedInstanceState: Bundle): Unit = {
    super.onCreate(savedInstanceState)
    setContentView(R.layout.settings_activity)
    if (savedInstanceState == null) getSupportFragmentManager.beginTransaction.replace(R.id.settings, new SettingsActivity.SettingsFragment).commit
    val actionBar = getSupportActionBar
    if (actionBar != null) actionBar.setDisplayHomeAsUpEnabled(true)

    val button = findViewById(R.id.btnStart).asInstanceOf[Button]
    button.setOnClickListener(new OnClickListener {
      override def onClick(view: View): Unit = {
        val appContext = getApplicationContext
        val intent = new Intent(appContext, classOf[ForwardService])
        if (!isRunning) {
          intent.setAction("START")
          val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE).asInstanceOf[NotificationManager]
          if (!notificationManager.isNotificationListenerAccessGranted(new ComponentName(
            appContext, classOf[ForwardService]
          ))) {
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            requestPermissionLauncher.launch(android.Manifest.permission.INTERNET)
            requestPermissionLauncher.launch(android.Manifest.permission.ACCESS_NETWORK_STATE)
            requestPermissionLauncher.launch(android.Manifest.permission.FOREGROUND_SERVICE)
            requestPermissionLauncher.launch(android.Manifest.permission.FOREGROUND_SERVICE_REMOTE_MESSAGING)
            requestPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            requestPermissionLauncher.launch(android.Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE)
          }
          appContext.startService(intent)
          button.setText("Stop")
          isRunning = true
        } else {
          intent.setAction("STOP")
          appContext.stopService(intent)
          button.setText("Start")
          isRunning = false
        }
      }
    })
  }

  override protected def onNewIntent(intent: Intent): Unit = {
    val action = intent.getAction
    if (action != null && action.equals("STOP")) {
      val button = findViewById(R.id.btnStart).asInstanceOf[Button]
      isRunning = false
      button.setText("Start")
    }
  }
}