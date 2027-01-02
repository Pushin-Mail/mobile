package io.github.pushinmail.mobile.domain

internal const val MAX_REGEX_INPUT_LENGTH: Int = 8_192

private const val JS_DOT_WITHOUT_S = "[^\\r\\n\\u2028\\u2029]"
private const val JS_MULTILINE_START = "(?:(?<=[\\r\\n\\u2028\\u2029])|\\A)"
private const val JS_MULTILINE_END = "(?=[\\r\\n\\u2028\\u2029]|\\z)"
private const val JS_WORD_BOUNDARY =
    "(?:(?<=[$JS_WORD_CHARS])(?![$JS_WORD_CHARS])|(?<![$JS_WORD_CHARS])(?=[$JS_WORD_CHARS]))"
private const val JS_NOT_WORD_BOUNDARY =
    "(?:(?<=[$JS_WORD_CHARS])(?=[$JS_WORD_CHARS])|(?<![$JS_WORD_CHARS])(?![$JS_WORD_CHARS]))"
private const val VALID_JS_FLAGS = "dgimsuvy"
private const val MAX_LOOKBEHIND_REPEAT = 255

internal data class CompiledJsRegex(val regex: Regex, val sticky: Boolean) {
    fun test(input: String): Boolean {
        val bounded = if (input.length > MAX_REGEX_INPUT_LENGTH) input.substring(0, MAX_REGEX_INPUT_LENGTH) else input
        return try {
            if (sticky) regex.matchAt(bounded, 0) != null else regex.containsMatchIn(bounded)
        } catch (_: Error) {
            false
        }
    }
}

internal data class TranslatedJsRegex(val pattern: String, val options: Set<RegexOption>, val sticky: Boolean)

internal fun compileJsRegex(body: String, flags: String): CompiledJsRegex? {
    val translated = translateJsRegex(body, flags) ?: return null
    return try {
        CompiledJsRegex(Regex(translated.pattern, translated.options), translated.sticky)
    } catch (_: RuntimeException) {
        null
    }
}

internal fun translateJsRegex(body: String, flags: String): TranslatedJsRegex? {
    val seen = mutableSetOf<Char>()
    for (flag in flags) {
        if (flag !in VALID_JS_FLAGS || !seen.add(flag)) return null
    }
    if ('u' in seen && 'v' in seen) return null
    val translated = try {
        JsRegexTranslator(
            source = body,
            multiline = 'm' in seen,
            dotAll = 's' in seen,
            unicodeMode = 'u' in seen || 'v' in seen,
            vMode = 'v' in seen
        ).translate()
    } catch (_: UnsupportedJsRegex) {
        return null
    }
    val ignoreCase = 'i' in seen
    return TranslatedJsRegex(
        pattern = if (ignoreCase) "(?u)$translated" else translated,
        options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet(),
        sticky = 'y' in seen
    )
}

private data class JsGroup(val inLookbehind: Boolean, val canRepeat: Boolean = true, val closing: String = ")")

private class JsRegexTranslator(
    private val source: String,
    private val multiline: Boolean,
    private val dotAll: Boolean,
    private val unicodeMode: Boolean,
    vMode: Boolean
) {
    private val cursor = JsRegexCursor(source)
    private val escapes = JsEscapeReader(cursor, unicodeMode)
    private val classes = JsClassReader(cursor, escapes, unicodeMode, vMode)
    private val out = StringBuilder()
    private val groupNames = mutableMapOf<String, String>()
    private val groups = ArrayDeque<JsGroup>()
    private var canRepeat = false
    private val hasNamedGroups = Regex("\\(\\?<[^=!]").containsMatchIn(source)

    fun translate(): String {
        while (!cursor.atEnd) {
            when (cursor.current) {
                '\\' -> escape()
                '[' -> append(classes.read())
                '(' -> openGroup()
                ')' -> {
                    val group = groups.removeLastOrNull() ?: throw UnsupportedJsRegex()
                    emit(group.closing, group.canRepeat)
                }
                '^' -> emit(if (multiline) JS_MULTILINE_START else "\\A", repeatable = false)
                '$' -> emit(if (multiline) JS_MULTILINE_END else "\\z", repeatable = false)
                '|' -> emit("|", repeatable = false)
                '.' -> emit(if (dotAll) JS_ANY_CHARACTER else JS_DOT_WITHOUT_S)
                '*', '+', '?' -> quantifier(cursor.next().toString())
                '{' -> braces()
                '}', ']' -> {
                    if (unicodeMode) throw UnsupportedJsRegex()
                    append("\\${cursor.next()}")
                }
                else -> append(cursor.next().toString())
            }
        }
        return out.toString()
    }

    private fun emit(text: String, repeatable: Boolean = true) {
        cursor.next()
        append(text, repeatable)
    }

    private fun append(text: String, repeatable: Boolean = true) {
        out.append(text)
        canRepeat = repeatable
    }

    private fun quantifier(text: String) {
        if (!canRepeat) throw UnsupportedJsRegex()
        append(if (groups.lastOrNull()?.inLookbehind == true) boundForLookbehind(text) else text, repeatable = false)
        if (cursor.atEnd) return
        if (cursor.current == '+') throw UnsupportedJsRegex()
        if (cursor.current == '?') out.append(cursor.next())
    }

    private fun boundForLookbehind(text: String): String = when {
        text == "*" -> "{0,$MAX_LOOKBEHIND_REPEAT}"
        text == "+" -> "{1,$MAX_LOOKBEHIND_REPEAT}"
        text.endsWith(",}") -> {
            val minimum = text.substring(1, text.length - 2).toIntOrNull() ?: throw UnsupportedJsRegex()
            "{$minimum,${maxOf(minimum, MAX_LOOKBEHIND_REPEAT)}}"
        }
        else -> text
    }

    private fun braces() {
        val match = quantifierPattern.matchAt(source, cursor.position)
        if (match != null) {
            cursor.position = match.range.last + 1
            quantifier(match.value)
        } else {
            if (unicodeMode) throw UnsupportedJsRegex()
            emit("\\{")
        }
    }

    private fun openGroup() {
        val inherited = groups.lastOrNull()?.inLookbehind == true
        val opening = listOf("(?<=", "(?<!", "(?:", "(?=", "(?!").firstOrNull(cursor::startsWith)
        when {
            opening != null -> {
                cursor.skip(opening)
                val looksBehind = opening.startsWith("(?<")
                val looksAhead = opening == "(?=" || opening == "(?!"
                out.append(if (looksAhead) "(?:$opening" else opening)
                groups.addLast(
                    JsGroup(
                        inLookbehind = inherited || looksBehind,
                        canRepeat = !looksBehind && !(looksAhead && unicodeMode),
                        closing = if (looksAhead) "))" else ")"
                    )
                )
            }
            cursor.startsWith("(?<") -> {
                cursor.skip("(?<")
                val name = cursor.readUntil('>')
                if (name.isEmpty() || name in groupNames) throw UnsupportedJsRegex()
                val safeName = "g${groupNames.size}"
                groupNames[name] = safeName
                out.append("(?<").append(safeName).append('>')
                groups.addLast(JsGroup(inherited))
            }
            cursor.startsWith("(?") -> throw UnsupportedJsRegex()
            else -> {
                emit("(")
                groups.addLast(JsGroup(inherited))
            }
        }
        canRepeat = false
    }

    private fun escape() {
        when (val next = cursor.peek(1) ?: throw UnsupportedJsRegex()) {
            'b', 'B' -> {
                cursor.skip("\\$next")
                append(if (next == 'b') JS_WORD_BOUNDARY else JS_NOT_WORD_BOUNDARY, repeatable = false)
            }
            in '1'..'9' -> {
                cursor.skip("\\$next")
                append("(?:\\$next)")
                if (!cursor.atEnd && cursor.current in '0'..'9') throw UnsupportedJsRegex()
            }
            'k' -> namedBackreference()
            else -> append(
                when (val atom = escapes.read()) {
                    is JsAtom.Single -> atom.text
                    is JsAtom.Members -> "[${atom.text}]"
                }
            )
        }
    }

    private fun namedBackreference() {
        cursor.skip("\\k")
        if (!hasNamedGroups && !unicodeMode) {
            append("k")
            return
        }
        if (!cursor.startsWith("<")) throw UnsupportedJsRegex()
        cursor.skip("<")
        val safeName = groupNames[cursor.readUntil('>')] ?: throw UnsupportedJsRegex()
        append("\\k<$safeName>")
    }

    private companion object {
        val quantifierPattern = Regex("\\{[0-9]+(?:,[0-9]*)?\\}")
    }
}
