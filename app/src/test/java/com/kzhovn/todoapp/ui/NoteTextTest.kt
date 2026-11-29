package com.kzhovn.todoapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteTextTest {
    private val raw = "## Bring\n**two photos** and the *old* one\n- form DS-82\n- see https://travel.state.gov\n\n1. first\n2. second"

    @Test
    fun `a note's Markdown shows without its markers, lists with bullets and numbers, URLs as links`() {
        val note = renderNote(raw)
        assertEquals("Bring\ntwo photos and the old one\n• form DS-82\n• see https://travel.state.gov\n1. first\n2. second", note.text.text)
        assertTrue(note.isLink(note.text.text.indexOf("travel")))
        assertFalse(note.isLink(note.text.text.indexOf("form")))
    }

    @Test
    fun `a tap on the preview maps back to the raw note, a bullet to the text after it`() {
        val note = renderNote(raw)
        val shown = note.text.text
        assertEquals(raw.indexOf("photos"), note.rawOffset(shown.indexOf("photos")))
        assertEquals(raw.indexOf("old"), note.rawOffset(shown.indexOf("old")))
        assertEquals(raw.indexOf("form"), note.rawOffset(shown.indexOf("• form")))
        assertEquals(raw.length, note.rawOffset(shown.length))
    }
}
