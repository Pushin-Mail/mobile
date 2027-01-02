package io.github.pushinmail.mobile.domain

import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConformanceManifestTest {
    private val originalLocale = Locale.getDefault()
    private val runners: Map<String, (JsonObject) -> Int> = mapOf(
        "rules.json" to ::runRulesSuite,
        "conversation-buffer.json" to ::runConversationBufferSuite,
        "prompt-profile.json" to ::runPromptProfileSuite,
        "notification-format.json" to ::runNotificationFormatSuite,
        "mobile-e2ee.json" to ::runMobileE2eeSuite,
        "email-providers.json" to ::runEmailProvidersSuite
    )

    @After
    fun restoreLocale() = Locale.setDefault(originalLocale)

    @Test
    fun `every manifest suite has a runner`() {
        val suites = fixture("manifest.json").getValue("suites").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(suites.toSet(), runners.keys)
    }

    @Test
    fun `every vector passes in English, Turkish and Arabic`() {
        listOf("en-US", "tr-TR", "ar-EG-u-nu-arab").forEach { tag ->
            Locale.setDefault(Locale.forLanguageTag(tag))
            runners.forEach { (name, run) -> assertTrue("$name in $tag", run(fixture(name)) > 0) }
        }
    }

    private fun fixture(name: String): JsonObject {
        val stream = checkNotNull(javaClass.classLoader.getResourceAsStream(name)) { "Missing fixture $name" }
        return Json.parseToJsonElement(stream.use { it.readBytes().decodeToString() }).jsonObject
    }
}
