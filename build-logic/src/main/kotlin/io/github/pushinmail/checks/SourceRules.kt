package io.github.pushinmail.checks

private val textCall = Regex("\\b(?:Text|BasicText)\\s*\\(")
private val testTag = Regex("\\btestTag\\s*\\(\\s*\"[^\"]*\"\\s*\\)")
private val namedTextLiteral =
    Regex("\\b(?:text|contentDescription|stateDescription|label|title)\\s*=\\s*(?:\"\"\"|\"[^\"])")
private val platformReference =
    Regex("\\b(?:android|androidx|dalvik|java|javax|sun|kotlin\\.(?:jvm|io\\.path|concurrent|system))\\.[a-zA-Z*]")
private val jvmOnlyApi = Regex(
    "\\bCharsets\\.|\\bsynchronized\\s*\\(|\\.format\\s*\\(|\\.toByteArray\\(|::class\\.java\\b|@Jvm|@Volatile\\b|" +
        "@Synchronized\\b|\\.toPattern\\(|\\.(?:toUpperCase|toLowerCase)\\(|" +
        "\\b(?:System|Thread|Math|StrictMath|Runtime|Runnable|ProcessBuilder|Integer|StringBuffer|ThreadLocal|" +
        "ClassLoader|Class|Character)\\b\\s*[.({<]"
)

fun findHardcodedComposeText(path: String, text: String): List<String> {
    val insideCalls = textCall.findAll(text)
        .filter { '"' in argumentsAfter(text, it.range.last + 1).replace(testTag, "") }
        .map { it.range.first }
    val named = namedTextLiteral.findAll(text).map { it.range.first }
    return problemsAt(path, text, insideCalls + named, "user-visible text belongs in string resources")
}

fun findPlatformReferences(path: String, text: String): List<String> = problemsAt(
    path,
    text,
    (platformReference.findAll(text) + jvmOnlyApi.findAll(text)).map { it.range.first },
    "platform API in a commonMain-ready module"
)

private fun argumentsAfter(text: String, start: Int): String {
    var depth = 1
    for (index in start until text.length) {
        when (text[index]) {
            '(' -> depth++
            ')' -> if (--depth == 0) return text.substring(start, index)
        }
    }
    return text.substring(start)
}

private fun problemsAt(path: String, text: String, offsets: Sequence<Int>, problem: String): List<String> =
    offsets.map { offset -> text.substring(0, offset).count { it == '\n' } + 1 }
        .distinct()
        .map { line -> "$path:$line: $problem" }
        .toList()
