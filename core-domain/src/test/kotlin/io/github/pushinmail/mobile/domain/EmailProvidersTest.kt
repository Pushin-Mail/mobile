package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmailProvidersTest {
    @Test
    fun `email providers conformance suite passes`() {
        val count = runEmailProvidersSuite(loadConformanceJson("email-providers.json"))
        assertEquals(33, count)
    }

    @Test(expected = AssertionError::class)
    fun `email providers suite fails on unknown section`() {
        val fixture = loadConformanceJson("email-providers.json")
        runEmailProvidersSuite(JsonObject(fixture + ("extra" to JsonPrimitive("bad"))))
    }

    @Test
    fun `zoho region resolution and extractEmailDomain cover all regions`() {
        assertEquals("eu", resolveZohoRegion("mail.zoho.eu").id)
        assertEquals("in", resolveZohoRegion("zohomail.in").id)
        assertEquals("au", resolveZohoRegion("zoho.com.au").id)
        assertEquals("jp", resolveZohoRegion("zoho.jp").id)
        assertEquals("ca", resolveZohoRegion("mx.zohocloud.ca").id)
        assertEquals("com", resolveZohoRegion("zoho.com").id)
        assertEquals("com", resolveZohoRegion("unknown.example.com").id)

        assertEquals("example.com", extractEmailDomain("Alice@EXAMPLE.COM."))
        assertEquals("sub.example.org", extractEmailDomain("sub.example.org."))
        assertEquals("", extractEmailDomain("   "))

        val fixture = loadConformanceJson("email-providers.json")
        val catalog = EmailProviderCatalog.parse(fixture.toString())
        val zohoEu = catalog.lookupByDomain("zoho.eu")
        assertEquals("eu", zohoEu?.region)
        assertEquals("imappro.zoho.eu", zohoEu?.methods?.first { it.connectorType == "imap" }?.host)
    }

    @Test
    fun `parseAutoconfigXml rejects hostile and malformed XML without throwing`() {
        val billionLaughs = """
            <?xml version="1.0"?>
            <!DOCTYPE lolz [
              <!ENTITY lol "lol">
              <!ENTITY lol2 "&lol;&lol;&lol;&lol;">
            ]>
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname>imap.example.com</hostname><port>993</port><socketType>SSL</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(billionLaughs))

        val xxe = """
            <!DOCTYPE foo [ <!ENTITY ext SYSTEM "file:///etc/passwd"> ]>
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname>&ext;.example.com</hostname><port>993</port><socketType>SSL</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(xxe))

        val oversized = "<clientConfig><emailProvider>" + " ".repeat(MAX_AUTOCONFIG_XML_BYTES + 10) + "</emailProvider></clientConfig>"
        assertNull(parseAutoconfigXml(oversized))

        val commentedOut = """
            <clientConfig><emailProvider>
              <!-- <incomingServer type="imap"><hostname>imap.example.com</hostname><port>993</port><socketType>SSL</socketType></incomingServer> -->
            </emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(commentedOut))

        val unclosedTag = "<clientConfig><emailProvider><incomingServer type=\"imap\"><hostname>imap.example.com"
        assertNull(parseAutoconfigXml(unclosedTag))

        val unclosedQuote = "<clientConfig><emailProvider><incomingServer type=\"imap>"
        assertNull(parseAutoconfigXml(unclosedQuote))

        val unclosedComment = "<clientConfig><emailProvider><!-- never ends"
        assertNull(parseAutoconfigXml(unclosedComment))

        val deepNesting = "<a>".repeat(80) + "</a>".repeat(80)
        assertNull(parseAutoconfigXml(deepNesting))

        val nestedField = """
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname>imap.<x/>example.com</hostname><port>993</port><socketType>SSL</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(nestedField))

        val commentInField = """
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname><!--x-->imap.example.com</hostname><port>993</port><socketType>SSL</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(commentInField))

        val privateHost = """
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname>127.0.0.1</hostname><port>993</port><socketType>SSL</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(privateHost))

        val localHost = """
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname>mail.local</hostname><port>993</port><socketType>SSL</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(localHost))

        val invalidPort = """
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname>imap.example.com</hostname><port>70000</port><socketType>SSL</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(invalidPort))

        val plainSocket = """
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname>imap.example.com</hostname><port>143</port><socketType>plain</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(plainSocket))

        val repeatedOpenTags = "<incomingServer".repeat(5000)
        assertNull(parseAutoconfigXml(repeatedOpenTags))

        val entityInHost = """
            <clientConfig><emailProvider><incomingServer type="imap">
              <hostname>&lol;.example.com</hostname><port>993</port><socketType>SSL</socketType>
            </incomingServer></emailProvider></clientConfig>
        """.trimIndent()
        assertNull(parseAutoconfigXml(entityInHost))
    }
}
