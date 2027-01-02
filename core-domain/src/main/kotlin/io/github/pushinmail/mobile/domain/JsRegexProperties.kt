package io.github.pushinmail.mobile.domain

private val generalCategories: Map<String, String> = listOf(
    "L Letter", "Lu Uppercase_Letter", "Ll Lowercase_Letter", "Lt Titlecase_Letter", "LC Cased_Letter",
    "Lm Modifier_Letter", "Lo Other_Letter", "M Mark Combining_Mark", "Mn Nonspacing_Mark", "Mc Spacing_Mark",
    "Me Enclosing_Mark", "N Number", "Nd Decimal_Number digit", "Nl Letter_Number", "No Other_Number",
    "P Punctuation punct", "Pc Connector_Punctuation", "Pd Dash_Punctuation", "Ps Open_Punctuation",
    "Pe Close_Punctuation", "Pi Initial_Punctuation", "Pf Final_Punctuation", "Po Other_Punctuation",
    "S Symbol", "Sm Math_Symbol", "Sc Currency_Symbol", "Sk Modifier_Symbol", "So Other_Symbol",
    "Z Separator", "Zs Space_Separator", "Zl Line_Separator", "Zp Paragraph_Separator",
    "C Other", "Cc Control cntrl", "Cf Format", "Cs Surrogate", "Co Private_Use", "Cn Unassigned"
).flatMap { line ->
    val names = line.split(' ')
    names.map { it to names.first() }
}.toMap()

private val binaryProperties: Map<String, String> = mapOf(
    "Alphabetic" to "IsAlphabetic",
    "Alpha" to "IsAlphabetic",
    "Lowercase" to "IsLowercase",
    "Lower" to "IsLowercase",
    "Uppercase" to "IsUppercase",
    "Upper" to "IsUppercase",
    "Emoji" to "IsEmoji",
    "Emoji_Presentation" to "IsEmoji_Presentation",
    "Extended_Pictographic" to "IsExtended_Pictographic",
    "Ideographic" to "IsIdeographic",
    "Ideo" to "IsIdeographic"
)

private val scriptKeys = setOf("Script", "sc", "Script_Extensions", "scx")
private val categoryKeys = setOf("General_Category", "gc")
private val scriptName = Regex("[A-Za-z]+(?:_[A-Za-z]+)*")

internal fun translateUnicodeProperty(name: String, negated: Boolean): String? {
    val escape = if (negated) "\\P" else "\\p"
    val key = name.substringBefore('=', missingDelimiterValue = "")
    val value = name.substringAfter('=')
    return when {
        key in scriptKeys -> if (scriptName.matches(value)) "$escape{script=$value}" else null
        key in categoryKeys -> generalCategories[value]?.let { "$escape{$it}" }
        key.isNotEmpty() -> null
        name == "ASCII" -> if (negated) "[^\\x{0}-\\x{7f}]" else "\\x{0}-\\x{7f}"
        name == "Any" -> if (negated) null else "\\x{0}-\\x{10ffff}"
        name == "White_Space" || name == "space" ->
            if (negated) "[^$UNICODE_WHITE_SPACE_CHARS]" else UNICODE_WHITE_SPACE_CHARS
        else -> (generalCategories[name] ?: binaryProperties[name])?.let { "$escape{$it}" }
    }
}

private const val UNICODE_WHITE_SPACE_CHARS =
    "\\x{9}-\\x{d}\\x{20}\\x{85}\\x{a0}\\x{1680}\\x{2000}-\\x{200a}\\x{2028}\\x{2029}\\x{202f}\\x{205f}\\x{3000}"
