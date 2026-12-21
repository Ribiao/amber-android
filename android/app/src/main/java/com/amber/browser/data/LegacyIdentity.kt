package com.amber.browser.data

import android.util.JsonReader
import android.util.JsonToken
import java.io.File
import java.io.IOException

// Older installs used the unpartitioned profile for one particular NetBird server.
// Read only its URL, never load the key into the settings model. Go encodes url.URL
// as an object. A missing, damaged or ambiguous file cannot claim that profile.
internal fun legacyManagementOrigin(config: File): String? {
    if (!config.isFile || config.length() !in 1L..1_048_576L) return null
    return try {
        JsonReader(config.bufferedReader()).use { input ->
            var origin: String? = null
            input.beginObject()
            while (input.hasNext()) {
                if (input.nextName() != "ManagementURL") {
                    input.skipValue()
                    continue
                }
                if (origin != null) return null
                val raw = when (input.peek()) {
                    JsonToken.STRING -> input.nextString()
                    JsonToken.BEGIN_OBJECT -> input.readAuthority()
                    else -> null
                }
                origin = managementOrigin(raw ?: return null) ?: return null
            }
            input.endObject()
            origin.takeIf { input.peek() == JsonToken.END_DOCUMENT }
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}

private fun JsonReader.readAuthority(): String? {
    var scheme: String? = null
    var host: String? = null
    beginObject()
    while (hasNext()) {
        when (nextName()) {
            "Scheme" -> if (scheme == null && peek() == JsonToken.STRING) scheme = nextString() else return null
            "Host" -> if (host == null && peek() == JsonToken.STRING) host = nextString() else return null
            "User" -> if (peek() == JsonToken.NULL) nextNull() else return null
            "Path" -> if (peek() != JsonToken.STRING || nextString() !in listOf("", "/")) return null
            "Opaque", "RawPath", "RawQuery", "Fragment", "RawFragment" ->
                if (peek() != JsonToken.STRING || nextString().isNotEmpty()) return null
            "ForceQuery" -> if (peek() != JsonToken.BOOLEAN || nextBoolean()) return null
            else -> skipValue()
        }
    }
    endObject()
    if (scheme == null || host.isNullOrEmpty()) return null
    return "$scheme://$host"
}
