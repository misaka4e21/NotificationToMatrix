package science.misaka4e21.notificationToMatrix

import android.graphics.Bitmap
import science.misaka4e21.notificationToMatrix.core.EncodedImage

import java.io.ByteArrayOutputStream

private[notificationToMatrix] object NotificationImageEncoder {
  private val MaxDimension = 1600
  private val MaxBytes = 5 * 1024 * 1024
  private val InitialQuality = 85
  private val MinimumQuality = 45

  def encode(bitmap: Bitmap): Either[String, EncodedImage] = {
    if (bitmap == null || bitmap.isRecycled) {
      return Left("Notification bitmap is unavailable.")
    }

    val sourceWidth = bitmap.getWidth
    val sourceHeight = bitmap.getHeight
    if (sourceWidth <= 0 || sourceHeight <= 0) {
      return Left("Notification bitmap has invalid dimensions.")
    }

    val scale = math.min(
      1.0,
      MaxDimension.toDouble / math.max(sourceWidth, sourceHeight).toDouble
    )
    val targetWidth = math.max(1, math.round(sourceWidth * scale).toInt)
    val targetHeight = math.max(1, math.round(sourceHeight * scale).toInt)

    var scaled: Bitmap = null
    try {
      scaled =
        if (targetWidth == sourceWidth && targetHeight == sourceHeight) bitmap
        else Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)

      val output = new ByteArrayOutputStream()
      var quality = InitialQuality
      var compressed = scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)
      while (compressed && output.size() > MaxBytes && quality > MinimumQuality) {
        output.reset()
        quality = math.max(MinimumQuality, quality - 10)
        compressed = scaled.compress(Bitmap.CompressFormat.JPEG, quality, output)
      }

      if (!compressed) {
        Left("Could not encode notification image.")
      } else if (output.size() > MaxBytes) {
        Left("Encoded notification image exceeds 5 MB.")
      } else {
        Right(
          EncodedImage(
            output.toByteArray,
            "image/jpeg",
            targetWidth,
            targetHeight
          )
        )
      }
    } catch {
      case _: OutOfMemoryError =>
        Left("Not enough memory to encode notification image.")
      case _: RuntimeException =>
        Left("Could not encode notification image.")
    } finally {
      if (scaled != null && (scaled ne bitmap)) scaled.recycle()
    }
  }
}
