package io.github.dryearth.Nanaya.workspace.island

import org.junit.Assert.*
import org.junit.Test

class MediaSelectionTest {
    private val selection = MediaSelection<String>()

    @Test fun delayedMetadata() {
        assertFalse(selection.visible("a", false, false))
        assertTrue(selection.visible("a", true, false))
        assertTrue(selection.visible("a", false, true))
    }

    @Test fun closeAndReplayWhileAnotherSessionIsSelected() {
        selection.close("a", true)
        selection.observe("a", true)
        assertFalse(selection.visible("a", true, true))
        selection.observe("b", false)
        assertFalse(selection.visible("a", true, true))
        selection.observe("a", false)
        assertFalse(selection.visible("a", false, true))
        selection.observe("a", true)
        assertTrue(selection.visible("a", true, true))
        assertEquals("a", selection.select(listOf("b", "a"), "b", 0) { it == "a" })
    }

    @Test fun reorderSwipeAndRemove() {
        val tokens = listOf("b", "a", "c")
        assertEquals("a", selection.select(tokens, "a", 0) { true })
        assertEquals("c", selection.select(tokens, "b", -1) { true })
        assertEquals("b", selection.select(tokens, "c", 1) { true })
        assertEquals("c", selection.select(tokens, "gone", 0) { it == "c" })
        assertNull(selection.select(emptyList(), "a", 0) { true })
    }

    @Test fun playbackClock() {
        assertEquals(2500L, mediaPosition(1000, 100, 1100, 1.5f, 3000))
        assertEquals(3000L, mediaPosition(2000, 100, 1100, 2f, 3000))
        assertEquals(2000L, mediaPosition(2000, 0, 1100, 2f, 3000))
        assertEquals(2000L, mediaPosition(2000, 100, 1100, 0f, 3000))
        assertEquals(0L, mediaPosition(-1, 100, 1100, 1f, 3000))
    }
}
