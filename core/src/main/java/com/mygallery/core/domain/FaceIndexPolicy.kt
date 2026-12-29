package com.mygallery.core.domain

const val FACE_INDEX_MAX_ATTEMPTS = 4

/** Bounded exponential backoff; face indexing never requires a network connection. */
fun faceIndexRetryDelay(attempts: Int): Long {
    require(attempts >= 0)
    val exponent = attempts.coerceAtMost(6)
    return (30_000L shl exponent).coerceAtMost(15 * 60_000L)
}
