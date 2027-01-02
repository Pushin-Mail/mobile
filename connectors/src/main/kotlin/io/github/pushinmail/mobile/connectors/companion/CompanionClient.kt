package io.github.pushinmail.mobile.connectors.companion

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.appendPathSegments
import io.ktor.http.content.OutgoingContent
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readBuffer
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun createCompanionHttp(): HttpClient = HttpClient(OkHttp) { configureCompanionHttp() }

fun HttpClientConfig<*>.configureCompanionHttp() {
    followRedirects = false
    expectSuccess = false
    install(HttpTimeout) {
        connectTimeoutMillis = 10_000
        socketTimeoutMillis = 20_000
        requestTimeoutMillis = 30_000
    }
}

class CompanionClient(private val http: HttpClient) {
    suspend fun claimPairing(code: PairingCode, topicUrl: String, deviceName: String): CompanionResult<String> =
        request(ServerAccess(code.serverUrl, code.apiToken), HttpMethod.Post, listOf("mobile", "pair"), {
            setBody(SingleUseJson(endpointBody(topicUrl, PushConnection.BUILT_IN, deviceName)))
        }) { reply -> reply.string("apiToken")?.takeIf(tokenPattern::matches) }

    suspend fun replacePushEndpoint(
        access: ServerAccess,
        pushEndpoint: String,
        connection: PushConnection
    ): CompanionResult<Unit> =
        request(access, HttpMethod.Post, listOf("mobile", "pair"), {
            setBody(SingleUseJson(endpointBody(pushEndpoint, connection, deviceName = null)))
        }) { reply -> Unit.takeIf { reply.string("status") == "claimed" } }

    suspend fun listAlerts(access: ServerAccess, cursor: String?): CompanionResult<AlertPage> =
        request(access, HttpMethod.Get, listOf("alerts"), { cursor?.let { parameter("cursor", it) } }, ::parseAlertPage)

    suspend fun getAlert(access: ServerAccess, alertId: String): CompanionResult<ServerAlert> =
        request(access, HttpMethod.Get, listOf("alerts", alertId), {}) { reply ->
            parseServerAlert(reply)?.takeIf { it.alert.alertId == alertId }
        }

    private suspend fun <T : Any> request(
        access: ServerAccess,
        method: HttpMethod,
        path: List<String>,
        prepare: HttpRequestBuilder.() -> Unit,
        parse: (JsonObject) -> T?
    ): CompanionResult<T> = try {
        http.prepareRequest {
            this.method = method
            url(access.serverUrl)
            url { appendPathSegments(path, encodeSlash = true) }
            header(HttpHeaders.Authorization, "Bearer ${access.apiToken}")
            header(HttpHeaders.Accept, ContentType.Application.Json)
            prepare()
        }.execute { response -> readReply(response, parse) }
    } catch (error: IOException) {
        CompanionResult.Failure(if (neverSent(error)) CompanionFailure.NOT_REACHED else CompanionFailure.CONNECTION_LOST)
    }

    private suspend fun <T : Any> readReply(response: HttpResponse, parse: (JsonObject) -> T?): CompanionResult<T> {
        val failure = when (val status = response.status.value) {
            401 -> CompanionFailure.UNAUTHORIZED
            404 -> CompanionFailure.NOT_FOUND
            503 -> CompanionFailure.SERVER_NOT_READY
            408, 425, 429 -> CompanionFailure.SERVER_ERROR
            else -> if (status >= 500) CompanionFailure.SERVER_ERROR else CompanionFailure.REJECTED
        }
        if (!response.status.isSuccess()) return CompanionResult.Failure(failure)
        val bytes = response.bodyAsChannel().readBuffer(MAX_REPLY_BYTES + 1L).readByteArray()
        val value = bytes.takeIf { it.size <= MAX_REPLY_BYTES }?.let { parseJsonObject(it.decodeToString()) }?.let(parse)
        return if (value == null) CompanionResult.Failure(CompanionFailure.INVALID_REPLY) else CompanionResult.Success(value)
    }

    private fun neverSent(error: IOException): Boolean = error is UnknownHostException || error is ConnectException ||
        error is NoRouteToHostException || error is ConnectTimeoutException ||
        error is SSLHandshakeException || error is SSLPeerUnverifiedException

    private companion object {
        const val MAX_REPLY_BYTES = 4 * 1024 * 1024
    }
}

private fun endpointBody(pushEndpoint: String, connection: PushConnection, deviceName: String?): ByteArray = buildJsonObject {
    put("pushEndpoint", pushEndpoint)
    put("connectionType", connection.code)
    deviceName?.let { put("name", it) }
}.toString().encodeToByteArray()

private class SingleUseJson(private val bytes: ByteArray) : OutgoingContent.ReadChannelContent() {
    override val contentType: ContentType = ContentType.Application.Json
    override val contentLength: Long = bytes.size.toLong()

    override fun readFrom(): ByteReadChannel = ByteReadChannel(bytes)
}
