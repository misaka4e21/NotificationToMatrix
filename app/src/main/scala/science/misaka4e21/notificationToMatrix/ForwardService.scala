package science.misaka4e21.notificationToMatrix

import android.app.{Notification, NotificationChannel, NotificationManager, Service}
import android.content.{ComponentName, Intent}
import android.content.pm.ServiceInfo
import android.os.{Binder, Build, Bundle, IBinder}
import android.service.notification.{NotificationListenerService, StatusBarNotification}
import android.util.Log
import androidx.core.app.{NotificationCompat, ServiceCompat}
import androidx.preference.PreferenceManager

class ForwardService extends NotificationListenerService {
  private def sendMsg(text: String): Unit = {
    Log.d("matrix", text)
    val preferences = PreferenceManager.getDefaultSharedPreferences(getApplicationContext)
    val accessToken = preferences.getString("access_token", "")
    val hostname = preferences.getString("hostname", "")
    val roomid = preferences.getString("room", "")
    new MatrixSender(accessToken, hostname, roomid).sendMsg(text)
  }
  override def onNotificationPosted(sbn: StatusBarNotification): Unit = {
    Log.d("matrix", "sb")
    if (!"science.misaka4e21.notificationToMatrix".equals(sbn.getPackageName)) {
      val title = sbn.getNotification.extras.getString(Notification.EXTRA_TITLE)
      val text = sbn.getNotification.extras.getString(Notification.EXTRA_TEXT)
      sendMsg("%s\n%s".format(title, text))
    }
  }

  override def onNotificationRemoved(sbn: StatusBarNotification): Unit = {
    Log.d("matrix", sbn.toString)
    if ("science.misaka4e21.notificationToMatrix".equals(sbn.getPackageName)) {
      val intent = new Intent(getApplicationContext, classOf[ForwardService])
      intent.setAction("STOP")
      startService(intent)
    }
  }
}