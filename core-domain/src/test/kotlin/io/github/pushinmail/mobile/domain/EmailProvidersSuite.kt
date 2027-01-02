package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.fail

private val emailProvidersKnownSections = setOf(
    "catalogVersion",
    "providers",
    "domainLookupCases",
    "mxLookupCases",
    "autoconfigXmlCases"
)

internal fun runEmailProvidersSuite(fixture: JsonObject): Int {
    for (key in fixture.keys) {
        if (key !in emailProvidersKnownSections) {
            fail("Unknown top-level section in email-providers.json: $key")
        }
    }
    val rawCatalog = Json.encodeToString(JsonObject.serializer(), fixture)
    val catalog = EmailProviderCatalog.parse(rawCatalog)
    var count = 0

    assertEquals("catalogVersion", fixture.getValue("catalogVersion").jsonPrimitive.content, catalog.catalogVersion)
    val expectedProviders = fixture.getValue("providers").jsonArray.map {
        Json.decodeFromJsonElement(EmailProviderEntry.serializer(), it)
    }
    assertEquals("providers", expectedProviders, catalog.providers)
    count++

    for (entry in fixture.getValue("domainLookupCases").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val actual = catalog.lookupByDomain(c.getValue("domain").jsonPrimitive.content)
        val expectedId = c["expectedProviderId"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        assertEquals(name, expectedId, actual?.id)
        c["expectedTier"]?.let { assertEquals(name, it.jsonPrimitive.content, actual?.tier) }
        c["expectedRegion"]?.let { assertEquals(name, it.jsonPrimitive.content, actual?.region) }
        count++
    }
    for (entry in fixture.getValue("mxLookupCases").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val mxHosts = c.getValue("mxHosts").jsonArray.map { it.jsonPrimitive.content }
        val actual = catalog.lookupByMxHosts(mxHosts)
        val expectedId = c["expectedProviderId"]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
        assertEquals(name, expectedId, actual?.id)
        c["expectedRegion"]?.let { assertEquals(name, it.jsonPrimitive.content, actual?.region) }
        count++
    }
    for (entry in fixture.getValue("autoconfigXmlCases").jsonArray) {
        val c = entry.jsonObject
        val name = c.getValue("name").jsonPrimitive.content
        val actual = parseAutoconfigXml(c.getValue("xml").jsonPrimitive.content)
        val expectedElement = c["expected"]
        val expected = if (expectedElement == null || expectedElement is JsonNull) {
            null
        } else {
            val e = expectedElement.jsonObject
            AutoconfigImapResult(
                protocol = e.getValue("protocol").jsonPrimitive.content,
                host = e.getValue("host").jsonPrimitive.content,
                port = e.getValue("port").jsonPrimitive.int,
                tls = e.getValue("tls").jsonPrimitive.boolean,
                starttls = e.getValue("starttls").jsonPrimitive.boolean,
                authentication = e.getValue("authentication").jsonPrimitive.content
            )
        }
        assertEquals(name, expected, actual)
        count++
    }
    return count
}
