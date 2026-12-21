package com.amber.browser.browser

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
            chain.any { it is UnknownHostException } -> "无法解析 $host，请检查 DNS 或切换网络。"
            chain.any { it is CertificateException || it is SSLPeerUnverifiedException } ->
                "$host 的 HTTPS 证书未通过验证，请检查设备时间和服务器证书。"
            chain.any { it is SocketTimeoutException } -> "连接 $host 超时，请切换网络或稍后重试。"
            chain.any { it is ConnectException || it is NoRouteToHostException } ->
                "无法连接 $host，请用系统浏览器检查该地址是否可访问。"
            chain.any { it is SocketException } ->
                "与 $host 的连接中断或被重置，请切换网络后再试。"
            chain.any { it is SSLException } ->
                "无法与 $host 建立 HTTPS 连接，请用系统浏览器检查该地址。"
            else -> "与 $host 通信失败，请检查网络后重试。"
        }
    }
    is AccessResponse -> when (error.status) {
        401, 403 -> when (error.path) {
            "pair" -> "服务器拒绝配对。请检查配对码是否过期、已使用或被新码替换。"
            "nonce" -> "服务器未接受本机授权，请检查绑定是否已被移除。"
            else -> "服务器拒绝授权，请刷新二维码或检查设备绑定。"
        }
        in 300..399 -> "服务器要求跳转，已停止请求。请确认二维码中的 HTTPS 域名。"
        404 -> "找不到认证接口，请确认服务器域名和 Amber Web 版本。"
        429 -> "请求过于频繁，请稍后重试。"
        else -> "服务器返回 HTTP ${error.status}，请检查服务状态。"
    }
    is GeneralSecurityException, is ProviderException -> "无法使用手机安全密钥，请解锁设备后重试。"
    is JSONException -> "服务器响应格式不正确，请检查域名和反向代理。"
    else -> "未能完成授权，请检查手机存储和服务器配置。"
}
