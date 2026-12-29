package com.mygallery.core.tdlib

data class FloodWait(val seconds: Long)

/** Parses only Telegram's explicit FLOOD_WAIT response; other errors are not retried. */
object FloodWaitPolicy {
    private val floodWait = Regex("(?:^|\\s)FLOOD_WAIT_(\\d+)(?:\\s|$)")

    fun from(errorCode: Int, message: String): FloodWait? {
        if (errorCode != 429) return null
        val match = floodWait.find(message) ?: return null
        val seconds = match.groupValues[1].toLongOrNull() ?: return null
        return FloodWait(seconds.coerceAtLeast(0L))
    }

    fun delayMillis(wait: FloodWait): Long =
        if (wait.seconds > Long.MAX_VALUE / 1_000L) Long.MAX_VALUE else wait.seconds * 1_000L
}
