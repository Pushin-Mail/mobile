package io.github.pushinmail.mobile.domain

internal const val JS_SPACE_CHARS =
    "\\x{20}\\t\\n\\r\\x{b}\\x{c}\\x{a0}\\x{1680}\\x{2000}-\\x{200a}\\x{2028}\\x{2029}\\x{202f}\\x{205f}\\x{3000}\\x{feff}"

internal fun String.jsTrim(): String = trim { char ->
    when (char) {
        in '\t'..'\r', ' ', '\u00A0', '\u1680', in '\u2000'..'\u200A', '\u2028', '\u2029',
        '\u202F', '\u205F', '\u3000', '\uFEFF' -> true
        else -> false
    }
}

internal fun formatJsNumber(value: Double): String {
    if (value == 0.0) return "0"
    val text = value.toString().removeSuffix(".0")
    val exponentStart = text.indexOf('E')
    if (exponentStart < 0) return text
    val exponent = text.substring(exponentStart + 1).toInt()
    val sign = if (text.startsWith("-")) "-" else ""
    val mantissa = text.substring(0, exponentStart).removePrefix("-")
    val digits = mantissa.replace(".", "").trimEnd('0')
    return sign + when {
        exponent >= 21 || exponent < -6 -> {
            val scaled = if (digits.length > 1) "${digits.first()}.${digits.drop(1)}" else digits
            "${scaled}e${if (exponent > 0) "+" else ""}$exponent"
        }
        exponent < 0 -> "0." + "0".repeat(-exponent - 1) + digits
        digits.length <= exponent + 1 -> digits.padEnd(exponent + 1, '0')
        else -> digits.take(exponent + 1) + "." + digits.drop(exponent + 1)
    }
}
