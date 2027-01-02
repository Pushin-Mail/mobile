package io.github.pushinmail.mobile.domain

private val addressInBrackets = Regex("^(.*?)<([^>]*)>$")

public fun parseSenderIdentity(raw: String): SenderIdentity {
    val trimmed = raw.jsTrim()
    val bracketed = addressInBrackets.find(trimmed)
    return when {
        trimmed.isEmpty() -> SenderIdentity()
        bracketed != null -> SenderIdentity(
            displayName = bracketed.groupValues[1].jsTrim(),
            address = bracketed.groupValues[2].jsTrim()
        )
        trimmed.startsWith("@") && '.' !in trimmed.drop(1) -> SenderIdentity(handle = trimmed)
        '@' in trimmed -> SenderIdentity(address = trimmed)
        else -> SenderIdentity(displayName = trimmed)
    }
}

public fun formatSender(sender: SenderIdentity): String {
    val name = sender.displayName.jsTrim()
    val address = sender.address.jsTrim()
    val handle = sender.handle.jsTrim()
    return when {
        name.isNotEmpty() && address.isNotEmpty() -> "$name <$address>"
        address.isNotEmpty() -> address
        name.isNotEmpty() && handle.isNotEmpty() -> "$name ($handle)"
        else -> listOf(name, handle, sender.id.jsTrim()).firstOrNull { it.isNotEmpty() } ?: "Unknown Sender"
    }
}
