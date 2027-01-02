package io.github.pushinmail.checks

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

fun findDataSyntaxError(path: String, text: String): String? = runCatching {
    if (path.endsWith(".json")) parseStrictJson(text)
    else Load(LoadSettings.builder().setAllowDuplicateKeys(false).build()).loadAllFromString(text).forEach { _ -> }
}.exceptionOrNull()?.let { "$path: ${it.message?.lineSequence()?.firstOrNull { line -> line.isNotBlank() }}" }

private fun parseStrictJson(text: String) {
    val reader = JsonReader(StringReader(text)).apply { strictness = Strictness.STRICT }
    rejectDuplicateKeys(reader)
    check(reader.peek() == JsonToken.END_DOCUMENT) { "Unexpected text after the JSON value" }
}

private fun rejectDuplicateKeys(reader: JsonReader) {
    when (reader.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val names = mutableSetOf<String>()
            reader.beginObject()
            while (reader.hasNext()) {
                val name = reader.nextName()
                check(names.add(name)) { "Duplicate key \"$name\"" }
                rejectDuplicateKeys(reader)
            }
            reader.endObject()
        }
        JsonToken.BEGIN_ARRAY -> {
            reader.beginArray()
            while (reader.hasNext()) rejectDuplicateKeys(reader)
            reader.endArray()
        }
        else -> reader.skipValue()
    }
}
