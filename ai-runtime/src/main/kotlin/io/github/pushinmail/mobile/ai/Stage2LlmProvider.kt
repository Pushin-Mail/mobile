package io.github.pushinmail.mobile.ai

interface Stage2LlmProvider {
    val code: String

    suspend fun complete(prompt: String): String
}
