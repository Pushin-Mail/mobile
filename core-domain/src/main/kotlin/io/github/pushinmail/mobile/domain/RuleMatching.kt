package io.github.pushinmail.mobile.domain

private val angleBracketAddressRegex = Regex("<([^>]+)>")
private val wildcardMetaChars = setOf('.', '+', '?', '^', '$', '{', '}', '(', ')', '|', '[', ']', '\\')

private data class SenderFields(
    val id: String,
    val handle: String,
    val displayName: String,
    val address: String,
    val domain: String,
    val full: String
)

public fun matchesSenderPattern(sender: SenderIdentity, patterns: List<String>): String? {
    val normalized = normalizeRuleList(patterns)
    if (normalized.isEmpty()) return null
    val address = sender.address.jsTrim().lowercase()
    val domain = extractDomain(address)
    val fullFormatted = formatSender(sender).lowercase()
    val fields = SenderFields(
        id = sender.id.jsTrim().lowercase(),
        handle = sender.handle.jsTrim().lowercase(),
        displayName = sender.displayName.jsTrim().lowercase(),
        address = address,
        domain = domain,
        full = if (fullFormatted == "unknown sender") "" else fullFormatted
    )
    return matchSenderFields(fields, normalized)
}

public fun matchesSenderPattern(sender: String, patterns: List<String>): String? {
    val normalized = normalizeRuleList(patterns)
    if (normalized.isEmpty()) return null
    val parsed = parseSenderIdentity(sender)
    val extracted = extractEmailAddress(sender)
    val address = extracted.ifEmpty { parsed.address.lowercase() }
    val fields = SenderFields(
        id = "",
        handle = parsed.handle.lowercase(),
        displayName = parsed.displayName.lowercase(),
        address = address,
        domain = extractDomain(address),
        full = sender.lowercase()
    )
    return matchSenderFields(fields, normalized)
}

private fun matchSenderFields(fields: SenderFields, patterns: List<String>): String? {
    for (pattern in patterns) {
        val lower = pattern.lowercase()
        val colonIdx = lower.indexOf(':')
        if (colonIdx > 0) {
            val prefix = lower.substring(0, colonIdx)
            val value = pattern.substring(colonIdx + 1).jsTrim()
            if (prefix == "id" && matchTextValue(fields.id, value, exactOnly = true)) return pattern
            if (prefix == "handle" && matchHandleValue(fields.handle, value)) return pattern
            if (prefix == "name" && matchTextValue(fields.displayName, value, exactOnly = false)) return pattern
            if (prefix == "email" && matchEmailValue(fields.address, fields.domain, fields.full, value, strictEmail = true)) {
                return pattern
            }
            if (prefix == "id" || prefix == "handle" || prefix == "name" || prefix == "email") continue
        }
        if (fields.id.isNotEmpty() && matchTextValue(fields.id, pattern, exactOnly = true)) return pattern
        if (fields.handle.isNotEmpty() && matchHandleValue(fields.handle, pattern)) return pattern
        if (matchEmailValue(fields.address, fields.domain, fields.full, pattern, strictEmail = false)) return pattern
        if (fields.displayName.isNotEmpty() && matchTextValue(fields.displayName, pattern, exactOnly = false)) {
            return pattern
        }
    }
    return null
}

public fun matchesConversationPattern(conversation: Conversation?, patterns: List<String>): String? {
    val normalized = normalizeRuleList(patterns)
    if (normalized.isEmpty() || conversation == null) return null
    val id = conversation.id.jsTrim().lowercase()
    val type = conversation.type.jsTrim().lowercase()
    val name = conversation.name.jsTrim().lowercase()

    for (pattern in normalized) {
        val lower = pattern.lowercase()
        val colonIdx = lower.indexOf(':')
        if (colonIdx > 0) {
            val prefix = lower.substring(0, colonIdx)
            val value = pattern.substring(colonIdx + 1).jsTrim()
            if (prefix == "id" && matchTextValue(id, value, exactOnly = true)) return pattern
            if (prefix == "type" && matchTextValue(type, value, exactOnly = true)) return pattern
            if (prefix == "name" && matchTextValue(name, value, exactOnly = false)) return pattern
            if (prefix == "id" || prefix == "type" || prefix == "name") continue
        }
        if (id.isNotEmpty() && matchTextValue(id, pattern, exactOnly = true)) return pattern
        if (name.isNotEmpty() && matchTextValue(name, pattern, exactOnly = false)) return pattern
    }
    return null
}

public fun matchesKeyword(text: String, keywords: List<String>): String? {
    val normalized = normalizeRuleList(keywords)
    if (normalized.isEmpty()) return null
    val lowerText = text.lowercase()

    for (kw in normalized) {
        if (kw.startsWith("/") && kw.lastIndexOf('/') > 0) {
            val lastSlash = kw.lastIndexOf('/')
            val body = kw.substring(1, lastSlash)
            val flags = kw.substring(lastSlash + 1).ifEmpty { "i" }
            val compiled = compileJsRegex(body, flags)
            if (compiled != null && compiled.test(text)) return kw
        }
        if (lowerText.contains(kw.lowercase())) return kw
    }
    return null
}

internal fun normalizeRuleList(patterns: List<String>): List<String> =
    patterns.map { it.jsTrim() }.filter { it.isNotEmpty() }

private fun extractEmailAddress(sender: String): String {
    val match = angleBracketAddressRegex.find(sender)
    return (match?.groupValues?.get(1) ?: sender).jsTrim().lowercase()
}

private fun extractDomain(address: String): String =
    if ('@' in address) address.substringAfter('@').substringBefore('@') else ""

private fun matchesWildcard(value: String, pattern: String): Boolean {
    if (value.isEmpty()) return false
    val regexPattern = buildString {
        append("(?u)\\A")
        for (ch in pattern) {
            when (ch) {
                '*' -> append("[^\\r\\n\\u2028\\u2029]*")
                in wildcardMetaChars -> append('\\').append(ch)
                else -> append(ch)
            }
        }
        append("\\z")
    }
    return Regex(regexPattern, RegexOption.IGNORE_CASE).containsMatchIn(value)
}

private fun matchEmailValue(
    address: String,
    domain: String,
    full: String,
    pattern: String,
    strictEmail: Boolean
): Boolean {
    val p = pattern.lowercase()
    if (p.isEmpty()) return false
    if (strictEmail && address.isEmpty()) return false
    if ('*' in p) {
        return if (strictEmail) {
            matchesWildcard(address, p)
        } else {
            matchesWildcard(address, p) || matchesWildcard(full, p)
        }
    }
    if (p.startsWith("@")) {
        return domain == p.drop(1) || address.endsWith(p)
    }
    if ('@' in p) {
        return if (strictEmail) {
            address == p
        } else {
            address == p || (full.isNotEmpty() && p in full)
        }
    }
    if (strictEmail) {
        return domain == p || domain.endsWith(".$p")
    }
    return domain == p || domain.endsWith(".$p") || (full.isNotEmpty() && p in full)
}

private fun matchHandleValue(handle: String, pattern: String): Boolean {
    if (handle.isEmpty()) return false
    val normalizedHandle = handle.lowercase().removePrefix("@")
    val normalizedPattern = pattern.lowercase().removePrefix("@")
    if (normalizedPattern.isEmpty()) return false
    if ('*' in normalizedPattern) {
        return matchesWildcard(normalizedHandle, normalizedPattern) ||
            matchesWildcard(handle.lowercase(), pattern.lowercase())
    }
    return normalizedHandle == normalizedPattern
}

private fun matchTextValue(value: String, pattern: String, exactOnly: Boolean): Boolean {
    if (value.isEmpty() || pattern.isEmpty()) return false
    val lowerVal = value.lowercase()
    val lowerPat = pattern.lowercase()
    if ('*' in lowerPat) return matchesWildcard(lowerVal, lowerPat)
    return if (exactOnly) lowerVal == lowerPat else lowerPat in lowerVal
}
