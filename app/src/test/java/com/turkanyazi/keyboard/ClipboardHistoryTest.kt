package com.turkanyazi.keyboard

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipboardHistoryTest {
    @After fun reset() = ClipboardHistory.clear()

    @Test fun newestFirstAndNoDuplicates() {
        ClipboardHistory.add("a", 1)
        ClipboardHistory.add("b", 2)
        ClipboardHistory.add("a", 3)
        assertEquals(listOf("a", "b"), ClipboardHistory.all())
    }

    @Test fun keepsOnlyTheNewest25() {
        for (i in 1..40) ClipboardHistory.add("clip$i", i.toLong())
        assertEquals(25, ClipboardHistory.all().size)
        assertEquals("clip40", ClipboardHistory.all().first())
    }

    @Test fun blankTextIsIgnoredAndRemoveWorks() {
        ClipboardHistory.add("   ", 1)
        assertEquals(0, ClipboardHistory.all().size)
        ClipboardHistory.add("x", 2)
        ClipboardHistory.remove("x")
        assertEquals(0, ClipboardHistory.all().size)
    }

    @Test fun recentClipExpires() {
        ClipboardHistory.add("fresh", 1000)
        assertEquals("fresh", ClipboardHistory.recent(60_000, 30_000))
        assertNull(ClipboardHistory.recent(60_000, 90_000))
    }

    @Test fun pinnedClipsComeFirstAndSurviveClearAndTrimming() {
        ClipboardHistory.add("keep", 1)
        ClipboardHistory.togglePin("keep")
        for (i in 1..40) ClipboardHistory.add("c$i", i + 1L)
        assertEquals("keep", ClipboardHistory.all().first())
        assertEquals(25, ClipboardHistory.all().size)
        ClipboardHistory.clearUnpinned()
        assertEquals(listOf("keep"), ClipboardHistory.all())
    }

    @Test fun savedPinsAreRestored() {
        ClipboardHistory.setPinned(listOf("a", "b"))
        assertEquals(listOf("a", "b"), ClipboardHistory.pinnedList())
        assertEquals(true, ClipboardHistory.isPinned("a"))
        ClipboardHistory.remove("a")
        assertEquals(false, ClipboardHistory.isPinned("a"))
    }
}
