package com.dlaczny.runningrhythms.garmin

import java.io.IOException
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody

internal val JSON_TYPE = "application/json".toMediaType()
internal val FORM_TYPE = "application/x-www-form-urlencoded".toMediaType()
internal val GarminJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

/** Cookies for one sign-in attempt; SSO needs them between its pages. */
internal class SessionCookies : CookieJar {
    private val cookies = mutableListOf<Cookie>()

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (c in cookies) {
            this.cookies.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }
            this.cookies.add(c)
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        cookies.removeAll { it.expiresAt < now }
        return cookies.filter { it.matches(url) }
    }
}

internal class Res(val code: Int, val body: String, val finalUrl: String, val headers: Headers) {
    val ok get() = code in 200..299
}

/** One HTTP session: a cookie jar and the last page visited (for Referer). */
internal class Session(base: OkHttpClient) {
    val client: OkHttpClient = base.newBuilder().cookieJar(SessionCookies()).followRedirects(true).followSslRedirects(true).build()
    var lastUrl: String? = null

    fun call(url: HttpUrl, method: String = "GET", headers: Map<String, String> = emptyMap(), body: RequestBody? = null, referer: Boolean = false): Res {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        if (referer) lastUrl?.let { b.header("Referer", it) }
        b.method(method, body)
        try {
            client.newCall(b.build()).execute().use { r ->
                val text = r.body?.string() ?: ""
                lastUrl = r.request.url.toString()
                return Res(r.code, text, r.request.url.toString(), r.headers)
            }
        } catch (e: IOException) {
            throw GarminNoConnection("No connection to Garmin: ${e.javaClass.simpleName}")
        }
    }
}

internal fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

internal fun url(base: String, params: Map<String, String> = emptyMap()): HttpUrl {
    val b = base.toHttpUrl().newBuilder()
    params.forEach { (k, v) -> b.setQueryParameter(k, v) }
    return b.build()
}

internal fun parseJson(text: String, what: String): JsonObject = try {
    GarminJson.parseToJsonElement(text).jsonObject
} catch (e: Exception) {
    throw GarminException("Garmin sent an unexpected page instead of data ($what).")
}

internal fun retryAfter(r: Res): Long? = r.headers["Retry-After"]?.trim()?.toLongOrNull()

/** Percent-encoding as OAuth 1.0 requires (RFC 3986). */
internal fun pct(s: String): String =
    URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")

internal data class OAuthConsumer(val key: String, val secret: String)

/** An OAuth 1.0 HMAC-SHA1 Authorization header. */
internal fun oauth1Header(
    method: String,
    url: HttpUrl,
    consumer: OAuthConsumer,
    token: String? = null,
    tokenSecret: String? = null,
    bodyParams: Map<String, String> = emptyMap(),
    nowSec: Long = System.currentTimeMillis() / 1000,
): String {
    val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    val oauth = linkedMapOf(
        "oauth_consumer_key" to consumer.key,
        "oauth_nonce" to nonce,
        "oauth_signature_method" to "HMAC-SHA1",
        "oauth_timestamp" to nowSec.toString(),
        "oauth_version" to "1.0",
    )
    if (token != null) oauth["oauth_token"] = token
    val all = mutableListOf<Pair<String, String>>()
    for (name in url.queryParameterNames) for (v in url.queryParameterValues(name)) all += name to (v ?: "")
    bodyParams.forEach { all += it.key to it.value }
    oauth.forEach { all += it.key to it.value }
    val normalized = all.map { pct(it.first) to pct(it.second) }
        .sortedWith(compareBy({ it.first }, { it.second }))
        .joinToString("&") { "${it.first}=${it.second}" }
    val port = if ((url.scheme == "https" && url.port == 443) || (url.scheme == "http" && url.port == 80)) "" else ":${url.port}"
    val baseUrl = "${url.scheme}://${url.host.lowercase()}$port${url.encodedPath}"
    val baseString = listOf(method.uppercase(), pct(baseUrl), pct(normalized)).joinToString("&")
    val key = "${pct(consumer.secret)}&${pct(tokenSecret ?: "")}"
    val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA1")) }
    val sig = Base64.getEncoder().encodeToString(mac.doFinal(baseString.toByteArray()))
    val header = (oauth + ("oauth_signature" to sig)).toSortedMap().entries.joinToString(", ") { "${pct(it.key)}=\"${pct(it.value)}\"" }
    return "OAuth $header"
}
