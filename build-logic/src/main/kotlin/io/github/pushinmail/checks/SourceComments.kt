package io.github.pushinmail.checks

private val hashCommentExtensions = setOf("toml", "properties", "yml", "yaml", "sh", "pro")
private val markupExtensions = setOf("xml", "svg")

fun isCommentCheckedFile(path: String): Boolean {
    val extension = path.substringAfterLast('.', "")
    return extension in hashCommentExtensions || extension in markupExtensions
}

fun findCommentLines(path: String, text: String): List<Int> {
    val extension = path.substringAfterLast('.', "")
    return when (extension) {
        in markupExtensions -> lineNumbersOf(text, Regex("<!--"))
        in hashCommentExtensions -> findHashComments(text, extension)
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
