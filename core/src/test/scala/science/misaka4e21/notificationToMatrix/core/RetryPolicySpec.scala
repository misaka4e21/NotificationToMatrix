package science.misaka4e21.notificationToMatrix.core

import org.junit.Assert._
import org.junit.Test

class RetryPolicySpec {
  @Test
  def retriesOnlyTransientStatusCodes(): Unit = {
    val policy = RetryPolicy()

    assertTrue(policy.shouldRetryStatus(408))
    assertTrue(policy.shouldRetryStatus(429))
    assertTrue(policy.shouldRetryStatus(500))
    assertTrue(policy.shouldRetryStatus(503))
    assertTrue(policy.shouldRetryStatus(599))

    assertFalse(policy.shouldRetryStatus(400))
    assertFalse(policy.shouldRetryStatus(401))
    assertFalse(policy.shouldRetryStatus(403))
    assertFalse(policy.shouldRetryStatus(404))
    assertFalse(policy.shouldRetryStatus(413))
  }

  @Test
  def usesExponentialBackoffWithCap(): Unit = {
    val policy = RetryPolicy(
      maxAttempts = 5,
      initialDelayMillis = 500L,
      maxDelayMillis = 1500L
    )

    assertEquals(500L, policy.delayForRetry(1))
    assertEquals(1000L, policy.delayForRetry(2))
    assertEquals(1500L, policy.delayForRetry(3))
    assertEquals(1500L, policy.delayForRetry(10))
  }

  @Test
  def classifiesOnlyNetworkErrorsAsRetryableTransportErrors(): Unit = {
    assertTrue(MatrixTransportErrors.isRetryable("Network error: timeout"))
    assertFalse(MatrixTransportErrors.isRetryable("Refusing to send over HTTP"))
    assertFalse(MatrixTransportErrors.isRetryable(null))
  }
}
