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
}
