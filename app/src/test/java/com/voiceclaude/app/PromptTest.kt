package com.voiceclaude.app

import org.junit.Assert.assertTrue
import org.junit.Test

class PromptTest {
    @Test
    fun codingModeAddsVerbalPunctuationRules() {
        assertTrue(OpenRouterClient.systemPrompt(true).contains("open curly brace"))
        assertTrue(!OpenRouterClient.systemPrompt(false).contains("open curly brace"))
        assertTrue(OpenRouterClient.systemPrompt(false).contains("|||"))
    }
}
