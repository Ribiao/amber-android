package com.amber.browser.browser

import com.amber.browser.R
import com.amber.browser.appString
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import org.json.JSONException

internal class AccessResponse(val path: String, val status: Int) : Exception()
internal class AccessTransport(val host: String, cause: IOException) : Exception(cause)

// Avoid returning transport messages or response bodies. Both can contain private data.
internal fun accessFailure(error: Exception): String = when (error) {
    is AccessTransport -> {
        val chain = generateSequence(error.cause) { it.cause }.take(8).toList()
        val host = error.host
        when {
            chain.any { it is UnknownHostException } -> appString(R.string.access_dns, host)
            chain.any { it is CertificateException || it is SSLPeerUnverifiedException } ->
                appString(R.string.access_cert, host)
            chain.any { it is SocketTimeoutException } -> appString(R.string.access_timeout, host)
            chain.any { it is ConnectException || it is NoRouteToHostException } ->
                appString(R.string.access_connect, host)
            chain.any { it is SocketException } ->
                appString(R.string.access_reset, host)
            chain.any { it is SSLException } ->
                appString(R.string.access_https, host)
            else -> appString(R.string.access_network, host)
        }
    }
    is AccessResponse -> when (error.status) {
        401, 403 -> when (error.path) {
            "pair" -> appString(R.string.access_pair)
            "nonce" -> appString(R.string.access_nonce)
            else -> appString(R.string.access_denied)
        }
        in 300..399 -> appString(R.string.access_redirect)
        404 -> appString(R.string.access_endpoint)
        429 -> appString(R.string.access_rate)
        else -> appString(R.string.access_status, error.status)
    }
    is GeneralSecurityException, is ProviderException -> appString(R.string.access_key)
    is JSONException -> appString(R.string.access_response)
    else -> appString(R.string.access_failed)
}
