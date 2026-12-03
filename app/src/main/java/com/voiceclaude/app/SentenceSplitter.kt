package com.voiceclaude.app

/** Splits plain text into sentences without any AI: paragraphs, bullet lists and tables included. */
object SentenceSplitter {
    private const val MAX_SENTENCE_CHARS = 220

    private val ABBREVIATIONS = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc", "inc", "ltd", "co", "no",
        "fig", "eg", "ie", "e.g", "i.e", "u.s", "u.k", "approx", "dept", "est", "a.m", "p.m",
    )
    private val SENTENCE_BREAK = Regex("(?<=[.!?…])[\"')\\]]*\\s+")
    private val BULLET = Regex("^\\s*(?:[-*•–]|\\d+[.)])\\s+(.*)$")
    private val TABLE_SEPARATOR = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    fun split(text: String): List<String> {
        val result = ArrayList<String>()
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var i = 0
        val paragraph = StringBuilder()
        var bulletNumber = 0

        fun flushParagraph() {
            if (paragraph.isNotBlank()) result += sentences(paragraph.toString().trim())
            paragraph.clear()
        }

        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) {
                flushParagraph()
                bulletNumber = 0
                i++
                continue
            }
            val tableEnd = tableEnd(lines, i)
            if (tableEnd > i) {
                flushParagraph()
                bulletNumber = 0
                result += table(lines.subList(i, tableEnd))
                i = tableEnd
                continue
            }
            val bullet = BULLET.matchEntire(line)
            if (bullet != null) {
                flushParagraph()
                bulletNumber++
                val body = sentences(bullet.groupValues[1].trim())
                body.forEachIndexed { n, s -> result += if (n == 0) "Item $bulletNumber: $s" else s }
                i++
                continue
            }
            bulletNumber = 0
            paragraph.append(line.trim()).append(' ')
            i++
        }
        flushParagraph()
        return result.flatMap { softWrap(it) }.map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Splits one paragraph into sentences, keeping abbreviations and initials attached. */
    fun sentences(paragraph: String): List<String> {
        val pieces = paragraph.split(SENTENCE_BREAK).map { it.trim() }.filter { it.isNotEmpty() }
        val merged = ArrayList<String>()
        for (piece in pieces) {
            val previous = merged.lastOrNull()
            if (previous != null && endsWithAbbreviation(previous)) {
                merged[merged.lastIndex] = "$previous $piece"
            } else {
                merged += piece
            }
        }
        return merged
    }

    /** Breaks an over-long sentence at commas, semicolons or colons, else at spaces. */
    fun softWrap(sentence: String, max: Int = MAX_SENTENCE_CHARS): List<String> {
        if (sentence.length <= max) return listOf(sentence)
        val out = ArrayList<String>()
        var rest = sentence.trim()
        while (rest.length > max) {
            val window = rest.substring(0, max)
            var cut = maxOf(window.lastIndexOf(", "), window.lastIndexOf("; "), window.lastIndexOf(": "))
            if (cut < max / 3) cut = window.lastIndexOf(' ')
            if (cut <= 0) cut = max - 1
            out += rest.substring(0, cut + 1).trim()
            rest = rest.substring(cut + 1).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out
    }

    private fun endsWithAbbreviation(text: String): Boolean {
        if (!text.endsWith(".")) return false
        val lastWord = text.trimEnd('.').substringAfterLast(' ').lowercase()
        return lastWord in ABBREVIATIONS || (lastWord.length == 1 && lastWord[0].isLetter())
    }

    /** Index just past the table starting at [start], or [start] when there is no table there. */
    private fun tableEnd(lines: List<String>, start: Int): Int {
        var end = start
        while (end < lines.size && lines[end].isNotBlank() && cells(lines[end]).size >= 2 && isTableLine(lines[end])) end++
        return if (end - start >= 2) end else start
    }

    private fun isTableLine(line: String) = line.contains('|') || line.contains('\t')

    private fun cells(line: String): List<String> {
        val trimmed = line.trim().removePrefix("|").removeSuffix("|")
        val parts = if (line.contains('|')) trimmed.split('|') else trimmed.split('\t')
        return parts.map { it.trim() }
    }

    private fun table(rows: List<String>): List<String> {
        val body = rows.filterNot { TABLE_SEPARATOR.matches(it) }.map { cells(it) }
        if (body.isEmpty()) return emptyList()
        val hasHeader = rows.size > 1 && TABLE_SEPARATOR.matches(rows[1])
        val out = ArrayList<String>()
        val header = if (hasHeader) body.first() else null
        val data = if (hasHeader) body.drop(1) else body
        val columns = body.maxOf { it.size }
        if (header != null) {
            out += "Table with $columns columns: ${header.joinToString(", ")}."
        } else {
            out += "Table with $columns columns."
        }
        data.forEachIndexed { n, row ->
            val described = if (header != null) {
                row.mapIndexed { c, cell -> "${header.getOrElse(c) { "column ${c + 1}" }} is ${cell.ifEmpty { "empty" }}" }
            } else {
                row.map { it.ifEmpty { "empty" } }
            }
            out += "Row ${n + 1}: ${described.joinToString(", ")}."
        }
        return out
    }
}

/** Splits long text into pieces that fit one AI request, never cutting inside a paragraph or table if avoidable. */
object TextChunker {
    const val MAX_CHARS = 3_500

    fun chunk(text: String, maxChars: Int = MAX_CHARS): List<String> {
        val paragraphs = text.replace("\r\n", "\n").split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotBlank()) chunks += current.toString().trim()
            current.clear()
        }
        for (paragraph in paragraphs) {
            for (piece in oversizeSplit(paragraph, maxChars)) {
                if (current.isNotEmpty() && current.length + piece.length + 2 > maxChars) flush()
                if (current.isNotEmpty()) current.append("\n\n")
                current.append(piece)
            }
        }
        flush()
        return chunks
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

/** Spells symbols and punctuation as words so every character can be typed from what is heard. */
object SymbolSpeller {
    private val WORDS = mapOf(
        '{' to "open curly brace", '}' to "close curly brace", '(' to "open parenthesis",
        ')' to "close parenthesis", '[' to "open bracket", ']' to "close bracket",
        '<' to "less than", '>' to "greater than", ';' to "semicolon", ':' to "colon",
        ',' to "comma", '.' to "period", '_' to "underscore", '-' to "dash", '/' to "slash",
        '\\' to "backslash", '=' to "equals", '+' to "plus", '*' to "star", '#' to "hash",
        '@' to "at", '&' to "ampersand", '%' to "percent", '$' to "dollar", '^' to "caret",
        '~' to "tilde", '|' to "pipe", '"' to "quote", '\'' to "apostrophe", '`' to "backtick",
        '!' to "exclamation mark", '?' to "question mark",
    )

    /** A dot is "point" inside a number, "dot" inside a name or address, otherwise a "period". */
    private fun dotWord(text: String, i: Int): String {
        val before = text.getOrNull(i - 1)
        val after = text.getOrNull(i + 1)
        return when {
            after == null || after.isWhitespace() -> "period"
            before != null && before.isDigit() && after.isDigit() -> "point"
            else -> "dot"
        }
    }

    fun speak(text: String): String {
        val out = StringBuilder()
        for ((i, ch) in text.withIndex()) {
            val word = if (ch == '.') dotWord(text, i) else WORDS[ch]
            if (word == null) {
                out.append(ch)
            } else {
                out.append(' ').append(word).append(' ')
            }
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }
}

/** AI-free phrasing: sentence splitting plus optional spoken symbols. */
object LocalPhraser {
    fun phrase(text: String, spellSymbols: Boolean): List<String> {
        val sentences = SentenceSplitter.split(text)
        return if (spellSymbols) sentences.map { SymbolSpeller.speak(it) }.filter { it.isNotEmpty() } else sentences
    }
}
