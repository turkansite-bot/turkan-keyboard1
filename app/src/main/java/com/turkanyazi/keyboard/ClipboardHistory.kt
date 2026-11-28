package com.turkanyazi.keyboard

/**
 * Recent clipboard texts for the keyboard's clipboard panel. Kept in memory only (never written
 * to disk) and cleared when the keyboard service stops.
 */
object ClipboardHistory {
    private const val MAX = 25
    private val items = ArrayList<String>()

    @Volatile
    var lastAddedAt: Long = 0L
        private set

    @Synchronized
    fun add(text: String, now: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        items.remove(text)
        items.add(0, text)
        while (items.size > MAX) items.removeAt(items.size - 1)
        lastAddedAt = now
    }

    @Synchronized
    fun all(): List<String> = ArrayList(items)

    @Synchronized
    fun remove(text: String) {
        items.remove(text)
    }

    @Synchronized
    fun clear() {
        items.clear()
        lastAddedAt = 0L
    }

    /** The newest clip if it was copied less than [maxAgeMs] ago. */
    @Synchronized
    fun recent(maxAgeMs: Long, now: Long = System.currentTimeMillis()): String? =
        if (items.isNotEmpty() && now - lastAddedAt <= maxAgeMs) items[0] else null
}
