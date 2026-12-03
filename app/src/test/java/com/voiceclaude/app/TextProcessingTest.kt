package com.voiceclaude.app

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextProcessingTest {
    @Test
    fun splitsSentencesAndKeepsAbbreviationsAndDecimalsTogether() {
        val text = "Dr. Smith paid 3.5 dollars. He left at 5 p.m. today! Is it e.g. fine? Yes."
        assertEquals(
            listOf("Dr. Smith paid 3.5 dollars.", "He left at 5 p.m. today!", "Is it e.g. fine?", "Yes."),
            SentenceSplitter.split(text),
        )
    }

    @Test
    fun hardWrappedLinesAreJoinedWithinAParagraph() {
        assertEquals(
            listOf("The quick brown fox jumps over the lazy dog.", "A second paragraph."),
            SentenceSplitter.split("The quick brown fox\njumps over the lazy dog.\n\nA second paragraph."),
        )
    }

    @Test
    fun bulletsBecomeNumberedItems() {
        assertEquals(
            listOf("Item 1: Milk.", "Item 2: Eggs and bread."),
            SentenceSplitter.split("- Milk.\n- Eggs and bread."),
        )
    }

    @Test
    fun markdownTableIsReadAsHeaderAndRows() {
        val table = "| Name | Age |\n| --- | --- |\n| Alice | 30 |\n| Bob | 25 |"
        assertEquals(
            listOf(
                "Table with 2 columns: Name, Age.",
                "Row 1: Name is Alice, Age is 30.",
                "Row 2: Name is Bob, Age is 25.",
            ),
            SentenceSplitter.split(table),
        )
    }

    @Test
    fun tabSeparatedTableWithoutHeaderRowIsReadByRow() {
        assertEquals(
            listOf("Table with 2 columns.", "Row 1: a, b.", "Row 2: c, d."),
            SentenceSplitter.split("a\tb\nc\td"),
        )
    }

    @Test
    fun aSingleLineWithAPipeIsNotATable() {
        assertEquals(listOf("Use a | b for either."), SentenceSplitter.split("Use a | b for either."))
    }

    @Test
    fun veryLongSentencesAreWrappedAtCommas() {
        val long = (1..60).joinToString(", ") { "item$it" } + "."
        val parts = SentenceSplitter.split(long)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= 220 })
        assertEquals(long.replace(Regex("\\s+"), " "), parts.joinToString(" "))
    }

    @Test
    fun symbolsAreSpelledOut() {
        assertEquals("if open parenthesis x equals 3 point 5 close parenthesis open curly brace", SymbolSpeller.speak("if (x = 3.5) {"))
        assertEquals("done period", SymbolSpeller.speak("done."))
        assertEquals("user at example dot com", SymbolSpeller.speak("user@example.com"))
        assertEquals("my underscore var", SymbolSpeller.speak("my_var"))
        assertEquals("3 point 5", SymbolSpeller.speak("3.5"))
    }

    @Test
    fun localPhraserSpellsSymbolsOnlyWhenAsked() {
        assertEquals(listOf("Hello, world."), LocalPhraser.phrase("Hello, world.", false).map { it.text })
        assertEquals(listOf("Hello comma world period"), LocalPhraser.phrase("Hello, world.", true).map { it.text })
    }

    @Test
    fun chunkerKeepsParagraphsWholeAndRespectsTheLimit() {
        val paragraph = "word ".repeat(100).trim() // 499 chars
        val text = List(10) { paragraph }.joinToString("\n\n")
        val chunks = TextChunker.chunk(text, maxChars = 1_200)
        assertTrue(chunks.all { it.length <= 1_200 })
        assertEquals(5, chunks.size) // two paragraphs each
        assertEquals(text.replace("\n\n", " ").split(" ").size, chunks.joinToString(" ").split(Regex("\\s+")).size)
    }

    @Test
    fun chunkerSplitsAHugeParagraph() {
        val text = (1..200).joinToString(" ") { "Sentence number $it ends here." }
        val chunks = TextChunker.chunk(text, maxChars = 500)
        assertTrue(chunks.size > 5)
        assertTrue(chunks.all { it.length <= 500 })
    }

    @Test
    fun phrasingReplyIsSplitOnTheDelimiter() {
        assertEquals(
            listOf("One.", "Two.", "Three."),
            PhrasingClient.parse(" One. ||| Two.\n|||\n```\n|||Three. ||| ").map { it.text },
        )
    }

    @Test
    fun replyTagsSelectTheSentenceKind() {
        val out = PhrasingClient.parse("[note]Code snippet in Python.|||[code]def camel case foo open parenthesis close parenthesis colon|||[note]Explanation: it does a thing.|||Plain.")
        assertEquals(listOf(SentenceKind.NOTE, SentenceKind.CODE, SentenceKind.NOTE, SentenceKind.TEXT), out.map { it.kind })
        assertEquals("Code snippet in Python.", out[0].text)
    }

    @Test
    fun codeSpellerNamesIndentationSymbolsAndCasing() {
        val lines = CodeSpeller.speak("def get_user(userId):\n    return userId\n\nMAX_TRIES = 3")
        assertEquals(4, lines.size)
        assertTrue(lines[0].contains("snake case get user"))
        assertTrue(lines[0].contains("camel case user id"))
        assertTrue(lines[1].startsWith("indent 1, "))
        assertEquals("blank line", lines[2])
        assertTrue(lines[3].startsWith("all caps max tries"))
    }

    @Test
    fun localPhraserReadsFencedCodeLineByLine() {
        val out = LocalPhraser.phrase("Intro text.\n```kotlin\nval x = 1\n```\nAfter.", false)
        assertEquals(
            listOf(SentenceKind.TEXT, SentenceKind.NOTE, SentenceKind.CODE, SentenceKind.NOTE, SentenceKind.TEXT),
            out.map { it.kind },
        )
        assertEquals("Code snippet in kotlin.", out[1].text)
        assertEquals("End of snippet.", out[3].text)
    }

    @Test
    fun chunkerNeverSplitsACodeBlockThatFits() {
        val code = CodeFences.fenced("py", (1..20).joinToString("\n") { "x$it = $it" })
        val text = "word ".repeat(60).trim() + "\n\n" + code
        val chunks = TextChunker.chunk(text, maxChars = code.length + 20)
        assertTrue(chunks.any { it == code || it.endsWith(code) })
    }

    @Test
    fun oversizeCodeIsSplitAndRefenced() {
        val code = (1..200).joinToString("\n") { "x$it = $it" }
        val chunks = TextChunker.chunk(CodeFences.fenced("py", code), maxChars = 400)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 400 && it.startsWith("```py") && it.endsWith("```") })
    }

    @Test
    fun promptCoversTablesAndSymbolsMode() {
        val on = PhrasingClient.systemPrompt(PhraseOptions(spellSymbols = true))
        val off = PhrasingClient.systemPrompt(PhraseOptions(spellSymbols = false, explainCode = false))
        assertTrue(on.contains("Table with N columns"))
        assertTrue(on.contains("Read ordinary punctuation and symbols"))
        assertTrue(off.contains("Do not read ordinary punctuation"))
        assertTrue(on.contains("|||"))
        assertTrue(on.contains("Explanation:"))
        assertTrue(off.contains("Do not explain the code"))
    }

    @Test
    fun phrasingClientSendsTextAndParsesTheReply() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"Table with 2 columns: A, B.|||Row 1: A is 1, B is 2."}}]}"""))
            val client = PhrasingClient(endpoint = server.url("/chat").toString())
            val settings = AssistantSettings("sk-or-test", DEFAULT_TRIGGER, DEFAULT_MODEL, 1f, false)
            val out = client.phrase("| A | B |\n|---|---|\n| 1 | 2 |", settings, PhraseOptions())
            assertEquals(listOf("Table with 2 columns: A, B.", "Row 1: A is 1, B is 2."), out.map { it.text })
            val body = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(DEFAULT_MODEL, body.getString("model"))
            assertEquals("| A | B |\n|---|---|\n| 1 | 2 |", body.getJSONArray("messages").getJSONObject(1).getString("content"))
        } finally {
            server.shutdown()
        }
    }
}
