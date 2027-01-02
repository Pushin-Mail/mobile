package io.github.pushinmail.mobile.domain

internal const val JS_ANY_CHARACTER = "[\\s\\S]"
internal const val JS_WORD_CHARS = "0-9A-Za-z_"
private const val V_MODE_SYNTAX = "()[]{}/-|"
private const val V_MODE_RESERVED_PAIRS = "&!#$%*+,.:;<=>?@^`~"
internal const val JS_WORD_END = "(?![$JS_WORD_CHARS])"

internal class UnsupportedJsRegex : RuntimeException()

internal sealed interface JsAtom {
    val text: String

    data class Single(override val text: String) : JsAtom
    data class Members(override val text: String) : JsAtom
}

internal class JsRegexCursor(private val source: String) {
    var position = 0
    val atEnd: Boolean get() = position >= source.length
    val current: Char get() = source.getOrNull(position) ?: throw UnsupportedJsRegex()

    fun peek(offset: Int): Char? = source.getOrNull(position + offset)

    fun startsWith(text: String): Boolean = source.startsWith(text, position)

    fun next(): Char = current.also { position++ }

    fun skip(text: String) {
        position += text.length
    }

    fun readUntil(end: Char): String {
        val close = source.indexOf(end, position)
        if (close < 0) throw UnsupportedJsRegex()
        return source.substring(position, close).also { position = close + 1 }
    }

    fun readHex(length: Int): Int? {
        val digits = source.substring(position, minOf(position + length, source.length))
        if (digits.length != length || !digits.all(::isHexDigit)) return null
        position += length
        return digits.toInt(16)
    }
}

internal class JsEscapeReader(private val cursor: JsRegexCursor, private val unicodeMode: Boolean) {
    fun read(): JsAtom {
        cursor.skip("\\")
        return when (val next = cursor.next()) {
            'd' -> JsAtom.Members("0-9")
            'D' -> JsAtom.Members("[^0-9]")
            'w' -> JsAtom.Members(JS_WORD_CHARS)
            'W' -> JsAtom.Members("[^$JS_WORD_CHARS]")
            's' -> JsAtom.Members(JS_SPACE_CHARS)
            'S' -> JsAtom.Members("[^$JS_SPACE_CHARS]")
            't' -> literal(0x09)
            'n' -> literal(0x0A)
            'v' -> literal(0x0B)
            'f' -> literal(0x0C)
            'r' -> literal(0x0D)
            '0' -> if (cursor.peek(0) in '0'..'9') throw UnsupportedJsRegex() else literal(0)
            'c' -> control()
            'x' -> cursor.readHex(2)?.let(::literal) ?: identity('x')
            'u' -> unicode()
            'p', 'P' -> if (unicodeMode) JsAtom.Members(property(negated = next == 'P')) else identity(next)
            else -> identity(next)
        }
    }

    private fun identity(char: Char): JsAtom {
        if (char in '1'..'9' || (unicodeMode && char !in "^$\\.*+?()[]{}|/-")) throw UnsupportedJsRegex()
        return literal(char.code)
    }

    private fun control(): JsAtom {
        val letter = cursor.peek(0)
        if (letter == null || letter !in 'a'..'z' && letter !in 'A'..'Z') throw UnsupportedJsRegex()
        return literal(cursor.next().code % 32)
    }

    private fun unicode(): JsAtom {
        if (unicodeMode && cursor.startsWith("{")) {
            cursor.skip("{")
            val digits = cursor.readUntil('}')
            val codePoint = digits.takeIf { it.all(::isHexDigit) }?.toIntOrNull(16)
            if (codePoint == null || codePoint > 0x10FFFF) throw UnsupportedJsRegex()
            return literal(codePoint)
        }
        val unit = cursor.readHex(4) ?: return identity('u')
        if (unit in 0xD800..0xDBFF && cursor.startsWith("\\u")) {
            val start = cursor.position
            cursor.skip("\\u")
            val low = cursor.readHex(4)
            if (low != null && low in 0xDC00..0xDFFF) {
                return literal(0x10000 + ((unit - 0xD800) shl 10) + (low - 0xDC00))
            }
            cursor.position = start
        }
        return literal(unit)
    }

    private fun property(negated: Boolean): String {
        if (!cursor.startsWith("{")) throw UnsupportedJsRegex()
        cursor.skip("{")
        return translateUnicodeProperty(cursor.readUntil('}'), negated) ?: throw UnsupportedJsRegex()
    }
}

internal class JsClassReader(
    private val cursor: JsRegexCursor,
    private val escapes: JsEscapeReader,
    private val unicodeMode: Boolean,
    private val vMode: Boolean
) {
    fun read(): String {
        cursor.skip("[")
        val negated = readNegation()
        val members = readMembers()
        return when {
            members.isEmpty() -> if (negated) JS_ANY_CHARACTER else "(?:(?!))"
            negated -> "(?:(?![$members])$JS_ANY_CHARACTER)"
            else -> "[$members]"
        }
    }

    private fun readNegation(): Boolean = cursor.startsWith("^").also { if (it) cursor.skip("^") }

    private fun readMembers(): String = buildString {
        while (cursor.current != ']') {
            if (vMode && cursor.startsWith("&&")) {
                cursor.skip("&&")
                append("&&")
                continue
            }
            if (vMode && cursor.startsWith("--")) throw UnsupportedJsRegex()
            val first = readAtom()
            append(first.text)
            if (!cursor.startsWith("-") || cursor.peek(1) == ']' || (vMode && cursor.peek(1) == '-')) continue
            cursor.skip("-")
            val last = readAtom()
            if (first is JsAtom.Single && last is JsAtom.Single) {
                append('-').append(last.text)
            } else {
                if (unicodeMode) throw UnsupportedJsRegex()
                append(literal('-'.code).text).append(last.text)
            }
        }
        cursor.skip("]")
    }

    private fun readAtom(): JsAtom {
        if (cursor.startsWith("\\b")) {
            cursor.skip("\\b")
            return literal(0x08)
        }
        if (cursor.current == '\\') return escapes.read()
        if (vMode && cursor.current == '[') return readNestedClass()
        val char = cursor.next()
        if (vMode && (char in V_MODE_SYNTAX || char in V_MODE_RESERVED_PAIRS && cursor.peek(0) == char)) throw UnsupportedJsRegex()
        val low = cursor.peek(0)
        if (char.isHighSurrogate() && low != null && low.isLowSurrogate()) {
            cursor.next()
            return JsAtom.Single("$char$low")
        }
        return literal(char.code)
    }

    private fun readNestedClass(): JsAtom {
        cursor.skip("[")
        val negated = readNegation()
        val members = readMembers()
        if (members.isEmpty()) throw UnsupportedJsRegex()
        return JsAtom.Members(if (negated) "[^$members]" else "[$members]")
    }
}

private fun literal(codePoint: Int): JsAtom.Single = JsAtom.Single("\\x{${codePoint.toString(16)}}")

private fun isHexDigit(char: Char): Boolean = char in '0'..'9' || char in 'a'..'f' || char in 'A'..'F'
