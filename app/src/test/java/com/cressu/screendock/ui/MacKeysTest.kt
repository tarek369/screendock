package com.cressu.screendock.ui

import com.cressu.screendock.touch.TouchEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MacKeysTest {
    private val s = MacKeys.SENTINEL

    @Test fun `typing sends text, backspace on the sentinel sends backspace`() {
        assertEquals(listOf(TouchEvent.Text("a")), MacKeys.forTextChange(s + "a", emptyList()))
        assertEquals(listOf(TouchEvent.Text("héllo 👋")), MacKeys.forTextChange(s + "héllo 👋", emptyList()))
        assertEquals(listOf(TouchEvent.Key("backspace")), MacKeys.forTextChange(s.dropLast(1), emptyList()))
        assertEquals(listOf(TouchEvent.Key("backspace"), TouchEvent.Key("backspace")), MacKeys.forTextChange("", emptyList()))
        assertTrue(MacKeys.forTextChange(s, emptyList()).isEmpty())
    }

    @Test fun `newlines become enter and long text is chunked`() {
        assertEquals(listOf(TouchEvent.Text("ab"), TouchEvent.Key("enter"), TouchEvent.Text("c")), MacKeys.forTextChange(s + "ab\nc", emptyList()))
        assertEquals(2, MacKeys.forTextChange(s + "x".repeat(100), emptyList()).size)
    }

    @Test fun `sticky modifiers turn a letter into a shortcut`() {
        assertEquals(listOf(TouchEvent.Key("char:c", listOf("cmd"))), MacKeys.forTextChange(s + "C", listOf("cmd")))
        // non-letters with modifiers still type as text
        assertEquals(listOf(TouchEvent.Text("é")), MacKeys.forTextChange(s + "é", emptyList()))
    }
}
