package science.misaka4e21.notificationToMatrix

import android.app.Notification
import android.graphics.Bitmap
import android.os.{Build, Bundle, Handler, Looper}
import android.service.notification.{NotificationListenerService, StatusBarNotification}
import android.util.Log
import science.misaka4e21.notificationToMatrix.core.{
  EditExisting,
  IgnoreDuplicate,
  ImageContent,
  LedgerRecord,
  LedgerScope,
  MatrixConfig,
  NotificationFingerprint,
  NotificationFormatter,
  NotificationLedger,
  OutgoingContent,
  SendNew,
  TextContent
}

import java.util.concurrent.{
  ArrayBlockingQueue,
  RejectedExecutionException,
  Semaphore,
  ThreadFactory,
  ThreadPoolExecutor,
  TimeUnit
}
import scala.annotation.nowarn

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

  private val imageSlots = new Semaphore(4)
  private val removalHandler = new Handler(Looper.getMainLooper())
  private val senderLock = new AnyRef
  private var cachedSender: Option[(MatrixConfig, MatrixSender)] = None
  private val ledgerLock = new AnyRef

  override def onNotificationPosted(sbn: StatusBarNotification): Unit = {
    if (sbn == null || sbn.getPackageName == getPackageName) return
    if (!ForwardPreferences.isEnabled(this)) return

    val notification = sbn.getNotification
    if (notification == null) return
    if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return

    val extras = notification.extras
    val text = NotificationFormatter
      .format(
        extra(extras, Notification.EXTRA_TITLE),
        extra(extras, Notification.EXTRA_TEXT),
        extra(extras, Notification.EXTRA_BIG_TEXT)
      )
      .getOrElse("")
    val picture = bitmap(extras, Notification.EXTRA_PICTURE)

    var imageSlotAcquired = false
    val retainedPicture = picture match {
      case Some(value) if imageSlots.tryAcquire() =>
        imageSlotAcquired = true
        Some(value)
      case Some(_) =>
        Log.w(ForwardService.Tag, "Image queue is full; forwarding text only.")
        None
      case None =>
        None
    }

    if (text.trim.isEmpty && retainedPicture.isEmpty) return

    val notificationKey = Option(sbn.getKey).getOrElse("")
    if (notificationKey.isEmpty) {
      if (imageSlotAcquired) imageSlots.release()
      return
    }

    val expectedGeneration = ForwardPreferences.generation(this)
    try {
      executor.execute(new Runnable {
        override def run(): Unit = {
          try processPosted(
            notificationKey,
            text,
            retainedPicture,
            expectedGeneration
          )
          finally {
            if (imageSlotAcquired) imageSlots.release()
          }
        }
      })
    } catch {
      case _: RejectedExecutionException =>
        if (imageSlotAcquired) imageSlots.release()
        Log.w(ForwardService.Tag, "Notification queue is full; dropping message.")
    }
  }

  override def onNotificationRemoved(
      sbn: StatusBarNotification,
      rankingMap: NotificationListenerService.RankingMap,
      reason: Int
  ): Unit = {
    if (sbn == null || sbn.getPackageName == getPackageName) return
    if (!ForwardPreferences.isEnabled(this)) return

    val notificationKey = Option(sbn.getKey).getOrElse("")
    if (notificationKey.isEmpty) return

    val expectedGeneration = ForwardPreferences.generation(this)
    val redactRequested = isAppCancellation(reason)
    removalHandler.postDelayed(
      new Runnable {
        override def run(): Unit =
          enqueueRemoval(notificationKey, expectedGeneration, redactRequested)
      },
      ForwardService.RemovalGraceMillis
    )
  }

  override def onListenerConnected(): Unit = {
    Log.i(ForwardService.Tag, "Notification listener connected.")
  }

  override def onListenerDisconnected(): Unit = {
    Log.w(ForwardService.Tag, "Notification listener disconnected.")
  }

  override def onDestroy(): Unit = {
    removalHandler.removeCallbacksAndMessages(null)
    executor.shutdownNow()
    super.onDestroy()
  }

  private def processPosted(
      notificationKey: String,
      text: String,
      picture: Option[Bitmap],
      expectedGeneration: Long
  ): Unit = {
    if (!isCurrent(expectedGeneration)) return

    val config = ForwardPreferences.loadConfig(this) match {
      case Left(error) =>
        Log.w(ForwardService.Tag, "Skipping notification: " + error)
        return
      case Right(value) =>
        value
    }
    val content = buildContent(text, picture)
    if (content.isEmpty) return

    val outgoing = content.get
    val ledgerKey = LedgerScope.key(config, notificationKey, expectedGeneration)
    val now = System.currentTimeMillis()
    val decision = withLedger(now) { entries =>
      val (updated, planned) = NotificationLedger.planPosting(
        entries = entries,
        ledgerKey = ledgerKey,
        fingerprint = NotificationFingerprint.of(outgoing),
        nowMillis = now
      )
      (updated, planned)
    }

    decision match {
      case IgnoreDuplicate =>
        Log.d(ForwardService.Tag, "Duplicate notification skipped.")
      case EditExisting(eventId) =>
        senderFor(config).edit(eventId, outgoing) match {
          case Right(actualContent) =>
            val postedAt = System.currentTimeMillis()
            val fingerprint = NotificationFingerprint.of(actualContent)
            withLedger(postedAt) { entries =>
              (
                NotificationLedger.recordPosted(
                  entries,
                  ledgerKey,
                  fingerprint,
                  eventId,
                  postedAt
                ),
                ()
              )
            }
            Log.i(ForwardService.Tag, "Notification edit forwarded.")
          case Left(error) =>
            Log.w(ForwardService.Tag, "Notification edit failed: " + error)
        }
      case SendNew =>
        senderFor(config).send(outgoing) match {
          case Right(sent) =>
            val postedAt = System.currentTimeMillis()
            val fingerprint = NotificationFingerprint.of(sent.actualContent)
            withLedger(postedAt) { entries =>
              (
                NotificationLedger.recordPosted(
                  entries,
                  ledgerKey,
                  fingerprint,
                  sent.eventId,
                  postedAt
                ),
                ()
              )
            }
            Log.i(ForwardService.Tag, "Notification forwarded.")
          case Left(error) =>
            Log.w(ForwardService.Tag, "Notification forwarding failed: " + error)
        }
    }
  }

  private def processRemoved(
      notificationKey: String,
      expectedGeneration: Long,
      redactRequested: Boolean
  ): Unit = {
    if (!isCurrent(expectedGeneration)) return
    if (isNotificationActive(notificationKey)) {
      Log.d(ForwardService.Tag, "Notification is still active; removal ignored.")
      return
    }

    val config = ForwardPreferences.loadConfig(this) match {
      case Left(error) =>
        Log.w(ForwardService.Tag, "Skipping redaction: " + error)
        return
      case Right(value) =>
        value
    }
    val ledgerKey = LedgerScope.key(config, notificationKey, expectedGeneration)
    val now = System.currentTimeMillis()
    val record = withLedger(now) { entries =>
      (entries, NotificationLedger.find(entries, ledgerKey, now))
    }

    record match {
      case None =>
        Log.d(ForwardService.Tag, "Removed notification has no forwarded event.")
      case Some(_)
          if !redactRequested || !ForwardPreferences.isAutoRedactEnabled(this) =>
        val removedAt = System.currentTimeMillis()
        withLedger(removedAt) { entries =>
          (NotificationLedger.remove(entries, ledgerKey), ())
        }
        Log.d(ForwardService.Tag, "Removed notification mapping cleared.")
      case Some(value) =>
        senderFor(config).redact(value.eventId) match {
          case Right(_) =>
            val removedAt = System.currentTimeMillis()
            withLedger(removedAt) { entries =>
              (NotificationLedger.remove(entries, ledgerKey), ())
            }
            Log.i(ForwardService.Tag, "Notification redaction sent.")
          case Left(error) =>
            Log.w(ForwardService.Tag, "Notification redaction failed: " + error)
        }
    }
  }

  private def buildContent(
      text: String,
      picture: Option[Bitmap]
  ): Option[OutgoingContent] = {
    val cleanText = Option(text).map(_.trim).filter(_.nonEmpty)
    picture match {
      case Some(value) =>
        NotificationImageEncoder.encode(value) match {
          case Right(encoded) =>
            Some(
              ImageContent(
                bytes = encoded.bytes,
                mimeType = encoded.mimeType,
                filename = "notification.jpg",
                width = encoded.width,
                height = encoded.height,
                caption = cleanText
              )
            )
          case Left(error) =>
            Log.w(ForwardService.Tag, "Notification image ignored: " + error)
            cleanText.map(value => TextContent(value))
        }
      case None =>
        cleanText.map(value => TextContent(value))
    }
  }

  private def withLedger[A](
      nowMillis: Long
  )(operation: Vector[LedgerRecord] => (Vector[LedgerRecord], A)): A =
    ledgerLock.synchronized {
      val entries = NotificationLedger.prune(
        ForwardPreferences.loadLedgerEntries(this),
        nowMillis
      )
      val (updated, result) = operation(entries)
      ForwardPreferences.saveLedgerEntries(
        this,
        NotificationLedger.prune(updated, nowMillis)
      )
      result
    }

  private def isCurrent(expectedGeneration: Long): Boolean =
    ForwardPreferences.isEnabled(this) &&
      ForwardPreferences.generation(this) == expectedGeneration

  private def isAppCancellation(reason: Int): Boolean =
    reason == NotificationListenerService.REASON_APP_CANCEL ||
      reason == NotificationListenerService.REASON_APP_CANCEL_ALL

  private def enqueueRemoval(
      notificationKey: String,
      expectedGeneration: Long,
      redactRequested: Boolean
  ): Unit = {
    if (!isCurrent(expectedGeneration)) return
    if (isNotificationActive(notificationKey)) {
      Log.d(ForwardService.Tag, "Notification was replaced; redaction cancelled.")
      return
    }
    try {
      executor.execute(new Runnable {
        override def run(): Unit =
          processRemoved(
            notificationKey,
            expectedGeneration,
            redactRequested
          )
      })
    } catch {
      case _: RejectedExecutionException =>
        Log.w(ForwardService.Tag, "Removal queue is full; ledger update skipped.")
    }
  }

  private def isNotificationActive(notificationKey: String): Boolean = {
    try {
      val active = getActiveNotifications
      active != null && active.exists(sbn => sbn != null && sbn.getKey == notificationKey)
    } catch {
      case _: RuntimeException =>
        false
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

  private def bitmap(extras: Bundle, key: String): Option[Bitmap] = {
    if (extras == null) None
    else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      Option(extras.getParcelable(key, classOf[Bitmap]))
    }
    else {
      legacyBitmap(extras, key)
    }
  }

  @nowarn("cat=deprecation")
  private def legacyBitmap(extras: Bundle, key: String): Option[Bitmap] =
    extras.get(key) match {
      case value: Bitmap => Some(value)
      case _             => None
    }
}

private object ForwardService {
  val Tag = "NotificationToMatrix"
  val RemovalGraceMillis = 500L
}
