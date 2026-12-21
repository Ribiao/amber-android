package com.amber.browser.browser

import org.json.JSONObject

// Decode server data before handing it to Compose. A malformed response
// must take the same recoverable error path as a failed network request.
internal data class BrowserGrant(val id: String, val client: String, val online: Boolean,
                                 val since: Long, val expires: Long, val phone: String)

internal class AccessState(payload: JSONObject, val current: String) {
    val phones: Map<String, String>
    val browsers: List<BrowserGrant>

    init {
        val devices = payload.getJSONArray("devices")
        phones = (0 until devices.length()).map { devices.getJSONObject(it) }
            .associate { it.getString("id") to it.getString("name") }
        val sessions = payload.getJSONArray("sessions")
        browsers = (0 until sessions.length()).map {
            val s = sessions.getJSONObject(it)
            BrowserGrant(s.getString("id"), s.getString("client"), s.getBoolean("online"),
                s.getLong("since"), s.getLong("expires"), phones[s.getString("device")].orEmpty())
        }.sortedByDescending { it.since }
    }
}

internal class RequestPreview(payload: JSONObject, start: Long) {
    private val legacy = payload.optBoolean("legacy")
    val client = if (legacy) "" else payload.getString("client")
    val name = payload.optString("name")
    val hours = if (legacy) null else payload.getInt("hours")
    val deadline = if (legacy) null else start + payload.getInt("remaining").coerceIn(0, 120) * 1000L
}
