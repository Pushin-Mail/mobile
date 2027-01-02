package io.github.pushinmail.mobile.connectors.companion

import java.security.SecureRandom

class PushServer private constructor(val origin: String, private val auth: String?) {
    val host: String get() = origin.removePrefix("https://")

    fun newTopicUrl(random: SecureRandom = SecureRandom()): String {
        val name = buildString(TOPIC_RANDOM_LENGTH) {
            repeat(TOPIC_RANDOM_LENGTH) { append(TOPIC_ALPHABET[random.nextInt(TOPIC_ALPHABET.length)]) }
        }
        return "$origin/$TOPIC_PREFIX$name" + auth?.let { "?auth=$it" }.orEmpty()
    }

    override fun toString(): String = "PushServer($origin)"

    companion object {
        val default = PushServer("https://ntfy.sh", auth = null)

        fun fromHint(hint: String): PushServer? {
            val uri = parseUri(hint) ?: return null
            val origin = httpsOrigin(uri) ?: return null
            val auth = uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("auth=") }?.removePrefix("auth=")
            return if (auth == null || authPattern.matches(auth)) PushServer(origin, auth) else null
        }

        private const val TOPIC_PREFIX = "up"
        private const val TOPIC_RANDOM_LENGTH = 12
        private const val TOPIC_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        private val authPattern = Regex("[A-Za-z0-9_-]{1,512}")
    }
}

fun isHttpsAddress(url: String): Boolean = parseUri(url)?.let(::httpsOrigin) != null
