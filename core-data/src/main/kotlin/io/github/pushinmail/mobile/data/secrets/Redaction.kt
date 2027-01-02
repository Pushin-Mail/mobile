package io.github.pushinmail.mobile.data.secrets

private const val HIDDEN = "[redacted]"
private const val SECRET_NAMES =
    "x-api-key|api[_-]?key|authorization|access[_-]?token|refresh[_-]?token|id[_-]?token|client[_-]?secret|" +
        "app[_-]?password|password|passphrase|e2eekey|secret|token"

private val replacements = listOf(
    Regex("(?i)\\b(Bearer|Basic|Zoho-oauthtoken)\\s+[A-Za-z0-9._~+/=-]+") to "$1 $HIDDEN",
    Regex("(?i)(AUTHENTICATE\\s+(?:XOAUTH2|PLAIN|OAUTHBEARER))\\s+\\S+") to "$1 $HIDDEN",
    Regex("(?i)(\\bLOGIN\\s+)(?:\"(?:\\\\.|[^\"\\\\])*\"|\\S+)\\s+(?:\"(?:\\\\.|[^\"\\\\])*\"|\\S+)") to "$1$HIDDEN $HIDDEN",
    Regex("(?i)(\"(?:$SECRET_NAMES)\"\\s*:\\s*)\"(?:\\\\.|[^\"\\\\])*\"") to "$1\"$HIDDEN\"",
    Regex("(?i)\\b($SECRET_NAMES)(\\s*[=:]\\s*)(?:\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')") to "$1$2$HIDDEN",
    Regex("(?i)\\b($SECRET_NAMES)(\\s*[=:]\\s*)(?!Bearer \\[|Basic \\[)[^\\s&,\"'<>]+") to "$1$2$HIDDEN",
    Regex("(?i)([?&](?:key|code|code_verifier)=)[^&\\s\"'<>]+") to "$1$HIDDEN",
    Regex("\\b(?:sk-|gsk_|AIza|ya29\\.|fmu1-|xox[abpr]-)[A-Za-z0-9._-]{8,}") to HIDDEN,
    Regex("\\bpmd_[A-Za-z0-9._~+/=-]{8,}") to HIDDEN,
    Regex("(/)up[A-Za-z0-9]{12}\\b") to "$1$HIDDEN",
    Regex("(?i)([?&]auth=)[^&\\s\"'<>]+") to "$1$HIDDEN",
    Regex("(//[^/\\s:@]+:)[^/\\s@]+@") to "$1$HIDDEN@"
)

fun redactSecrets(text: String): String =
    replacements.fold(text) { current, (pattern, replacement) -> pattern.replace(current, replacement) }

fun describeSafely(error: Throwable): String =
    generateSequence(error) { it.cause }.take(MAX_CAUSES).joinToString(" <- ") { cause ->
        val message = cause.message?.let { ": ${redactSecrets(it).take(MAX_MESSAGE)}" }.orEmpty()
        cause.javaClass.simpleName + message
    }

private const val MAX_CAUSES = 5
private const val MAX_MESSAGE = 260
