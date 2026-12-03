package com.voiceclaude.app

import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudePromptTest {
    @Test
    fun codingModeAddsVerbalPunctuationRules() {
        assertTrue(ClaudeClient.systemPrompt(true).contains("open curly brace"))
        assertTrue(!ClaudeClient.systemPrompt(false).contains("open curly brace"))
        assertTrue(ClaudeClient.systemPrompt(false).contains("|||"))
    }
}
