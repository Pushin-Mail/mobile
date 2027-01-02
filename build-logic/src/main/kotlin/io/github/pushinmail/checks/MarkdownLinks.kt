package io.github.pushinmail.checks

import java.net.URLDecoder

private val fencedBlock = Regex("(?ms)^[ \\t]*(`{3,}|~{3,})[^`\\n]*\\n.*?^[ \\t]*\\1[`~]*[ \\t]*\\r?$")
private val inlineCode = Regex("(`+)[^\\n]*?\\1")
private val inlineLink = Regex("\\]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)")
private val heading = Regex("(?m)^#{1,6}\\s+(.+?)\\s*#*\\r?$")
private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
private val linkedHeadingText = Regex("\\[([^\\]]*)\\]\\([^)]*\\)")
private val nonSlugCharacters = Regex("[^\\p{L}\\p{N}\\p{M}\\s_-]")

fun headingAnchors(markdown: String): List<String> {
    val seen = mutableMapOf<String, Int>()
    return heading.findAll(markdown.replace(fencedBlock, "")).map { match ->
        val slug = match.groupValues[1]
            .replace(linkedHeadingText, "$1")
            .replace("`", "")
            .replace("*", "")
            .lowercase()
            .replace(nonSlugCharacters, "")
            .replace(Regex("\\s"), "-")
        val repeats = seen.getOrDefault(slug, 0)
        seen[slug] = repeats + 1
        if (repeats == 0) slug else "$slug-$repeats"
    }.toList()
}

fun findBrokenLinks(file: String, markdown: String, readRepositoryPath: (String) -> RepositoryPath): List<String> {
    val prose = markdown.replace(fencedBlock, "").replace(inlineCode, "")
    return inlineLink.findAll(prose).map { it.groupValues[1] }.filterNot(scheme::containsMatchIn).mapNotNull { link ->
        val target = link.substringBefore('#')
        val anchor = link.substringAfter('#', "")
        val resolved = if (target.isEmpty()) file else resolveRelative(file, URLDecoder.decode(target, "UTF-8"))
        when (val found = readRepositoryPath(resolved)) {
            RepositoryPath.Missing -> "$file: link to missing file $link"
            RepositoryPath.Other -> null
            is RepositoryPath.Markdown ->
                if (anchor.isNotEmpty() && anchor !in headingAnchors(found.text)) "$file: link to missing heading $link" else null
        }
    }.toList()
}

sealed interface RepositoryPath {
    data object Missing : RepositoryPath
    data object Other : RepositoryPath
    data class Markdown(val text: String) : RepositoryPath
}

private fun resolveRelative(file: String, target: String): String {
    val segments = ArrayDeque(file.split('/').dropLast(1))
    target.replace('\\', '/').split('/').forEach { segment ->
        when (segment) {
            "", "." -> Unit
            ".." -> if (segments.isEmpty() || segments.last() == "..") segments += ".." else segments.removeLast()
            else -> segments += segment
        }
    }
    return segments.joinToString("/")
}
