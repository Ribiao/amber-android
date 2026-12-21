package com.amber.browser.browser

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID

internal data class AccessCode(val origin: String, val target: String, val digits: String?, val action: String = "") {
    companion object {
        private val token = Regex("[A-Za-z0-9_-]{43}")
        fun parse(text: String): AccessCode? {
            if (text.length > 400) return null
            val parts = text.split('|')
            if (parts.size !in 4..6 || parts[0] != "amber:1" || !token.matches(parts[3])) return null
            val url = runCatching { URI(parts[2]) }.getOrNull() ?: return null
            if (url.host == null || url.port !in -1..65535 || url.port == 0 || url.port == 443) return null
            val origin = "https://" + url.host.lowercase() + if (url.port < 0) "" else ":" + url.port
            if (origin != parts[2]) return null
            if (parts[1] == "pair" && parts.size == 4) return AccessCode(origin, parts[3], null)
            if (parts[1] == "manage" && parts.size == 6 && parts[4].matches(Regex("[0-9]{6}"))) {
                val action = parts[5]
                val removal = action.startsWith("remove.") && token.matches(action.removePrefix("remove."))
                if (!removal && action != "invite" && action != "reset") return null
                return AccessCode(origin, parts.drop(3).joinToString("|"), parts[4], action)
            }
            if (parts[1] != "login" || parts.size != 5 || !parts[4].matches(Regex("[0-9]{6}"))) return null
            return AccessCode(origin, parts[3] + "|" + parts[4], parts[4])
        }
    }
}

internal class DeviceAccess(context: Context) {
    private val storage = context.getSharedPreferences("amber.paired", Context.MODE_PRIVATE)
    private val keys get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    fun origins() = storage.all.keys.sorted()
    private fun record(origin: String) = JSONObject(requireNotNull(storage.getString(origin, null)))
    fun id(origin: String) = record(origin).getString("device")
    fun forget(origin: String) {
        val alias = record(origin).getString("alias")
        check(storage.edit().remove(origin).commit())
        keys.deleteEntry(alias)
    }
    private fun encode(data: ByteArray) = Base64.encodeToString(data,
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    // Never follow redirects or put pairing data, signatures or cookies in URLs.
    private fun post(origin: String, path: String, json: JSONObject): JSONObject {
        val http = try { accessConnection(URI("$origin/auth/$path")) }
        catch (e: java.io.IOException) { throw AccessTransport(URI(origin).host, e) }
        try {
            http.requestMethod = "POST"
            http.doOutput = true
            http.setRequestProperty("Content-Type", "application/json")
            http.outputStream.use { it.write(json.toString().toByteArray()) }
            val status = http.responseCode
            if (status != 200) throw AccessResponse(path, status)
            val bytes = java.io.ByteArrayOutputStream()
            http.inputStream.use { stream ->
                val buffer = ByteArray(4096)
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    check(bytes.size() + n <= 256 * 1024)
                    bytes.write(buffer, 0, n)
                }
            }
            val payload = JSONObject(bytes.toString("UTF-8"))
            payload.remove("cookie")
            http.getHeaderField("Set-Cookie")?.let { payload.put("cookie", it) }
            return payload
        } catch (e: java.io.IOException) {
            throw AccessTransport(URI(origin).host, e)
        } finally {
            http.disconnect()
        }
    }

    fun pair(code: AccessCode) {
        require(code.digits == null)
        val alias = "amber.pair." + UUID.randomUUID()
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        generator.initialize(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256).build())
        val pair = generator.generateKeyPair()
        val prior = storage.getString(code.origin, null)
        try {
            val body = JSONObject().put("target", code.target).put("name", Build.MODEL.take(30))
                .put("key", encode(pair.public.encoded))
            val device = post(code.origin, "pair", body).getString("device")
            require(device.matches(Regex("[A-Za-z0-9_-]{43}")))
            val item = JSONObject().put("device", device).put("alias", alias)
            check(storage.edit().putString(code.origin, item.toString()).commit())
        } catch (e: Exception) {
            keys.deleteEntry(alias)
            throw e
        }
        if (prior != null) keys.deleteEntry(JSONObject(prior).getString("alias"))
    }

    fun action(origin: String, op: String, target: String = ""): JSONObject {
        val entry = record(origin)
        val device = entry.getString("device")
        val body = JSONObject().put("device", device)
        val challenge = post(origin, "nonce", body)
        // Pre-0.13.4 servers only support explicit approvals. Never fall
        // back on a failed preview or treat a preview as an approval.
        if (op == "preview" && !challenge.optBoolean("preview")) return JSONObject().put("legacy", true)
        val nonce = challenge.getString("nonce")
        require(nonce.matches(Regex("[A-Za-z0-9_-]{43}")))
        val message = listOf("amber-v1", origin, device, nonce, op, target).joinToString("\n")
        val proof = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.getKey(entry.getString("alias"), null) as java.security.PrivateKey)
            update(message.toByteArray())
            encode(sign())
        }
        return post(origin, "device", body.put("nonce", nonce).put("op", op)
            .put("target", target).put("signature", proof))
    }
}
