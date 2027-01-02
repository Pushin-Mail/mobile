package io.github.pushinmail.mobile.connectors

interface PushTransport {
    val code: String

    suspend fun serve(sourceIds: Set<String>)
}
