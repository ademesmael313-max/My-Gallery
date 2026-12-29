package com.mygallery.core.domain

/**
 * Returns the next story index, wrapping in either direction. A one-item story stays on that item.
 * Keeping this calculation independent of Compose makes tap/swipe navigation deterministic.
 */
fun storyDestination(currentIndex: Int, delta: Int, itemCount: Int): Int {
    require(itemCount > 0) { "A story needs at least one item." }
    require(currentIndex >= 0) { "The current story index cannot be negative." }
    val normalized = currentIndex % itemCount
    val shifted = (normalized.toLong() + delta.toLong()) % itemCount.toLong()
    return (if (shifted < 0L) shifted + itemCount.toLong() else shifted).toInt()
}
