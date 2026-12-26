package science.misaka4e21.notificationToMatrix.core

final case class RetryPolicy(
    maxAttempts: Int = 3,
    initialDelayMillis: Long = 500L,
    maxDelayMillis: Long = 4000L
) {
  require(maxAttempts >= 1, "maxAttempts must be at least 1")
  require(initialDelayMillis >= 0L, "initialDelayMillis must be non-negative")
  require(
    maxDelayMillis >= initialDelayMillis,
    "maxDelayMillis must be greater than or equal to initialDelayMillis"
  )

  def shouldRetryStatus(statusCode: Int): Boolean =
    statusCode == 408 ||
      statusCode == 429 ||
      (statusCode >= 500 && statusCode <= 599)

  def delayForRetry(failedAttempt: Int): Long = {
    if (initialDelayMillis == 0L) return 0L
    val exponent = math.max(0, math.min(30, failedAttempt - 1))
    val factor = 1L << exponent
    if (initialDelayMillis > maxDelayMillis / factor) maxDelayMillis
    else math.min(maxDelayMillis, initialDelayMillis * factor)
  }
}

object MatrixTransportErrors {
  def isRetryable(error: String): Boolean =
    error != null && error.startsWith("Network error")
}
