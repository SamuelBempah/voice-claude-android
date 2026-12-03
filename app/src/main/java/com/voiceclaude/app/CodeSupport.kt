package com.voiceclaude.app

/** Finds fenced code blocks (``` ... ```) in pasted text. */
object CodeFences {
    class Block(val isCode: Boolean, val language: String, val text: String)

    private const val FENCE = "```"

    /** Splits [text] into alternating prose and code blocks. An unclosed fence runs to the end. */
    fun split(text: String): List<Block> {
        val blocks = ArrayList<Block>()
        val current = ArrayList<String>()
        var inCode = false
        var language = ""

        fun flush() {
            val body = current.joinToString("\n")
            if (inCode || body.isNotBlank()) blocks += Block(inCode, language, if (inCode) body.trimEnd('\n') else body)
            current.clear()
        }

        for (line in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val trimmed = line.trimStart()
            if (trimmed.startsWith(FENCE)) {
                if (inCode) {
                    flush()
                    inCode = false
                    language = ""
                } else {
                    flush()
                    inCode = true
                    language = trimmed.removePrefix(FENCE).trim().substringBefore(' ')
                }
            } else {
                current += line
            }
        }
        flush()
        return blocks.filter { it.text.isNotBlank() }
    }

    fun fenced(language: String, body: String): String = "$FENCE$language\n$body\n$FENCE"
}

/** Splits long text into pieces that fit one AI request, never cutting a code block or paragraph if avoidable. */
object TextChunker {
    const val MAX_CHARS = 3_500

    fun chunk(text: String, maxChars: Int = MAX_CHARS): List<String> {
        val units = ArrayList<String>()
        for (block in CodeFences.split(text)) {
            if (block.isCode) {
                units += oversizeCode(block, maxChars)
            } else {
                val paragraphs = block.text.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }
                for (paragraph in paragraphs) units += oversizeSplit(paragraph, maxChars)
            }
        }
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotBlank()) chunks += current.toString().trim()
            current.clear()
        }
        for (unit in units) {
            if (current.isNotEmpty() && current.length + unit.length + 2 > maxChars) flush()
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(unit)
        }
        flush()
        return chunks
    }

    private fun oversizeCode(block: CodeFences.Block, maxChars: Int): List<String> {
        val whole = CodeFences.fenced(block.language, block.text)
        if (whole.length <= maxChars) return listOf(whole)
        // Split between lines and re-fence each piece so the model still knows it is code.
        val budget = (maxChars - block.language.length - 10).coerceAtLeast(100)
        val pieces = ArrayList<String>()
        val current = StringBuilder()
        for (line in block.text.split('\n')) {
            if (current.isNotEmpty() && current.length + line.length + 1 > budget) {
                pieces += CodeFences.fenced(block.language, current.toString())
                current.clear()
            }
            if (current.isNotEmpty()) current.append('\n')
            current.append(line)
        }
        if (current.isNotEmpty()) pieces += CodeFences.fenced(block.language, current.toString())
        return pieces
    }

    private fun oversizeSplit(paragraph: String, maxChars: Int): List<String> {
        if (paragraph.length <= maxChars) return listOf(paragraph)
        val out = ArrayList<String>()
        val current = StringBuilder()
        // Prefer line boundaries (keeps table rows together), then sentences, then words.
        val units = paragraph.split('\n').flatMap { line ->
            if (line.length <= maxChars) listOf(line) else SentenceSplitter.sentences(line).flatMap { SentenceSplitter.softWrap(it, maxChars) }
        }
        for (unit in units) {
            if (current.isNotEmpty() && current.length + unit.length + 1 > maxChars) {
                out += current.toString()
                current.clear()
            }
            if (current.isNotEmpty()) current.append('\n')
            current.append(unit)
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }
}

/**
 * Turns code into words for someone typing along: every symbol is named, indentation is called
 * out, and identifiers say how they are capitalised ("camel case get user name").
 */
object CodeSpeller {
    private val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")
    private val WORD_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")
    private const val TAB_WIDTH = 4

    /** One spoken line per source line, with "indent N" and "blank line" markers. */
    fun speak(code: String): List<String> {
        val lines = code.replace("\t", " ".repeat(TAB_WIDTH)).trimEnd('\n').split('\n')
        val unit = lines.filter { it.isNotBlank() }.map { indentOf(it) }.filter { it > 0 }.minOrNull() ?: 1
        return lines.map { line ->
            if (line.isBlank()) {
                "blank line"
            } else {
                val level = (indentOf(line) + unit / 2) / unit
                val spoken = speakLine(line.trim())
                if (level > 0) "indent $level, $spoken" else spoken
            }
        }
    }

    fun speakLine(line: String): String {
        val withIdentifiers = IDENTIFIER.replace(line) { " ${identifier(it.value)} " }
        return SymbolSpeller.speak(withIdentifiers)
    }

    private fun indentOf(line: String) = line.length - line.trimStart().length

    private fun identifier(token: String): String {
        val leading = token.takeWhile { it == '_' }
        val trailing = token.takeLastWhile { it == '_' }.takeIf { it.length < token.length } ?: ""
        val core = token.removePrefix(leading).removeSuffix(trailing)
        val underscores = { n: Int -> List(n) { "underscore" }.joinToString(" ") }
        val body = when {
            core.isEmpty() -> ""
            core.contains('_') -> {
                val words = core.split('_').filter { it.isNotEmpty() }.map { it.lowercase() }
                val label = if (core.none { it.isLowerCase() }) "all caps" else "snake case"
                "$label ${words.joinToString(" ")}"
            }
            core.length > 1 && core.none { it.isLowerCase() } && core.any { it.isLetter() } -> "all caps ${core.lowercase()}"
            core.drop(1).any { it.isUpperCase() } -> {
                val words = core.split(WORD_BOUNDARY).map { it.lowercase() }
                val label = if (core[0].isUpperCase()) "pascal case" else "camel case"
                "$label ${words.joinToString(" ")}"
            }
            core[0].isUpperCase() -> "capital ${core.lowercase()}"
            else -> core
        }
        return listOf(underscores(leading.length), body, underscores(trailing.length))
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    }
}

/** AI-free phrasing: sentence splitting, tables, and code blocks read symbol by symbol. */
object LocalPhraser {
    fun phrase(text: String, spellSymbols: Boolean): List<Sentence> {
        val out = ArrayList<Sentence>()
        for (block in CodeFences.split(text)) {
            if (block.isCode) {
                val title = if (block.language.isBlank()) "Code snippet." else "Code snippet in ${block.language}."
                out += Sentence(title, SentenceKind.NOTE)
                CodeSpeller.speak(block.text).forEach { out += Sentence(it, SentenceKind.CODE) }
                out += Sentence("End of snippet.", SentenceKind.NOTE)
            } else {
                for (sentence in SentenceSplitter.split(block.text)) {
                    val spoken = if (spellSymbols) SymbolSpeller.speak(sentence) else sentence
                    if (spoken.isNotEmpty()) out += Sentence(spoken)
                }
            }
        }
        return out
    }
}
