package com.watermelon.common.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Multi-select state drives destructive bulk actions, so its transitions are locked down. */
class SelectionStateTest {

    @Test
    fun `an empty selection is inactive`() {
        val state = SelectionState()
        assertFalse(state.isActive)
        assertEquals(0, state.count)
    }

    @Test
    fun `toggle adds then removes the same uri`() {
        val selected = SelectionState().toggle("content://v/1")
        assertTrue(selected.isActive)
        assertEquals(1, selected.count)
        assertTrue(selected.contains("content://v/1"))

        val cleared = selected.toggle("content://v/1")
        assertFalse(cleared.isActive)
        assertFalse(cleared.contains("content://v/1"))
    }

    @Test
    fun `toggle is immutable and keeps the other selections`() {
        val original = SelectionState().toggle("a").toggle("b")
        val toggled = original.toggle("a")
        assertEquals(setOf("a", "b"), original.selectedUris)
        assertEquals(setOf("b"), toggled.selectedUris)
    }

    @Test
    fun `selectAll replaces the selection with the given list`() {
        val state = SelectionState().toggle("stale").selectAll(listOf("a", "b", "a"))
        assertEquals(setOf("a", "b"), state.selectedUris)
        assertEquals(2, state.count)
    }

    @Test
    fun `clear empties the selection`() {
        assertFalse(SelectionState().toggle("a").clear().isActive)
    }
}
