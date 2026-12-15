package io.alexis900.neolists.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickAddConfigTest {
    @Test
    fun `defaults keep current quick add layout`() {
        val defaults = QuickAddConfig.defaults
        assertEquals(QuickAddAction.entries.size, defaults.size)
        assertTrue(defaults.first { it.action == QuickAddAction.SPACE }.enabled)
        assertTrue(defaults.first { it.action == QuickAddAction.DATE }.enabled)
        assertTrue(defaults.first { it.action == QuickAddAction.LABELS }.enabled)
        assertFalse(defaults.first { it.action == QuickAddAction.PRIORITY }.enabled)
        assertFalse(defaults.first { it.action == QuickAddAction.DEADLINE }.enabled)
    }

    @Test
    fun `parse preserves stored order including deadline location and attachment`() {
        val raw = "attachment:1,location:1,deadline:1,labels:0,date:1,reminder:1," +
            "priority:1,assignee:1,space:0"
        val parsed = QuickAddConfig.parse(raw)
        assertEquals(
            listOf(
                QuickAddAction.ATTACHMENT,
                QuickAddAction.LOCATION,
                QuickAddAction.DEADLINE,
                QuickAddAction.LABELS,
                QuickAddAction.DATE,
                QuickAddAction.REMINDER,
                QuickAddAction.PRIORITY,
                QuickAddAction.ASSIGNEE,
                QuickAddAction.SPACE
            ),
            parsed.map { it.action }
        )
        assertTrue(parsed.first { it.action == QuickAddAction.ATTACHMENT }.enabled)
        assertFalse(parsed.first { it.action == QuickAddAction.SPACE }.enabled)
        assertEquals(raw, QuickAddConfig.format(parsed))
    }

    @Test
    fun `parse appends missing actions with defaults and ignores invalid flags`() {
        val parsed = QuickAddConfig.parse("date:0,priority:yes,deadline:1")
        assertEquals(QuickAddAction.entries.size, parsed.size)
        assertFalse(parsed.first { it.action == QuickAddAction.DATE }.enabled)
        assertFalse(parsed.first { it.action == QuickAddAction.PRIORITY }.enabled)
        assertTrue(parsed.first { it.action == QuickAddAction.DEADLINE }.enabled)
        assertTrue(parsed.first { it.action == QuickAddAction.SPACE }.enabled)
        assertFalse(parsed.last { it.action == QuickAddAction.ATTACHMENT }.enabled)
    }

    @Test
    fun `toggle and move preserve order and selection`() {
        val initial = QuickAddConfig.defaults
        val toggled = QuickAddConfig.toggle(initial, QuickAddAction.DEADLINE)
        assertTrue(toggled.first { it.action == QuickAddAction.DEADLINE }.enabled)
        val moved = QuickAddConfig.move(toggled, 0, 3)
        assertEquals(QuickAddAction.ASSIGNEE, moved.first().action)
        assertEquals(QuickAddAction.SPACE, moved[3].action)
        assertTrue(moved.first { it.action == QuickAddAction.DEADLINE }.enabled)
        assertEquals(QuickAddAction.entries.size, QuickAddConfig.parse(QuickAddConfig.format(moved)).size)
    }
}
