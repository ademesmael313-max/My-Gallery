package com.mygallery.core.domain

/** Maximum ML attempts before an item is parked as SKIPPED instead of blocking the queue. */
const val SMART_INDEX_MAX_ATTEMPTS: Int = 4

/** Durable backoff used when a local model passes or image processing fails. */
fun smartIndexRetryDelay(attempts: Int): Long = when (attempts.coerceAtLeast(1)) {
    1 -> 30_000L
    2 -> 300_000L
    else -> 900_000L
}

/**
 * PENDING rows are immediately eligible; INDEXING rows are recovered after process death;
 * FAILED rows become eligible only after their persisted retry time and within the attempt cap.
 * The worker recovery query parks an interrupted row that already exhausted the cap.
 */
fun shouldAttemptSmartIndex(
    status: String,
    attempts: Int,
    nextAttemptAt: Long,
    now: Long,
): Boolean = when (status) {
    "INDEXING" -> attempts < SMART_INDEX_MAX_ATTEMPTS
    "PENDING" -> attempts < SMART_INDEX_MAX_ATTEMPTS
    "FAILED" -> attempts < SMART_INDEX_MAX_ATTEMPTS && nextAttemptAt <= now
    else -> false
}
