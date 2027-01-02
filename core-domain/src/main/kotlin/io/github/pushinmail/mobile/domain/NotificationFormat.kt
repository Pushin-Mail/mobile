package io.github.pushinmail.mobile.domain

private const val ELLIPSIS: String = "\u2026"
private const val ELLIPSIS_UTF8_BYTES: Int = 3

private val angleAddressPattern = Regex("^(.*?)<([^>]*)>")
private val surroundingQuotesPattern = Regex("^[\"']+|[\"']+$")

public data class EmailTitlePayload(
    val sender: String = "",
    val subject: String = "",
    val title: String = ""
)

public data class NotificationMetadataPayload(
    val sender: String = "",
    val to: String = ""
)

public data class NotificationFooterPayload(
    val reason: String = "",
    val accountType: String = "",
    val includeReason: Boolean = true,
    val includeAccountType: Boolean = true
)

public fun utf8ByteLength(text: String): Int {
    var total = 0
    var index = 0
    while (index < text.length) {
        val ch = text[index]
        when {
            ch.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate() -> {
                total += 4
                index += 2
            }
            ch.code <= 0x7F -> {
                total += 1
                index += 1
            }
            ch.code <= 0x7FF -> {
                total += 2
                index += 1
            }
            else -> {
                total += 3
                index += 1
            }
        }
    }
    return total
}

public fun truncateText(text: String, maxLength: Int): String {
    if (maxLength <= 0) return ""
    if (text.length <= maxLength) return text
    if (maxLength == 1) return ELLIPSIS
    val budget = maxLength - 1
    val out = StringBuilder(maxLength)
    var index = 0
    while (index < text.length) {
        val step = codePointStep(text, index)
        if (out.length + step > budget) break
        out.append(text, index, index + step)
        index += step
    }
    out.append(ELLIPSIS)
    return out.toString()
}

public fun truncateUtf8Bytes(text: String, maxBytes: Int): String {
    if (maxBytes <= 0) return ""
    if (utf8ByteLength(text) <= maxBytes) return text
    if (maxBytes < ELLIPSIS_UTF8_BYTES) return ""
    if (maxBytes == ELLIPSIS_UTF8_BYTES) return ELLIPSIS
    val budget = maxBytes - ELLIPSIS_UTF8_BYTES
    val out = StringBuilder()
    var used = 0
    var index = 0
    while (index < text.length) {
        val step = codePointStep(text, index)
        val chBytes = utf8UnitBytes(text, index, step)
        if (used + chBytes > budget) break
        out.append(text, index, index + step)
        used += chBytes
        index += step
    }
    out.append(ELLIPSIS)
    return out.toString()
}

public fun escapeMarkup(text: String): String {
    val out = StringBuilder(text.length)
    for (ch in text) {
        when (ch) {
            '&' -> out.append("&amp;")
            '<' -> out.append("&lt;")
            '>' -> out.append("&gt;")
            else -> out.append(ch)
        }
    }
    return out.toString()
}

public fun escapeMarkupBounded(text: String, maxLength: Int): String {
    val full = escapeMarkup(text)
    if (maxLength <= 0) return ""
    if (full.length <= maxLength) return full
    if (maxLength == 1) return ELLIPSIS
    val budget = maxLength - 1
    val out = StringBuilder(maxLength)
    var index = 0
    while (index < text.length) {
        val step = codePointStep(text, index)
        val escaped = if (step == 1) {
            when (text[index]) {
                '&' -> "&amp;"
                '<' -> "&lt;"
                '>' -> "&gt;"
                else -> null
            }
        } else {
            null
        }
        val additionLength = escaped?.length ?: step
        if (out.length + additionLength > budget) break
        if (escaped != null) {
            out.append(escaped)
        } else {
            out.append(text, index, index + step)
        }
        index += step
    }
    out.append(ELLIPSIS)
    return out.toString()
}

public fun formatShortSender(sender: String): String {
    val raw = sender.jsTrim()
    if (raw.isEmpty() || raw.equals("unknown sender", ignoreCase = true)) return ""
    val angleMatch = angleAddressPattern.find(raw)
    if (angleMatch != null) {
        val displayName = surroundingQuotesPattern.replace(angleMatch.groupValues[1].jsTrim(), "").jsTrim()
        val address = angleMatch.groupValues[2].jsTrim()
        val candidate = displayName.ifEmpty { address }
        return if (candidate.equals("unknown sender", ignoreCase = true)) "" else candidate
    }
    return raw
}

public fun buildEmailTitle(payload: EmailTitlePayload, maxLength: Int = 120): String {
    val shortSender = formatShortSender(payload.sender)
    val subject = payload.subject.ifEmpty { payload.title }.ifEmpty { "Email Alert" }.jsTrim().ifEmpty { "Email Alert" }
    val combined = if (shortSender.isNotEmpty()) "$shortSender \u2014 $subject" else subject
    return truncateText(combined, maxLength)
}

public fun buildMetadataLines(payload: NotificationMetadataPayload): List<String> = buildList {
    val sender = payload.sender.jsTrim()
    val to = payload.to.jsTrim()
    if (sender.isNotEmpty()) add("From: $sender")
    if (to.isNotEmpty()) add("To: $to")
}

public fun buildFooterLines(payload: NotificationFooterPayload): List<String> = buildList {
    val reason = payload.reason.jsTrim()
    val accountType = payload.accountType.jsTrim()
    if (payload.includeReason && reason.isNotEmpty()) add("Reason: $reason")
    if (payload.includeAccountType && accountType.isNotEmpty()) add("Type: $accountType")
}

public fun composeBoundedMessage(
    header: String = "",
    body: String = "",
    footer: String = "",
    maxLength: Int? = null,
    maxBytes: Int? = null
): String {
    val cleanHeader = header.jsTrim()
    val cleanBody = body.jsTrim().ifEmpty { "(No message body)" }
    val cleanFooter = footer.jsTrim()
    val combined = listOf(cleanHeader, cleanBody, cleanFooter).filter { it.isNotEmpty() }.joinToString("\n\n")
    val fitsLength = maxLength == null || combined.length <= maxLength
    val fitsBytes = maxBytes == null || utf8ByteLength(combined) <= maxBytes
    if (fitsLength && fitsBytes) return combined

    val prefix = if (cleanHeader.isNotEmpty()) "$cleanHeader\n\n" else ""
    val suffix = if (cleanFooter.isNotEmpty()) "\n\n$cleanFooter" else ""
    val charBudget = maxLength?.let { it.toLong() - prefix.length.toLong() - suffix.length.toLong() }
    val byteBudget = maxBytes?.let { it.toLong() - utf8ByteLength(prefix).toLong() - utf8ByteLength(suffix).toLong() }

    if ((charBudget != null && charBudget < 1L) || (byteBudget != null && byteBudget < ELLIPSIS_UTF8_BYTES.toLong())) {
        var fallback = if (maxLength != null) truncateText(combined, maxLength) else combined
        if (maxBytes != null) fallback = truncateUtf8Bytes(fallback, maxBytes)
        return fallback
    }

    var boundedBody = if (charBudget != null) {
        truncateText(cleanBody, charBudget.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    } else {
        cleanBody
    }
    if (byteBudget != null) {
        boundedBody = truncateUtf8Bytes(boundedBody, byteBudget.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
    }
    return "$prefix$boundedBody$suffix"
}

private fun codePointStep(text: String, index: Int): Int =
    if (text[index].isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) 2 else 1

private fun utf8UnitBytes(text: String, index: Int, step: Int): Int {
    if (step == 2) return 4
    val code = text[index].code
    return when {
        code <= 0x7F -> 1
        code <= 0x7FF -> 2
        else -> 3
    }
}
