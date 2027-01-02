package io.github.pushinmail.checks

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

fun findDataSyntaxError(path: String, text: String): String? = runCatching {
    if (path.endsWith(".json")) parseStrictJson(text)
    else Load(LoadSettings.builder().build()).loadAllFromString(text).forEach { _ -> }
}.exceptionOrNull()?.let { "$path: ${it.message?.lineSequence()?.firstOrNull { line -> line.isNotBlank() }}" }

private fun parseStrictJson(text: String) {
    val reader = JsonReader(StringReader(text)).apply { strictness = Strictness.STRICT }
    Gson().getAdapter(JsonElement::class.java).read(reader)
    check(reader.peek() == JsonToken.END_DOCUMENT) { "Unexpected text after the JSON value" }
}
