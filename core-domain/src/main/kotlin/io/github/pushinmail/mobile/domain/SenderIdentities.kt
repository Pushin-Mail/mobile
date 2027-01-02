package io.github.pushinmail.mobile.domain

private val addressInBrackets = Regex("^(.*?)<([^>]*)>$")

public fun parseSenderIdentity(raw: String): SenderIdentity {
    val trimmed = raw.trim()
    val bracketed = addressInBrackets.find(trimmed)
    return when {
        trimmed.isEmpty() -> SenderIdentity()
        bracketed != null -> SenderIdentity(
            displayName = bracketed.groupValues[1].trim(),
            address = bracketed.groupValues[2].trim()
        )
        trimmed.startsWith("@") && '.' !in trimmed.drop(1) -> SenderIdentity(handle = trimmed)
        '@' in trimmed -> SenderIdentity(address = trimmed)
        else -> SenderIdentity(displayName = trimmed)
    }
}

public fun formatSender(sender: SenderIdentity): String {
    val name = sender.displayName.trim()
    val address = sender.address.trim()
    val handle = sender.handle.trim()
    return when {
        name.isNotEmpty() && address.isNotEmpty() -> "$name <$address>"
        address.isNotEmpty() -> address
        name.isNotEmpty() && handle.isNotEmpty() -> "$name ($handle)"
        else -> listOf(name, handle, sender.id.trim()).firstOrNull { it.isNotEmpty() } ?: "Unknown Sender"
    }
}
