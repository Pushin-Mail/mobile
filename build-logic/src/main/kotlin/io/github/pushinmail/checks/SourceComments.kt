package io.github.pushinmail.checks

private val hashCommentExtensions = setOf("toml", "properties", "yml", "yaml", "sh", "pro")
private val markupExtensions = setOf("xml", "svg")
private val slashCommentExtensions = setOf("kt", "kts", "java")

fun isCommentCheckedFile(path: String): Boolean {
    val extension = path.substringAfterLast('.', "")
    return extension in hashCommentExtensions || extension in markupExtensions || extension in slashCommentExtensions
}

fun findCommentLines(path: String, text: String): List<Int> {
    val extension = path.substringAfterLast('.', "")
    return when (extension) {
        in markupExtensions -> lineNumbersOf(text, Regex("<!--"))
        in hashCommentExtensions -> findHashComments(text, extension)
        in slashCommentExtensions -> SlashCommentScanner(text, isJava = extension == "java").scan()
        else -> emptyList()
    }
}

private fun lineNumbersOf(text: String, pattern: Regex): List<Int> =
    pattern.findAll(text).map { match -> lineNumberAt(text, match.range.first) }.distinct().toList()

private fun lineNumberAt(text: String, offset: Int): Int = text.substring(0, offset).count { it == '\n' } + 1

private fun findHashComments(text: String, extension: String): List<Int> =
    text.lines().mapIndexedNotNull { index, line ->
        val isShebang = extension == "sh" && index == 0 && line.startsWith("#!")
        val isPropertiesComment = extension == "properties" && line.trimStart().startsWith("!")
        if (isPropertiesComment || (!isShebang && hasUnquotedHash(line))) index + 1 else null
    }

private fun hasUnquotedHash(line: String): Boolean {
    var quote: Char? = null
    var escaped = false
    line.forEachIndexed { index, char ->
        val startsWord = index == 0 || !line[index - 1].isLetterOrDigit()
        when {
            escaped -> escaped = false
            quote == '"' && char == '\\' -> escaped = true
            quote != null -> if (char == quote) quote = null
            (char == '"' || char == '\'') && startsWord -> quote = char
            char == '#' && (index == 0 || line[index - 1].isWhitespace()) -> return true
        }
    }
    return false
}

private class SlashCommentScanner(private val text: String, private val isJava: Boolean) {
    private val commentLines = linkedSetOf<Int>()
    private var position = 0

    fun scan(): List<Int> {
        scanCode(stopAtBrace = false)
        return commentLines.toList()
    }

    private fun scanCode(stopAtBrace: Boolean) {
        var depth = 0
        while (position < text.length) {
            when {
                text.startsWith("//", position) -> {
                    commentLines += lineNumberAt(text, position)
                    position = text.indexOf('\n', position).takeIf { it >= 0 } ?: text.length
                }
                text.startsWith("/*", position) -> {
                    commentLines += lineNumberAt(text, position)
                    position = text.indexOf("*/", position + 2).takeIf { it >= 0 }?.plus(2) ?: text.length
                }
                text.startsWith("\"\"\"", position) -> {
                    position += 3
                    scanString("\"\"\"", hasEscapes = isJava)
                }
                text[position] == '"' -> {
                    position++
                    scanString("\"", hasEscapes = true)
                }
                text[position] == '\'' -> skipQuoted('\'', hasEscapes = true)
                text[position] == '`' -> skipQuoted('`', hasEscapes = false)
                text[position] == '{' -> {
                    depth++
                    position++
                }
                text[position] == '}' -> {
                    position++
                    if (stopAtBrace && depth == 0) return
                    depth--
                }
                else -> position++
            }
        }
    }

    private fun scanString(terminator: String, hasEscapes: Boolean) {
        while (position < text.length) {
            when {
                hasEscapes && text[position] == '\\' -> position += 2
                !isJava && text.startsWith("\${", position) -> {
                    position += 2
                    scanCode(stopAtBrace = true)
                }
                text.startsWith(terminator, position) -> {
                    position += terminator.length
                    while (terminator.length == 3 && position < text.length && text[position] == '"') position++
                    return
                }
                else -> position++
            }
        }
    }

    private fun skipQuoted(terminator: Char, hasEscapes: Boolean) {
        position++
        while (position < text.length && text[position] != terminator) {
            position += if (hasEscapes && text[position] == '\\') 2 else 1
        }
        position++
    }
}
