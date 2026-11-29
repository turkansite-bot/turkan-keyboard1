package com.turkanyazi.keyboard

/**
 * Clipboard texts for the keyboard's clipboard panel. Recent copies are kept in memory only and
 * cleared when the keyboard service stops. Pinned texts are the exception: the person chose to keep
 * them, so the service saves them on the device (see KeyboardService) and reloads them.
 */
object ClipboardHistory {
    private const val MAX = 25
    private val items = ArrayList<String>()
    private val pinned = LinkedHashSet<String>()

    @Volatile
    var lastAddedAt: Long = 0L
        private set

    @Synchronized
    fun add(text: String, now: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        items.remove(text)
        items.add(0, text)
        trim()
        lastAddedAt = now
    }

    private fun trim() {
        while (items.size > MAX) {
            var index = items.size - 1
            while (index >= 0 && items[index] in pinned) index--
            if (index < 0) break
            items.removeAt(index)
        }
    }

    /** Pinned texts first, then the rest, newest first. */
    @Synchronized
    fun all(): List<String> = items.filter { it in pinned } + items.filter { it !in pinned }

    @Synchronized
    fun isPinned(text: String): Boolean = text in pinned

    @Synchronized
    fun togglePin(text: String) {
        if (!pinned.remove(text)) pinned.add(text)
    }

    @Synchronized
    fun pinnedList(): List<String> = ArrayList(pinned)

    /** Restores pins saved on the device. */
    @Synchronized
    fun setPinned(list: List<String>) {
        pinned.clear()
        for (t in list) {
            if (t.isBlank()) continue
            pinned.add(t)
            if (t !in items) items.add(t)
        }
    }

    @Synchronized
    fun remove(text: String) {
        items.remove(text)
        pinned.remove(text)
    }

    @Synchronized
    fun clearUnpinned() {
        items.removeAll { it !in pinned }
    }

    /** Forgets everything in memory, pins included (pins saved on the device are not touched). */
    @Synchronized
    fun clear() {
        items.clear()
        pinned.clear()
        lastAddedAt = 0L
    }

    /** The newest clip if it was copied less than [maxAgeMs] ago. */
    @Synchronized
    fun recent(maxAgeMs: Long, now: Long = System.currentTimeMillis()): String? =
        if (items.isNotEmpty() && lastAddedAt != 0L && now - lastAddedAt <= maxAgeMs) items[0] else null
}
