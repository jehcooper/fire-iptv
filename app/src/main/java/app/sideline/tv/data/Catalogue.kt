package app.sideline.tv.data

import java.io.InputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*

/** Decode each row while the stream is open. Never retain the raw catalogue alongside its models. */
@OptIn(ExperimentalSerializationApi::class)
internal fun <T : Any> readCatalogue(json: Json, source: InputStream, row: (JsonObject) -> T?): List<T> =
    source.buffered(65536).use { input ->
        try {
            json.decodeToSequence<JsonElement>(input, DecodeSequenceMode.ARRAY_WRAPPED)
                .mapNotNull { (it as? JsonObject)?.let(row) }.toList()
        } catch (e: kotlinx.serialization.SerializationException) {
            // Parser messages may contain provider data. Leave the last valid cache untouched.
            throw java.io.IOException("Invalid or incomplete catalogue")
        }
    }
