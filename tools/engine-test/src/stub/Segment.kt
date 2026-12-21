package com.dedseec.ddm.data

/** Same as in data/Task.kt. */
data class Segment(val start: Long, val end: Long, val pos: Long) {
    val done: Boolean get() = pos > end
    val remaining: Long get() = (end - pos + 1).coerceAtLeast(0)
}
