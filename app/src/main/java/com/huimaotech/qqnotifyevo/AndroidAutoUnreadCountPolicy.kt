package com.huimaotech.qqnotifyevo

object AndroidAutoUnreadCountPolicy {
    fun count(lastCounter: Int, messageCount: Int): Int =
        (if (lastCounter > 0) lastCounter else messageCount).coerceAtLeast(1)
}
