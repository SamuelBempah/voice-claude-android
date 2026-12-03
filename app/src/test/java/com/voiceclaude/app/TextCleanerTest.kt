package com.voiceclaude.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TextCleanerTest {
    @Test
    fun removesFillersStuttersAndFixesCase() {
        assertEquals("I think the server is down", TextCleaner.clean("um i think the the server is down"))
        assertEquals("I'm sure I'll fix it", TextCleaner.clean("i'm sure i'll fix it"))
    }

    @Test
    fun blankStaysBlank() {
        assertEquals("", TextCleaner.clean("  um  "))
    }
}
