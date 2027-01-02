package io.github.pushinmail.mobile.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
public data class ZohoRegion(
    val id: String,
    val label: String,
    val authBase: String,
    val apiBase: String,
    val imapHost: String,
    val appPasswordUrl: String
)

@Serializable
public data class EmailProviderMethod(
    val mode: String,
    val connectorType: String,
    val readOnly: Boolean,
    val host: String? = null,
    val port: Int? = null,
    val tls: Boolean? = null,
    val origin: String? = null,
    val scopes: List<String>? = null,
    val mobileLocalOnlyGuardrail: Boolean? = null,
    val coreRequiresByoClientId: Boolean? = null,
    val testingModeExpiryDays: Int? = null,
    val mobileZeroRegistration: Boolean? = null,
    val helpUrl: String? = null,
    val note: String? = null
)

@Serializable
public data class EmailProviderEntry(
    val id: String,
    val label: String,
    val tier: String,
    val domains: List<String> = emptyList(),
    val mxPatterns: List<String> = emptyList(),
    val regions: List<String>? = null,
    val methods: List<EmailProviderMethod> = emptyList(),
    val runtimes: List<String> = emptyList(),
    val unsupportedReason: String? = null,
    val region: String? = null
)

public val ZOHO_REGIONS: Map<String, ZohoRegion> = mapOf(
    "com" to ZohoRegion(
        id = "com",
        label = "Global (.com)",
        authBase = "https://accounts.zoho.com/oauth/v2",
        apiBase = "https://mail.zoho.com/api",
        imapHost = "imappro.zoho.com",
        appPasswordUrl = "https://accounts.zoho.com/home#security/security_pwd"
    ),
    "eu" to ZohoRegion(
        id = "eu",
        label = "Europe (.eu)",
        authBase = "https://accounts.zoho.eu/oauth/v2",
        apiBase = "https://mail.zoho.eu/api",
        imapHost = "imappro.zoho.eu",
        appPasswordUrl = "https://accounts.zoho.eu/home#security/security_pwd"
    ),
    "in" to ZohoRegion(
        id = "in",
        label = "India (.in)",
        authBase = "https://accounts.zoho.in/oauth/v2",
        apiBase = "https://mail.zoho.in/api",
        imapHost = "imappro.zoho.in",
        appPasswordUrl = "https://accounts.zoho.in/home#security/security_pwd"
    ),
    "au" to ZohoRegion(
        id = "au",
        label = "Australia (.com.au)",
        authBase = "https://accounts.zoho.com.au/oauth/v2",
        apiBase = "https://mail.zoho.com.au/api",
        imapHost = "imappro.zoho.com.au",
        appPasswordUrl = "https://accounts.zoho.com.au/home#security/security_pwd"
    ),
    "jp" to ZohoRegion(
        id = "jp",
        label = "Japan (.jp)",
        authBase = "https://accounts.zoho.jp/oauth/v2",
        apiBase = "https://mail.zoho.jp/api",
        imapHost = "imappro.zoho.jp",
        appPasswordUrl = "https://accounts.zoho.jp/home#security/security_pwd"
    ),
    "ca" to ZohoRegion(
        id = "ca",
        label = "Canada (.ca)",
        authBase = "https://accounts.zohocloud.ca/oauth/v2",
        apiBase = "https://mail.zohocloud.ca/api",
        imapHost = "imappro.zohocloud.ca",
        appPasswordUrl = "https://accounts.zohocloud.ca/home#security/security_pwd"
    )
)

@Serializable
public data class EmailProviderCatalog(
    val catalogVersion: String,
    val providers: List<EmailProviderEntry>
) {
    public fun providerById(id: String): EmailProviderEntry? {
        val target = id.jsTrim().lowercase()
        return providers.firstOrNull { it.id == target }
    }

    public fun lookupByDomain(domain: String): EmailProviderEntry? {
        val clean = normalizeDomainInput(domain)
        if (clean.isEmpty()) return null
        val match = providers.firstOrNull { entry -> entry.domains.any { it == clean } } ?: return null
        return applyZohoRegionIfNeeded(match, clean)
    }

    public fun lookupByMxHosts(mxHosts: List<String>): EmailProviderEntry? {
        val hosts = mxHosts.map(::normalizeDomainInput).filter { it.isNotEmpty() }
        for (host in hosts) {
            for (entry in providers) {
                if (entry.mxPatterns.any { matchesMxPattern(host, it) }) {
                    return applyZohoRegionIfNeeded(entry, host)
                }
            }
        }
        return null
    }

    public companion object {
        private val catalogJson = Json { ignoreUnknownKeys = true }

        public fun parse(jsonText: String): EmailProviderCatalog =
            catalogJson.decodeFromString(serializer(), jsonText)
    }
}

public fun resolveZohoRegion(domainOrRegion: String): ZohoRegion {
    val value = normalizeDomainInput(domainOrRegion)
    ZOHO_REGIONS[value]?.let { return it }
    return when {
        value.endsWith(".eu") -> ZOHO_REGIONS.getValue("eu")
        value.endsWith(".in") -> ZOHO_REGIONS.getValue("in")
        value.endsWith(".com.au") || value == "au" -> ZOHO_REGIONS.getValue("au")
        value.endsWith(".jp") -> ZOHO_REGIONS.getValue("jp")
        value.endsWith(".ca") || "zohocloud.ca" in value -> ZOHO_REGIONS.getValue("ca")
        else -> ZOHO_REGIONS.getValue("com")
    }
}

public fun extractEmailDomain(input: String): String {
    val raw = input.jsTrim().lowercase()
    if (raw.isEmpty()) return ""
    val atIndex = raw.lastIndexOf('@')
    val candidate = if (atIndex == -1) raw else raw.substring(atIndex + 1)
    return candidate.removeSuffix(".").jsTrim()
}

private fun normalizeDomainInput(domain: String): String =
    domain.jsTrim().lowercase().removeSuffix(".")

private fun matchesMxPattern(host: String, pattern: String): Boolean {
    val cleanHost = normalizeDomainInput(host)
    val cleanPattern = normalizeDomainInput(pattern)
    if (cleanHost.isEmpty() || cleanPattern.isEmpty()) return false
    if (cleanPattern.startsWith("*.")) {
        val suffix = cleanPattern.substring(1)
        return cleanHost.endsWith(suffix) && cleanHost.length > suffix.length
    }
    return cleanHost == cleanPattern
}

private fun applyZohoRegionIfNeeded(entry: EmailProviderEntry, domainOrHost: String): EmailProviderEntry {
    if (entry.id != "zoho") return entry
    val region = resolveZohoRegion(domainOrHost)
    return entry.copy(
        region = region.id,
        methods = entry.methods.map { method ->
            if (method.connectorType == "imap") {
                method.copy(host = region.imapHost, helpUrl = region.appPasswordUrl)
            } else {
                method
            }
        }
    )
}
