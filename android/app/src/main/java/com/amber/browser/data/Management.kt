package com.amber.browser.data

import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

internal const val DEFAULT_NETBIRD = "https://api.netbird.io"

// The management service is an HTTP(S) authority. Keep names, path
// components and secrets out of the SDK's profile directory name.
internal fun managementOrigin(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty() || text.length > 512) return null
    val url = runCatching { URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return null
    val scheme = url.scheme?.lowercase(Locale.ROOT) ?: return null
    val host = url.host?.lowercase(Locale.ROOT) ?: return null
    if (scheme != "https" && scheme != "http" || url.rawUserInfo != null ||
        url.rawFragment != null || url.rawQuery != null || url.rawPath !in listOf("", "/") ||
        url.rawAuthority.endsWith(':') || url.port != -1 && url.port !in 1..65535) return null
    val default = if (scheme == "https") 443 else 80
    val authority = if (url.port == -1 || url.port == default) host else "$host:${url.port}"
    return "$scheme://$authority"
}

private fun profileHash(management: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(management.toByteArray())
    return "amber-" + digest.joinToString("") { "%02x".format(it) }
}

// A NetBird profile is identified by its canonical controller origin. The
// Tailscale key cannot be a valid origin and is never sent as a server URL.
sealed class ConnectionProfile(val key: String, val engine: String, val label: String) {
    data class NetBird(val server: String) : ConnectionProfile(server, "netbird", "NetBird") {
        init { require(server == managementOrigin(server)) }
    }
    data object Tailscale : ConnectionProfile("tailscale", "tailscale", "Tailscale")

    companion object {
        fun fromKey(key: String): ConnectionProfile =
            if (key == Tailscale.key) Tailscale else NetBird(key)
    }
}

// SDK identities and WebView cookies use the same stable namespace. A change
// to the initial address for new installs must never redirect an existing key.
internal class NetworkProfiles(root: File) {
    private val base = File(root, "netbird")
    private val tailscale = File(root, "tailscale/config.json")
    private val original = File(base, "config.json")
    val legacyOrigin = legacyManagementOrigin(original)?.takeUnless {
        partition(profileHash(it)).isFile
    }

    private fun partition(id: String) = File(base, "profiles/$id/config.json")

    fun profileId(profile: ConnectionProfile): String? = when (profile) {
        ConnectionProfile.Tailscale -> "amber-tailscale"
        is ConnectionProfile.NetBird -> if (profile.server != legacyOrigin) profileHash(profile.server) else null
    }

    fun identityFile(profile: ConnectionProfile): File = when (profile) {
        ConnectionProfile.Tailscale -> tailscale
        is ConnectionProfile.NetBird -> profileId(profile)?.let(::partition) ?: original
    }
}
