package io.github.pushinmail.mobile.domain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

internal fun loadConformanceJson(fileName: String): JsonObject {
    val stream = object {}.javaClass.classLoader.getResourceAsStream(fileName)
        ?: error("Missing conformance fixture $fileName")
    val text = stream.use { it.readBytes().decodeToString() }
    return Json.parseToJsonElement(text).jsonObject
}
