package science.misaka4e21.notificationToMatrix

import android.app.Notification
import android.os.Bundle
import android.service.notification.{NotificationListenerService, StatusBarNotification}
import android.util.Log
import science.misaka4e21.notificationToMatrix.core.{MatrixConfig, NotificationFormatter}

import java.util.concurrent.{
  ArrayBlockingQueue,
  RejectedExecutionException,
  ThreadFactory,
  ThreadPoolExecutor,
  TimeUnit
}

class ForwardService extends NotificationListenerService {
  private val executor = new ThreadPoolExecutor(
    1,
    1,
    0L,
    TimeUnit.MILLISECONDS,
    new ArrayBlockingQueue[Runnable](32),
    new ThreadFactory {
      override def newThread(runnable: Runnable): Thread = {
        val thread = new Thread(runnable, "matrix-forwarder")
        thread.setDaemon(false)
        thread
      }
    }
  )

  private val senderLock = new AnyRef
  private var cachedSender: Option[(MatrixConfig, MatrixSender)] = None

  override def onNotificationPosted(sbn: StatusBarNotification): Unit = {
    if (sbn == null || sbn.getPackageName == getPackageName) return
    if (!ForwardPreferences.isEnabled(this)) return

    val notification = sbn.getNotification
    if (notification == null) return
    if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return

    val extras = notification.extras
    val message = NotificationFormatter.format(
      extra(extras, Notification.EXTRA_TITLE),
      extra(extras, Notification.EXTRA_TEXT),
      extra(extras, Notification.EXTRA_BIG_TEXT)
    )

    message.foreach { text =>
      val expectedGeneration = ForwardPreferences.generation(this)
      try {
        executor.execute(new Runnable {
          override def run(): Unit = forward(text, expectedGeneration)
        })
      } catch {
        case _: RejectedExecutionException =>
          Log.w(ForwardService.Tag, "Notification queue is full; dropping message.")
      }
    }
  }

  override def onListenerConnected(): Unit = {
    Log.i(ForwardService.Tag, "Notification listener connected.")
  }

  override def onListenerDisconnected(): Unit = {
    Log.w(ForwardService.Tag, "Notification listener disconnected.")
  }

  override def onDestroy(): Unit = {
    executor.shutdownNow()
    super.onDestroy()
  }

  private def forward(text: String, expectedGeneration: Long): Unit = {
    if (!ForwardPreferences.isEnabled(this)) return
    if (ForwardPreferences.generation(this) != expectedGeneration) return

    ForwardPreferences.loadConfig(this) match {
      case Left(error) =>
        Log.w(ForwardService.Tag, "Skipping notification: " + error)
      case Right(config) =>
        senderFor(config).sendMsg(text) match {
          case Right(_) =>
            Log.i(ForwardService.Tag, "Notification forwarded.")
          case Left(error) =>
            Log.w(ForwardService.Tag, "Notification forwarding failed: " + error)
        }
    }
  }

  private def senderFor(config: MatrixConfig): MatrixSender =
    senderLock.synchronized {
      cachedSender match {
        case Some((cachedConfig, sender)) if cachedConfig == config =>
          sender
        case _ =>
          val sender = new MatrixSender(config)
          cachedSender = Some((config, sender))
          sender
      }
    }

  private def extra(extras: Bundle, key: String): Option[String] = {
    if (extras == null) None
    else Option(extras.getCharSequence(key)).map(_.toString)
  }
}

private object ForwardService {
  val Tag = "NotificationToMatrix"
}
