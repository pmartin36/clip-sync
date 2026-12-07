package dev.clipsync.picker

import dev.clipsync.core.FakeClock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.ui.format.Formatters
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickerStateTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private val formatters = Formatters(FakeClock(now), ZoneOffset.UTC)
    private fun state(text: String) = PickerState("~/Videos/YouTube", emptyList(), false, text, PickerCopy::helper)
    private fun name(s: String) = ProjectName.parse(s)!!
    private fun entry(n: String, files: Int, at: Long) = ProjectCacheEntry(n, files, at, at, false)

    @Test fun emptyCannotCreate() = assertFalse(state("").canCreate)
    @Test fun blankCannotCreate() = assertFalse(state("   ").canCreate)
    @Test fun slashCannotCreate() = assertFalse(state("a/b").canCreate)
    @Test fun dotCannotCreate() = assertFalse(state(".").canCreate)
    @Test fun dotDotCannotCreate() = assertFalse(state("..").canCreate)
    @Test fun validCanCreate() {
        assertTrue(state("desk-tour").canCreate)
        assertEquals("desk-tour", state("desk-tour").createName?.value)
    }

    @Test fun subtitle() = assertEquals("Folders in ~/Videos/YouTube", state("").subtitle)
    @Test fun helperForTypedName() =
        assertEquals("Creates ~/Videos/YouTube/desk-tour and switches to it.", state("desk-tour").helper)
    @Test fun helperUsesTrimmedName() =
        assertEquals("Creates ~/Videos/YouTube/desk-tour and switches to it.", state(" desk-tour ").helper)
    private fun custom(text: String) =
        PickerState("~/Videos/YouTube", emptyList(), false, text) { f, n -> "X $f $n" }
    @Test fun helperUsesSuppliedCopyForTypedName() = assertEquals("X ~/Videos/YouTube desk-tour", custom("desk-tour").helper)
    @Test fun helperUsesSuppliedCopyForBlankText() =
        assertEquals("X ~/Videos/YouTube ${PickerCopy.EXAMPLE_NAME}", custom("").helper)
    @Test fun suppliedCopyHelperNullForInvalidText() = assertNull(custom("a/b").helper)
    @Test fun statesWithSameCallableReferenceAreEqual() =
        assertEquals(state("a"), state("a"))
    @Test fun helperNullForInvalidText() = assertNull(state("a/b").helper)

    @Test fun rowDetailUsesFormatters() {
        val rows = PickerState.rows(listOf(entry("a", 12, now)), null, formatters)
        assertEquals("12 clips · today", rows.single().detail)
    }
    @Test fun rowDetailSingularAndOlderDate() {
        val rows = PickerState.rows(listOf(entry("a", 1, now - 30 * day)), null, formatters)
        assertEquals("1 clip · ${formatters.pickerDate(now - 30 * day)}", rows.single().detail)
    }
    @Test fun rowsKeepInputOrder() {
        val rows = PickerState.rows(listOf(entry("b", 1, now), entry("a", 1, now - day), entry("c", 1, now - 2 * day)), null, formatters)
        assertEquals(listOf("b", "a", "c"), rows.map { it.name.value })
    }
    @Test fun onlyCurrentProjectSelected() {
        val rows = PickerState.rows(listOf(entry("a", 1, now), entry("b", 1, now)), name("b"), formatters)
        assertEquals(listOf(false, true), rows.map { it.selected })
    }
    @Test fun nullSelectionSelectsNone() {
        val rows = PickerState.rows(listOf(entry("a", 1, now)), null, formatters)
        assertFalse(rows.single().selected)
    }
}
