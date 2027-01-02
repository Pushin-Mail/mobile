package io.github.pushinmail.mobile.domain

import kotlinx.serialization.Serializable

public const val MAX_AUTOCONFIG_XML_BYTES: Int = 65_536
private const val MAX_XML_DEPTH: Int = 64

private val domainLabelPattern = Regex(
    "^(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$",
    RegexOption.IGNORE_CASE
)
private val ipv4Pattern = Regex("^[0-9]{1,3}(?:\\.[0-9]{1,3}){3}$")
private val forbiddenDeclarationPattern = Regex("<!(?:DOCTYPE|ENTITY)$JS_WORD_END", RegexOption.IGNORE_CASE)

@Serializable
public data class AutoconfigImapResult(
    val protocol: String = "imap",
    val host: String,
    val port: Int,
    val tls: Boolean,
    val starttls: Boolean,
    val authentication: String
)

public fun isSafePublicDomain(domain: String): Boolean {
    val normalized = domain.jsTrim().lowercase()
    if (normalized.isEmpty() || normalized.length > 253) return false
    if (normalized == "localhost" || normalized.endsWith(".localhost") || normalized.endsWith(".local")) return false
    if (ipv4Pattern.matches(normalized) || ':' in normalized) return false
    return domainLabelPattern.matches(normalized)
}

public fun parseAutoconfigXml(xmlText: String): AutoconfigImapResult? {
    if (xmlText.isEmpty() || xmlText.length > MAX_AUTOCONFIG_XML_BYTES) return null
    if (utf8ByteLength(xmlText) > MAX_AUTOCONFIG_XML_BYTES) return null
    if (forbiddenDeclarationPattern.containsMatchIn(xmlText)) return null
    return AutoconfigXmlScanner(xmlText).scan()
}

private class AutoconfigXmlScanner(private val text: String) {
    private var position = 0
    private var sawClientConfig = false
    private var sawEmailProvider = false
    private val openTags = mutableListOf<String>()
    private var inImapIncomingServer = false
    private var imapServerDepth = -1
    private var currentFieldTag: String? = null
    private var currentFieldStart = 0
    private var currentFieldClean = false
    private var host = ""
    private var portText = ""
    private var socketTypeText = ""
    private var authText = ""
    private var firstValid: AutoconfigImapResult? = null

    fun scan(): AutoconfigImapResult? {
        while (position < text.length) {
            val tagStart = text.indexOf('<', position)
            if (tagStart < 0) break
            position = tagStart
            if (!advancePastMarkup()) return null
        }
        return if (sawClientConfig && sawEmailProvider) firstValid else null
    }

    private fun advancePastMarkup(): Boolean {
        if (currentFieldTag != null && !text.startsWith("</", position)) {
            currentFieldClean = false
        }
        return when {
            text.startsWith("<!--", position) -> {
                val end = text.indexOf("-->", position + 4)
                if (end < 0) false else {
                    position = end + 3
                    true
                }
            }
            text.startsWith("<![CDATA[", position) -> {
                val end = text.indexOf("]]>", position + 9)
                if (end < 0) false else {
                    position = end + 3
                    true
                }
            }
            text.startsWith("<?", position) -> {
                val end = text.indexOf("?>", position + 2)
                if (end < 0) false else {
                    position = end + 2
                    true
                }
            }
            text.startsWith("<!", position) -> {
                val end = findTagEnd(position + 2)
                if (end < 0) false else {
                    position = end + 1
                    true
                }
            }
            text.startsWith("</", position) -> parseClosingTag()
            else -> parseOpeningTag()
        }
    }

    private fun parseOpeningTag(): Boolean {
        val tagStart = position
        val nameStart = tagStart + 1
        var cursor = nameStart
        while (cursor < text.length && isTagNameChar(text[cursor])) cursor++
        if (cursor == nameStart) return false
        val tagName = text.substring(nameStart, cursor).lowercase()
        val tagEnd = findTagEnd(cursor)
        if (tagEnd < 0) return false
        val selfClosing = tagEnd > cursor && text[tagEnd - 1] == '/'
        val attrEnd = if (selfClosing) tagEnd - 1 else tagEnd
        val attributes = if (attrEnd > cursor) parseAttributes(text.substring(cursor, attrEnd)) else emptyMap()
        position = tagEnd + 1

        if (tagName == "clientconfig") sawClientConfig = true
        if (tagName == "emailprovider") sawEmailProvider = true
        if (selfClosing) return true

        if (openTags.size >= MAX_XML_DEPTH) return false
        openTags.add(tagName)

        if (!inImapIncomingServer && tagName == "incomingserver" && attributes["type"]?.lowercase() == "imap") {
            inImapIncomingServer = true
            imapServerDepth = openTags.size
            host = ""
            portText = ""
            socketTypeText = ""
            authText = ""
            currentFieldTag = null
        } else if (inImapIncomingServer && openTags.size == imapServerDepth + 1 && tagName in imapFieldTags) {
            currentFieldTag = tagName
            currentFieldStart = position
            currentFieldClean = true
        } else if (currentFieldTag != null) {
            currentFieldClean = false
        }
        return true
    }

    private fun parseClosingTag(): Boolean {
        val nameStart = position + 2
        var cursor = nameStart
        while (cursor < text.length && isTagNameChar(text[cursor])) cursor++
        if (cursor == nameStart) return false
        val tagName = text.substring(nameStart, cursor).lowercase()
        val tagEnd = findTagEnd(cursor)
        if (tagEnd < 0) return false
        val closingStart = position
        position = tagEnd + 1

        val activeField = currentFieldTag
        if (activeField != null && tagName == activeField && openTags.size == imapServerDepth + 1) {
            if (currentFieldClean) {
                val value = text.substring(currentFieldStart, closingStart).jsTrim()
                if (value.isNotEmpty()) assignField(activeField, value)
            }
            currentFieldTag = null
        }

        if (openTags.isEmpty() || openTags.last() != tagName) return false
        if (inImapIncomingServer && openTags.size == imapServerDepth && tagName == "incomingserver") {
            if (firstValid == null) firstValid = buildValidatedResult()
            inImapIncomingServer = false
            imapServerDepth = -1
            currentFieldTag = null
        }
        openTags.removeAt(openTags.lastIndex)
        return true
    }

    private fun assignField(field: String, value: String) {
        when (field) {
            "hostname" -> if (host.isEmpty()) host = value.lowercase()
            "port" -> if (portText.isEmpty()) portText = value
            "sockettype" -> if (socketTypeText.isEmpty()) socketTypeText = value.uppercase()
            "authentication" -> if (authText.isEmpty()) authText = value.lowercase()
        }
    }

    private fun buildValidatedResult(): AutoconfigImapResult? {
        if (!isSafePublicDomain(host)) return null
        val port = portText.toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        if (socketTypeText != "SSL" && socketTypeText != "STARTTLS") return null
        return AutoconfigImapResult(
            protocol = "imap",
            host = host,
            port = port,
            tls = socketTypeText == "SSL",
            starttls = socketTypeText == "STARTTLS",
            authentication = authText.ifEmpty { "password-cleartext" }
        )
    }

    private fun findTagEnd(from: Int): Int {
        var cursor = from
        var quote: Char? = null
        while (cursor < text.length) {
            val ch = text[cursor]
            when {
                quote != null -> if (ch == quote) quote = null
                ch == '"' || ch == '\'' -> quote = ch
                ch == '>' -> return cursor
            }
            cursor++
        }
        return -1
    }

    private fun parseAttributes(raw: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        var cursor = 0
        while (cursor < raw.length) {
            while (cursor < raw.length && raw[cursor].isWhitespace()) cursor++
            val nameStart = cursor
            while (cursor < raw.length && isTagNameChar(raw[cursor])) cursor++
            if (cursor == nameStart) {
                cursor++
                continue
            }
            val name = raw.substring(nameStart, cursor).lowercase()
            while (cursor < raw.length && raw[cursor].isWhitespace()) cursor++
            if (cursor >= raw.length || raw[cursor] != '=') continue
            cursor++
            while (cursor < raw.length && raw[cursor].isWhitespace()) cursor++
            if (cursor >= raw.length) break
            val quote = raw[cursor]
            if (quote != '"' && quote != '\'') continue
            cursor++
            val valueStart = cursor
            val valueEnd = raw.indexOf(quote, cursor)
            if (valueEnd < 0) break
            result[name] = raw.substring(valueStart, valueEnd)
            cursor = valueEnd + 1
        }
        return result
    }

    private fun isTagNameChar(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == ':' || ch == '.'

    private companion object {
        val imapFieldTags = setOf("hostname", "port", "sockettype", "authentication")
    }
}
