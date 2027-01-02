package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

private val validSourceKinds = setOf("email", "chat", "event", "notification")
private val validConversationTypes = setOf("email", "dm", "group", "channel", "broadcast")

private val styleTagRegex = Regex("<style[^>]*>[\\s\\S]*?</style>", RegexOption.IGNORE_CASE)
private val scriptTagRegex = Regex("<script[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE)
private val blockTagRegex = Regex("<(br|/p|/div|/li|/tr|/h[1-6])$JS_WORD_END[^>]*>", RegexOption.IGNORE_CASE)
private val anyTagRegex = Regex("<[^>]*>")
private val nbspRegex = Regex("&nbsp;", RegexOption.IGNORE_CASE)
private val ampRegex = Regex("&amp;", RegexOption.IGNORE_CASE)
private val ltRegex = Regex("&lt;", RegexOption.IGNORE_CASE)
private val gtRegex = Regex("&gt;", RegexOption.IGNORE_CASE)
private val quotRegex = Regex("&quot;", RegexOption.IGNORE_CASE)
private val aposRegex = Regex("&#39;")
private val hexEntityRegex = Regex("&#x([0-9a-fA-F]+);")
private val decEntityRegex = Regex("&#([0-9]+);")
private val whitespaceRegex = Regex("[$JS_SPACE_CHARS]+")

public fun stripHtml(html: String): String {
    if (html.isEmpty()) return ""
    return html
        .replace(styleTagRegex, " ")
        .replace(scriptTagRegex, " ")
        .replace(blockTagRegex, " ")
        .replace(anyTagRegex, " ")
        .replace(nbspRegex, " ")
        .replace(ampRegex, "&")
        .replace(ltRegex, "<")
        .replace(gtRegex, ">")
        .replace(quotRegex, "\"")
        .replace(aposRegex, "'")
        .replace(hexEntityRegex) { codePointToString(it.groupValues[1].toIntOrNull(16), it.value) }
        .replace(decEntityRegex) { codePointToString(it.groupValues[1].toIntOrNull(10), it.value) }
        .replace(whitespaceRegex, " ")
        .jsTrim()
}

private fun codePointToString(codePoint: Int?, fallback: String): String {
    if (codePoint == null || codePoint < 0 || codePoint > 0x10FFFF) return fallback
    if (codePoint <= 0xFFFF) return codePoint.toChar().toString()
    val offset = codePoint - 0x10000
    val high = (0xD800 + (offset shr 10)).toChar()
    val low = (0xDC00 + (offset and 0x3FF)).toChar()
    return charArrayOf(high, low).concatToString()
}

public fun normalizeEnvelope(
    raw: JsonObject,
    maxBodyLength: Int? = null,
    fallbackId: () -> String
): MessageEnvelope {
    val rawSource = raw["source"] as? JsonObject
    val rawKind = asString(rawSource?.get("kind")).lowercase()
    val kind = if (rawKind in validSourceKinds) rawKind else "email"
    val provider = asTruthyString(rawSource?.get("provider")).ifEmpty { kind }.jsTrim().ifEmpty { kind }
    val accountId = asTruthyString(raw["accountId"]).ifEmpty { "default" }.jsTrim().ifEmpty { "default" }
    val rawSubject = asString(raw["subject"]).jsTrim()
    val subject = if (kind == "email") rawSubject.ifEmpty { "(No Subject)" } else rawSubject
    val bodyHtml = asString(firstPresent(raw, "bodyHtml", "html"))
    val bodyText = normalizeBody(raw, bodyHtml, maxBodyLength)
    val messageId = firstTruthyString(raw, "messageId", "message_id").jsTrim()
    val id = asTruthyString(raw["id"]).ifEmpty { messageId }.jsTrim().ifEmpty { fallbackId() }
    val rawConversation = raw["conversation"] as? JsonObject
    val rawConvType = asString(rawConversation?.get("type")).lowercase()
    val convType = if (rawConvType in validConversationTypes) rawConvType else defaultConversationType(kind)
    val threadId = asString(raw["threadId"]).jsTrim()
    val convId = asTruthyString(rawConversation?.get("id"))
        .ifEmpty { asTruthyString(raw["threadId"]) }
        .ifEmpty { messageId }
        .ifEmpty { subject }
        .ifEmpty { "default" }
        .jsTrim()
        .ifEmpty { "default" }
    val convName = asTruthyString(rawConversation?.get("name")).ifEmpty { subject }.jsTrim()
    val rawSignals = raw["signals"] as? JsonObject
    val rawSender = firstPresent(raw, "sender", "from")

    return MessageEnvelope(
        id = id,
        messageId = messageId,
        source = MessageSource(kind = kind, provider = provider),
        accountId = accountId,
        conversation = Conversation(id = convId, type = convType, name = convName),
        threadId = threadId,
        inReplyTo = asString(raw["inReplyTo"]).jsTrim(),
        sender = parseSenderFromJson(rawSender),
        to = asString(raw["to"]).jsTrim(),
        cc = asString(raw["cc"]).jsTrim(),
        replyTo = asString(raw["replyTo"]).jsTrim(),
        subject = subject,
        headers = sanitizeHeaders(raw["headers"]),
        date = asString(raw["date"]).jsTrim(),
        labels = sanitizeStringList(raw["labels"]),
        bodyText = bodyText,
        bodyHtml = bodyHtml,
        quotedMessage = normalizeQuotedMessage(raw["quotedMessage"]),
        attachmentsMeta = sanitizeAttachments(raw["attachmentsMeta"]),
        signals = MessageSignals(
            isDirectMessage = rawSignals?.get("isDirectMessage")
                ?.takeUnless { it is JsonNull }
                ?.let { isTruthy(it) }
                ?: (convType == "dm"),
            mentionsMe = isTruthy(rawSignals?.get("mentionsMe")),
            isReplyToMe = isTruthy(rawSignals?.get("isReplyToMe")),
            isSystemEvent = isTruthy(rawSignals?.get("isSystemEvent")),
            attachmentTypes = sanitizeStringList(rawSignals?.get("attachmentTypes"))
        ),
        batchMode = when (asString(raw["batchMode"])) {
            "immediate" -> BatchMode.IMMEDIATE
            "buffered" -> BatchMode.BUFFERED
            else -> null
        }
    )
}

private fun normalizeBody(raw: JsonObject, bodyHtml: String, maxBodyLength: Int?): String {
    val candidate = firstPresent(raw, "bodyText", "body", "text")
    val text = if (candidate != null) {
        asString(candidate)
    } else if (bodyHtml.isNotEmpty()) {
        stripHtml(bodyHtml)
    } else {
        ""
    }
    return if (maxBodyLength != null && maxBodyLength > 0) text.take(maxBodyLength) else text
}

private fun defaultConversationType(kind: String): String = when (kind) {
    "email" -> "email"
    "chat" -> "dm"
    else -> "broadcast"
}

private fun parseSenderFromJson(rawSender: JsonElement?): SenderIdentity {
    if (rawSender is JsonObject) {
        return SenderIdentity(
            id = asString(rawSender["id"]).jsTrim(),
            handle = asString(rawSender["handle"]).jsTrim(),
            displayName = asString(firstPresent(rawSender, "displayName", "name")).jsTrim(),
            address = asString(firstPresent(rawSender, "address", "email")).jsTrim()
        )
    }
    return parseSenderIdentity(asString(rawSender))
}

private fun normalizeQuotedMessage(raw: JsonElement?): QuotedMessage? {
    if (raw == null || raw is JsonNull) return null
    if (raw is JsonPrimitive && raw.isString) {
        val text = raw.content.jsTrim()
        return if (text.isEmpty()) null else QuotedMessage(sender = "", text = text, messageId = "")
    }
    if (raw !is JsonObject) return null
    val text = asString(firstPresent(raw, "text", "bodyText", "body")).jsTrim()
    val rawSender = firstPresent(raw, "sender", "from")
    val messageId = asString(firstPresent(raw, "messageId", "id")).jsTrim()
    if (text.isEmpty() && messageId.isEmpty()) return null
    val senderLabel = when {
        !isTruthy(rawSender) -> ""
        rawSender is JsonObject -> formatSender(
            SenderIdentity(
                id = asString(rawSender["id"]),
                handle = asString(rawSender["handle"]),
                displayName = asString(rawSender["displayName"]),
                address = asString(rawSender["address"])
            )
        )
        else -> asString(rawSender).jsTrim().ifEmpty { formatSender(SenderIdentity()) }
    }
    return QuotedMessage(sender = senderLabel, text = text, messageId = messageId)
}

private fun sanitizeHeaders(element: JsonElement?): Map<String, String> {
    val obj = element as? JsonObject ?: return emptyMap()
    val out = LinkedHashMap<String, String>()
    for ((key, value) in obj) {
        if (value is JsonPrimitive && value !is JsonNull) {
            out[key] = value.content
        }
    }
    return out
}

private fun sanitizeAttachments(element: JsonElement?): List<AttachmentMeta> {
    val array = element as? JsonArray ?: return emptyList()
    return array.mapNotNull { item ->
        val obj = item as? JsonObject ?: return@mapNotNull null
        AttachmentMeta(
            name = firstTruthyString(obj, "name", "filename").jsTrim(),
            mimeType = firstTruthyString(obj, "mimeType", "contentType", "type").jsTrim(),
            durationSec = parseFiniteNumber(firstPresent(obj, "durationSec", "duration")),
            sizeBytes = parseFiniteNumber(firstPresent(obj, "sizeBytes", "size"))
        )
    }
}

private fun sanitizeStringList(element: JsonElement?): List<String> {
    val array = element as? JsonArray ?: return emptyList()
    return array.map { asString(it).jsTrim() }.filter { it.isNotEmpty() }
}

private fun parseFiniteNumber(element: JsonElement?): Double? {
    if (element !is JsonPrimitive || element is JsonNull) return null
    if (element.booleanOrNull != null) return null
    val raw = element.content
    if (element.isString && raw.jsTrim().isEmpty()) return null
    return raw.jsTrim().toDoubleOrNull()?.takeIf { it.isFinite() }
}

private fun firstPresent(obj: JsonObject, vararg keys: String): JsonElement? {
    for (key in keys) {
        val value = obj[key]
        if (value != null && value !is JsonNull) return value
    }
    return null
}

private fun firstTruthyString(obj: JsonObject, vararg keys: String): String {
    for (key in keys) {
        val value = asTruthyString(obj[key])
        if (value.isNotEmpty()) return value
    }
    return asString(obj[keys.last()])
}

private fun asString(element: JsonElement?): String {
    if (element !is JsonPrimitive || element is JsonNull) return ""
    return element.content
}

private fun asTruthyString(element: JsonElement?): String {
    if (!isTruthy(element)) return ""
    return asString(element)
}

private fun isTruthy(element: JsonElement?): Boolean {
    if (element == null || element is JsonNull) return false
    if (element !is JsonPrimitive) return true
    if (element.isString) return element.content.isNotEmpty()
    element.booleanOrNull?.let { return it }
    val num = element.content.toDoubleOrNull() ?: return false
    return num != 0.0 && !num.isNaN()
}
