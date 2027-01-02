package io.github.pushinmail.mobile.connectors.companion

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val NEW_TOKEN = "pmd_synthetic-replacement-token"

class CompanionClientTest {
    private val access = ServerAccess("https://core.example.com", TEST_TOKEN)
    private val requests = mutableListOf<HttpRequestData>()

    private fun client(reply: suspend MockRequestHandleScope.() -> HttpResponseData) = CompanionClient(
        HttpClient(MockEngine { request ->
            requests += request
            reply()
        }) { configureCompanionHttp() }
    )

    private fun json(body: String, status: Int = 200) = client { respond(body, HttpStatusCode.fromValue(status)) }

    private suspend fun CompanionClient.failures(): Set<CompanionFailure?> = listOf(
        claimPairing(validCode(), "https://ntfy.sh/upSynthetic000", "Phone"),
        replacePushEndpoint(access, "https://ntfy.sh/upSynthetic000", PushConnection.BUILT_IN),
        listAlerts(access, null),
        getAlert(access, "al_1")
    ).map { (it as? CompanionResult.Failure)?.reason }.toSet()

    @Test
    fun `claims with the pairing token in a body that cannot be resent`() = runTest {
        val result = json("""{"deviceId":"$TEST_DEVICE","status":"claimed","apiToken":"$NEW_TOKEN"}""")
            .claimPairing(validCode(), "https://ntfy.sh/upSynthetic000", "Phone \"A\"")
        assertEquals(CompanionResult.Success(NEW_TOKEN), result)
        val request = requests.single()
        assertEquals("https://core.example.com/mobile/pair", request.url.toString())
        assertEquals("Bearer $TEST_TOKEN", request.headers[HttpHeaders.Authorization])
        assertTrue(request.body is OutgoingContent.ReadChannelContent)
        assertEquals(
            """{"pushEndpoint":"https://ntfy.sh/upSynthetic000","connectionType":"mobile-e2ee","name":"Phone \"A\""}""",
            request.body.toByteArray().decodeToString()
        )
    }

    @Test
    fun `a claim without a usable new token is not a success`() = runTest {
        listOf("""{"status":"claimed"}""", """{"apiToken":""}""", """{"apiToken":"bad\ntoken-synthetic-value"}""").forEach {
            assertEquals(
                CompanionResult.Failure(CompanionFailure.INVALID_REPLY),
                json(it).claimPairing(validCode(), "https://ntfy.sh/upSynthetic000", "Phone")
            )
        }
    }

    @Test
    fun `every call maps error statuses and broken replies the same way`() = runTest {
        mapOf(
            401 to CompanionFailure.UNAUTHORIZED, 403 to CompanionFailure.REJECTED, 404 to CompanionFailure.NOT_FOUND,
            400 to CompanionFailure.REJECTED, 405 to CompanionFailure.REJECTED, 302 to CompanionFailure.REJECTED,
            429 to CompanionFailure.SERVER_ERROR, 500 to CompanionFailure.SERVER_ERROR, 502 to CompanionFailure.SERVER_ERROR,
            503 to CompanionFailure.SERVER_NOT_READY
        ).forEach { (status, failure) ->
            assertEquals("$status", setOf(failure), json("""{"error":"synthetic"}""", status).failures())
        }
        listOf("", "<html>", "[]", "{\"alerts\":", """{"error":"inside a 200"}""", " ".repeat(5 * 1024 * 1024)).forEach {
            assertEquals(setOf(CompanionFailure.INVALID_REPLY), json(it).failures())
        }
    }

    @Test
    fun `never follows a redirect with the token`() = runTest {
        client { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example/")) }.failures()
        assertEquals(setOf("core.example.com"), requests.map { it.url.host }.toSet())
    }

    @Test
    fun `tells a request that never left from one that may have arrived`() = runTest {
        listOf(UnknownHostException("h"), ConnectException("h"), SSLHandshakeException("h")).forEach { error ->
            assertEquals(setOf(CompanionFailure.NOT_REACHED), client { throw error }.failures())
        }
        assertEquals(setOf(CompanionFailure.CONNECTION_LOST), client { throw IOException("reset") }.failures())
    }

    @Test
    fun `reads alert pages, skips broken entries and passes the cursor on`() = runTest {
        val page = """{"alerts":[
            {"type":"alert","alertId":"al_2","sentAt":"2027-01-02T00:00:00Z","title":"Sent","groupKey":null,"priority":3,
             "isUrgent":true,"suppressed":false,"suppressedReason":null,"futureField":1},
            {"type":"alert","alertId":"al_1","sentAt":"2027-01-01T00:00:00Z","suppressed":true,"suppressedReason":"quiet_hours"},
            {"alertId":"../settings","sentAt":""},{"alertId":5},7],"nextCursor":"YWxfMQ=="}"""
        val result = json(page).listAlerts(access, "a+b=") as CompanionResult.Success
        assertEquals("https://core.example.com/alerts?cursor=a%2Bb%3D", requests.single().url.toString())
        assertEquals(listOf("al_2", "al_1"), result.value.alerts.map { it.alert.alertId })
        assertEquals(listOf(null, "quiet_hours"), result.value.alerts.map { it.suppressedReason })
        assertEquals("", result.value.alerts.first().alert.groupKey)
        assertEquals("YWxfMQ==", result.value.nextCursor)
    }

    @Test
    fun `an empty history is normal and ends the list`() = runTest {
        val result = json("""{"alerts":[],"nextCursor":null}""").listAlerts(access, null)
        assertEquals(CompanionResult.Success(AlertPage(emptyList(), null)), result)
        assertNull((result as CompanionResult.Success).value.nextCursor)
    }

    @Test
    fun `one alert must be the alert that was asked for`() = runTest {
        val reply = """{"alertId":"al_1","sentAt":"2027-01-01T00:00:00Z","body":"Full text"}"""
        assertEquals("Full text", (json(reply).getAlert(access, "al_1") as CompanionResult.Success).value.alert.body)
        assertEquals("https://core.example.com/alerts/al_1", requests.single().url.toString())
        assertEquals(CompanionResult.Failure(CompanionFailure.INVALID_REPLY), json(reply).getAlert(access, "al_2"))
    }
}
