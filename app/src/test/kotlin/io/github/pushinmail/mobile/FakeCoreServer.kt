package io.github.pushinmail.mobile

import io.github.pushinmail.mobile.connectors.companion.CompanionClient
import io.github.pushinmail.mobile.connectors.companion.configureCompanionHttp
import io.github.pushinmail.mobile.data.secrets.SecretRead
import io.github.pushinmail.mobile.data.secrets.SecretScope
import io.github.pushinmail.mobile.data.secrets.SecretValue
import io.github.pushinmail.mobile.data.secrets.SecretVault
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

const val PAIRING_TOKEN = "pmd_synthetic-pairing-token"
const val PHONE_TOKEN = "pmd_synthetic-phone-token"
const val TEST_DEVICE_ID = "dev_00000000000000000000000000000001"
const val TEST_KEY_BASE64 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="

fun pairingCodeText(host: String = "core.example.com", device: String = TEST_DEVICE_ID) =
    """{"v":1,"type":"pairing","serverUrl":"https://$host","deviceId":"$device","apiToken":"$PAIRING_TOKEN","e2eeKey":"$TEST_KEY_BASE64"}"""

class MemoryVault : SecretVault {
    val saved: MutableMap<SecretScope, SecretValue> = ConcurrentHashMap()
    var failOnSave: String? = null
    var beforeUse: () -> Unit = {}

    override fun save(scope: SecretScope, value: SecretValue) {
        beforeUse()
        check(scope.name != failOnSave) { "Synthetic vault failure" }
        saved[scope] = value
    }

    override fun read(scope: SecretScope): SecretRead {
        beforeUse()
        return saved[scope]?.let(SecretRead::Found) ?: SecretRead.Missing
    }

    override fun delete(scope: SecretScope) {
        beforeUse()
        saved.remove(scope)
    }

    override fun deleteAccount(accountId: String) {
        beforeUse()
        saved.keys.removeAll { it.accountId == accountId }
    }

    override fun deleteEverything() = saved.clear()
}

class FakeCoreServer {
    data class Entry(val id: String, val sentAt: Long, val body: String, val suppressed: String? = null, val kind: String = "email")

    val requests = mutableListOf<HttpRequestData>()
    val history = mutableListOf<Entry>()
    val queuedStatuses = ArrayDeque<Int>()
    var beforeReply: suspend (HttpRequestData) -> Unit = {}
    var claimReply = """{"deviceId":"$TEST_DEVICE_ID","status":"claimed","apiToken":"$PHONE_TOKEN"}"""
    var pageSize = 50

    fun client() = CompanionClient(http())

    fun http() = HttpClient(
        MockEngine { request ->
            requests += request
            beforeReply(request)
            val status = queuedStatuses.removeFirstOrNull() ?: 200
            if (status != 200) {
                respond("""{"error":"synthetic"}""", HttpStatusCode.fromValue(status))
            } else {
                val body = route(request)
                respond(body ?: """{"error":"Alert not found"}""", if (body == null) HttpStatusCode.NotFound else HttpStatusCode.OK)
            }
        }
    ) { configureCompanionHttp() }

    suspend fun lastBody(): String = requests.last().body.toByteArray().decodeToString()

    fun tokens() = requests.map { it.headers[HttpHeaders.Authorization] }

    private fun route(request: HttpRequestData): String? {
        val path = request.url.encodedPath
        return when {
            path == "/mobile/pair" -> claimReply
            path == "/alerts" -> page(request.url.parameters["cursor"])
            else -> history.firstOrNull { path == "/alerts/${it.id}" }?.let { json(it, it.body) }
        }
    }

    private fun page(cursor: String?): String {
        val rest = history.sortedBy { it.id }.filter { cursor == null || it.id > cursor }
        val page = rest.take(pageSize)
        val next = page.lastOrNull()?.id.takeIf { rest.size > pageSize }?.let { "\"$it\"" }
        return """{"alerts":[${page.joinToString(",") { json(it, it.body.take(200)) }}],"nextCursor":$next}"""
    }

    private fun json(entry: Entry, body: String) =
        """{"type":"alert","alertId":"${entry.id}","sentAt":"${Instant.ofEpochMilli(entry.sentAt)}","sourceKind":"${entry.kind}",
            "title":"Title ${entry.id}","subtitle":"Ann Example <ann@example.com>","body":"$body","summary":"","reason":"r",
            "accountType":"WORK","priority":2,"categoryId":null,"quietHoursOverride":false,"isUrgent":${entry.kind == "email"},
            "summarized":false,"groupKey":null,"conversationId":null,"collapseId":null,
            "suppressed":${entry.suppressed != null},"suppressedReason":${entry.suppressed?.let { "\"$it\"" }}}"""
}
