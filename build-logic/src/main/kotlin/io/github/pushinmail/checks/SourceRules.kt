package io.github.pushinmail.checks

private val composeTextLiteral = Regex(
    "\\b(?:Text|BasicText)\\s*\\(\\s*\"|\\b(?:text|contentDescription|stateDescription|label|title)\\s*=\\s*\"[^\"]"
)
private val platformReference = Regex("\\b(?:android|androidx|dalvik|java|javax|sun|kotlin\\.jvm)\\.[a-zA-Z]")
private val jvmOnlyApi = Regex(
    "\\bCharsets\\.|\\bsynchronized\\s*\\(|\\bString\\.format\\b|\"\\s*\\.format\\(|\\.toByteArray\\(|::class\\.java\\b|@Jvm|@Volatile\\b|@Synchronized\\b|\\bSystem\\.|\\bThread\\.|\\bMath\\.|\\.toPattern\\(|\\.(?:toUpperCase|toLowerCase)\\("
)

fun findHardcodedComposeText(path: String, text: String): List<String> =
    matchingLines(path, text, composeTextLiteral, "user-visible text belongs in string resources")

fun findPlatformReferences(path: String, text: String): List<String> =
    matchingLines(path, text, platformReference, "platform API in a commonMain-ready module") +
        matchingLines(path, text, jvmOnlyApi, "JVM-only API in a commonMain-ready module")

private fun matchingLines(path: String, text: String, pattern: Regex, problem: String): List<String> =
    pattern.findAll(text).map { match ->
        "$path:${text.substring(0, match.range.first).count { it == '\n' } + 1}: $problem"
    }.distinct().toList()
