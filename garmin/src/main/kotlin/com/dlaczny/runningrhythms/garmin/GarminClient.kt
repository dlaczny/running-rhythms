package com.dlaczny.runningrhythms.garmin

import java.net.URLDecoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

/** The result of a sign-in step. */
enum class SignInResult { SIGNED_IN, MFA_REQUIRED }

/**
 * Garmin Connect, signed in as the user. Ported from garminconnect-js 0.13.0 through the Kotlin
 * login test: mobile SSO, then the SSO widget when mobile SSO is rate-limited or refused, MFA,
 * then ticket → OAuth1 → OAuth2. Calls are blocking: run them off the main thread.
 */
class GarminClient(
    private val store: TokenStore,
    private val endpoints: GarminEndpoints = GarminEndpoints(),
    private val http: OkHttpClient = defaultHttpClient(),
    /** Pause before posting the widget sign-in form, like a person typing. Tests pass zero. */
    private val humanPauseMs: () -> Long = { 3000L + (0..5000).random() },
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private companion object {
        const val CLIENT_ID = "GCM_ANDROID_DARK"
        const val OAUTH_USER_AGENT = "com.garmin.android.apps.connectmobile"
        const val API_USER_AGENT = "GCM-iOS-5.22.1.4"
        const val SSO_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"
        val PAGE_HEADERS = linkedMapOf(
            "User-Agent" to SSO_UA,
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language" to "en-US,en;q=0.9",
            "Sec-Fetch-Mode" to "navigate",
            "Sec-Fetch-Dest" to "document",
        )
        val CSRF_RE = Regex("""name="_csrf"\s+value="(.+?)"""")
        val TITLE_RE = Regex("""<title>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)
        val TICKET_RE = Regex("""\?ticket=(ST-[^"&\s]+)""")
        val MFA_VAR_RE = Regex("""var\s+(customerGuid|mfaMethod|locale|clientId|codeSentTo)\s*=\s*"([^"]*)"\s*;""")

        /** Refresh this long before the access token expires. */
        const val REFRESH_MARGIN_SEC = 300L
    }

    private class PendingMfa(val flow: String, val session: Session, val method: String, val csrf: String? = null, val referer: String? = null)

    private var pending: PendingMfa? = null
    private var consumer: OAuthConsumer? = null

    val signedIn: Boolean get() = store.load() != null

    /**
     * Called when Garmin rejects the saved sign-in for good, after the tokens were dropped. The app uses it
     * to remember that the runner has to sign in again (and to tell them so), also after a restart.
     */
    @Volatile var onSignInLost: (() -> Unit)? = null

    private fun signInLost(): Nothing {
        store.clear()
        onSignInLost?.invoke()
        throw GarminSignInExpired()
    }
    val mfaPending: Boolean get() = pending != null

    fun signOut() {
        pending = null
        store.clear()
    }

    // ---------------------------------------------------------------- sign-in

    private fun sso(path: String) = endpoints.sso.trimEnd('/') + path
    private fun loginParams() = mapOf("clientId" to CLIENT_ID, "locale" to "en-US", "service" to endpoints.mobileService)
    private fun title(html: String) = TITLE_RE.find(html)?.groupValues?.get(1)?.trim() ?: ""

    /** Signs in with the user's email and password. The password is used once and not kept. */
    fun signIn(email: String, password: CharArray): SignInResult {
        pending = null
        val s = Session(http)
        s.call(url(sso("/mobile/sso/en/sign-in"), mapOf("clientId" to CLIENT_ID)), headers = PAGE_HEADERS + ("Sec-Fetch-Site" to "none"))
        val payload = buildJsonObject {
            put("username", email)
            put("password", String(password))
            put("rememberMe", false)
            put("captchaToken", "")
        }.toString()
        fun post() = s.call(url(sso("/mobile/api/login"), loginParams()), "POST", PAGE_HEADERS, payload.toRequestBody(JSON_TYPE))
        var res = post()
        var attempt = 0
        while (res.code in setOf(408, 500, 502, 503, 504) && attempt < 3) {
            Thread.sleep(500L shl attempt)
            attempt++
            res = post()
        }
        // Mobile SSO refusing or limiting us is the known failure: the widget still works then.
        if (res.code == 429 || res.code == 401 || res.code == 403) return widgetSignIn(email, password)
        if (!res.ok) throw GarminException("Garmin sign-in failed (HTTP ${res.code}).", res.code)
        val body = parseJson(res.body, "sign-in")
        val error = body["error"] as? JsonObject
        if (error?.get("status-code")?.jsonPrimitive?.contentOrNull == "429") return widgetSignIn(email, password)
        val status = (body["responseStatus"] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull ?: "UNKNOWN"
        when (status) {
            "MFA_REQUIRED" -> {
                val method = ((body["customerMfaInfo"] as? JsonObject)?.get("mfaLastMethodUsed")?.jsonPrimitive?.contentOrNull)?.ifEmpty { null } ?: "email"
                pending = PendingMfa("mobile", s, method)
                return SignInResult.MFA_REQUIRED
            }
            "SUCCESSFUL" -> {
                val ticket = body["serviceTicketId"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null }
                    ?: throw GarminException("Garmin signed you in but sent no ticket.")
                finishSignIn(s, ticket, endpoints.mobileService)
                return SignInResult.SIGNED_IN
            }
            "INVALID_USERNAME_PASSWORD" -> throw GarminAuthException("Wrong email or password.")
            else -> throw GarminAuthException("Garmin refused the sign-in ($status).")
        }
    }

    private fun widgetParams(): Pair<Map<String, String>, Map<String, String>> {
        val base = sso("/sso")
        val embed = "$base/embed"
        val embedParams = mapOf("id" to "gauth-widget", "embedWidget" to "true", "gauthHost" to base)
        val signinParams = embedParams + mapOf(
            "gauthHost" to embed, "service" to embed, "source" to embed,
            "redirectAfterAccountLoginUrl" to embed, "redirectAfterAccountCreationUrl" to embed,
        )
        return embedParams to signinParams
    }

    private fun widgetSignIn(email: String, password: CharArray): SignInResult {
        val s = Session(http)
        val base = sso("/sso")
        val embed = "$base/embed"
        val (embedParams, signinParams) = widgetParams()
        s.call(url(embed, embedParams), headers = PAGE_HEADERS)
        val page = s.call(url("$base/signin", signinParams), headers = PAGE_HEADERS + ("Referer" to embed))
        if (page.code == 429) throw GarminRateLimited(retryAfter(page))
        val csrf = CSRF_RE.find(page.body)?.groupValues?.get(1)
            ?: throw GarminException("Garmin's sign-in page did not load (HTTP ${page.code}).", page.code)
        val referer = s.lastUrl ?: "$base/signin"
        Thread.sleep(humanPauseMs())
        val form = "username=${pct(email)}&password=${pct(String(password))}&embed=true&_csrf=${pct(csrf)}"
        val res = s.call(
            url("$base/signin", signinParams), "POST",
            PAGE_HEADERS + mapOf("content-type" to "application/x-www-form-urlencoded", "Referer" to referer),
            form.toRequestBody(FORM_TYPE),
        )
        if (res.code == 429) throw GarminRateLimited(retryAfter(res))
        val t = title(res.body)
        val lower = t.lowercase()
        if (listOf("bad gateway", "service unavailable", "cloudflare", "502", "503", "just a moment", "attention required").any { it in lower }) {
            throw GarminException("Garmin's sign-in is not available right now ($t).")
        }
        if (listOf("locked", "invalid", "incorrect", "account error").any { it in lower }) throw GarminAuthException("Wrong email or password, or the account is locked.")
        if (listOf("unable to sign in", "unable to login").any { it in lower }) throw GarminAuthException("Garmin will not let this account sign in here ($t).")
        val vars = MFA_VAR_RE.findAll(res.body).associate { it.groupValues[1] to it.groupValues[2] }
        if ("mfa" in lower || vars["mfaMethod"] != null) {
            val mfaCsrf = CSRF_RE.find(res.body)?.groupValues?.get(1) ?: throw GarminException("Garmin's code page did not load.")
            val mfaRef = s.lastUrl ?: "$base/signin"
            val m = (vars["mfaMethod"] ?: "").lowercase()
            if ((m == "email" || m == "sms") && vars["codeSentTo"] == null) {
                val j = buildJsonObject {
                    put("customerGuid", vars["customerGuid"] ?: "")
                    put("mfaMethod", vars["mfaMethod"] ?: "")
                    put("locale", vars["locale"] ?: "")
                }.toString()
                s.call(
                    url("$base/verifyMFA/mfaCode", mapOf("clientId" to (vars["clientId"] ?: ""))), "POST",
                    PAGE_HEADERS + mapOf("Accept" to "application/json, text/plain, */*", "Referer" to mfaRef),
                    j.toRequestBody(JSON_TYPE),
                )
            }
            pending = PendingMfa("widget", s, vars["mfaMethod"]?.ifEmpty { null } ?: "email", mfaCsrf, mfaRef)
            return SignInResult.MFA_REQUIRED
        }
        if (t != "Success") throw GarminException("Garmin's sign-in ended on an unexpected page ($t).")
        val ticket = TICKET_RE.find(res.body)?.groupValues?.get(1) ?: throw GarminException("Garmin signed you in but sent no ticket.")
        finishSignIn(s, ticket, embed)
        return SignInResult.SIGNED_IN
    }

    /** Sends the code Garmin emailed or texted after [signIn] returned [SignInResult.MFA_REQUIRED]. */
    fun submitMfa(code: String) {
        val p = pending ?: throw GarminSignInRequired("No sign-in is waiting for a code. Sign in again.")
        val s = p.session
        when (p.flow) {
            "mobile" -> {
                val j = buildJsonObject {
                    put("mfaMethod", p.method)
                    put("mfaVerificationCode", code.trim())
                    put("rememberMyBrowser", false)
                    put("reconsentList", JsonArray(emptyList()))
                    put("mfaSetup", false)
                }.toString()
                val res = s.call(url(sso("/mobile/api/mfa/verifyCode"), loginParams()), "POST", PAGE_HEADERS, j.toRequestBody(JSON_TYPE))
                if (res.code == 429) throw GarminRateLimited(retryAfter(res))
                if (!res.ok) throw GarminAuthException("Garmin did not accept the code (HTTP ${res.code}).")
                val body = parseJson(res.body, "code check")
                val type = (body["responseStatus"] as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull
                if (type != "SUCCESSFUL") throw GarminAuthException("Garmin did not accept the code.")
                val ticket = body["serviceTicketId"]?.jsonPrimitive?.contentOrNull?.ifEmpty { null }
                    ?: throw GarminException("Garmin accepted the code but sent no ticket.")
                finishSignIn(s, ticket, endpoints.mobileService)
            }
            else -> {
                val base = sso("/sso")
                val embed = "$base/embed"
                val form = "mfa-code=${pct(code.trim())}&embed=true&_csrf=${pct(p.csrf!!)}&fromPage=setupEnterMfaCode"
                val res = s.call(
                    url("$base/verifyMFA/loginEnterMfaCode", widgetParams().second), "POST",
                    PAGE_HEADERS + mapOf("content-type" to "application/x-www-form-urlencoded", "Referer" to p.referer!!),
                    form.toRequestBody(FORM_TYPE),
                )
                if (res.code == 429) throw GarminRateLimited(retryAfter(res))
                if (title(res.body) != "Success") throw GarminAuthException("Garmin did not accept the code.")
                val ticket = TICKET_RE.find(res.body)?.groupValues?.get(1) ?: throw GarminException("Garmin accepted the code but sent no ticket.")
                finishSignIn(s, ticket, embed)
            }
        }
        pending = null
    }

    private fun consumer(s: Session): OAuthConsumer {
        consumer?.let { return it }
        val res = s.call(url(endpoints.oauthConsumer))
        if (!res.ok) throw GarminException("Could not load the Garmin app key (HTTP ${res.code}).", res.code)
        val j = parseJson(res.body, "app key")
        return OAuthConsumer(j.getValue("consumer_key").jsonPrimitive.content, j.getValue("consumer_secret").jsonPrimitive.content)
            .also { consumer = it }
    }

    private fun finishSignIn(s: Session, ticket: String, loginUrl: String) {
        // The library visits this page to settle SSO cookies; its result does not matter.
        runCatching { s.call(url(sso("/portal/sso/embed")), headers = PAGE_HEADERS + ("Sec-Fetch-Site" to "same-origin"), referer = true) }
        val c = consumer(s)
        val preUrl = url(
            endpoints.connectApi.trimEnd('/') + "/oauth-service/oauth/preauthorized",
            linkedMapOf("ticket" to ticket, "login-url" to loginUrl, "accepts-mfa-tokens" to "true"),
        )
        val pre = s.call(preUrl, headers = mapOf("authorization" to oauth1Header("GET", preUrl, c, nowSec = nowSec()), "User-Agent" to OAUTH_USER_AGENT))
        if (pre.code == 429) throw GarminRateLimited(retryAfter(pre))
        if (!pre.ok) throw GarminException("Garmin did not issue a sign-in token (HTTP ${pre.code}).", pre.code)
        val p = pre.body.split("&").mapNotNull { it.split("=", limit = 2).takeIf { a -> a.size == 2 } }
            .associate { URLDecoder.decode(it[0], "UTF-8") to URLDecoder.decode(it[1], "UTF-8") }
        val token = p["oauth_token"] ?: throw GarminException("Garmin sent no sign-in token.")
        val secret = p["oauth_token_secret"] ?: throw GarminException("Garmin sent no sign-in token.")
        store.save(exchange(s, token, secret, p["mfa_token"]))
    }

    /** Trades the long-lived OAuth1 token for a fresh OAuth2 access token. */
    private fun exchange(s: Session, token: String, secret: String, mfaToken: String?): GarminTokens {
        val c = consumer(s)
        val exUrl = url(endpoints.connectApi.trimEnd('/') + "/oauth-service/oauth/exchange/user/2.0")
        val bodyParams = linkedMapOf("audience" to "GARMIN_CONNECT_MOBILE_ANDROID_DI")
        mfaToken?.let { bodyParams["mfa_token"] = it }
        val res = s.call(
            exUrl, "POST",
            mapOf(
                "authorization" to oauth1Header("POST", exUrl, c, token, secret, bodyParams, nowSec()),
                "User-Agent" to OAUTH_USER_AGENT,
                "content-type" to "application/x-www-form-urlencoded",
            ),
            bodyParams.entries.joinToString("&") { "${pct(it.key)}=${pct(it.value)}" }.toRequestBody(FORM_TYPE),
        )
        if (res.code == 429) throw GarminRateLimited(retryAfter(res))
        if (res.code == 401) throw GarminSignInExpired()
        if (res.code == 403) throw GarminSignInRequired("Garmin refused to renew the sign-in (HTTP 403). Try again later, or sign in again.")
        if (!res.ok) throw GarminException("Garmin did not renew the sign-in (HTTP ${res.code}).", res.code)
        val j = parseJson(res.body, "token")
        val expiresIn = j["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
        val type = j["token_type"]?.jsonPrimitive?.contentOrNull ?: "Bearer"
        return GarminTokens(
            oauth1Token = token, oauth1Secret = secret, mfaToken = mfaToken,
            accessToken = j.getValue("access_token").jsonPrimitive.content,
            tokenType = type.substring(0, 1).uppercase() + type.substring(1).lowercase(),
            expiresAt = nowSec() + expiresIn,
        )
    }

    // ---------------------------------------------------------------- API

    private val apiSession by lazy { Session(http) }

    private fun tokens(forceRefresh: Boolean = false): GarminTokens {
        val t = store.load() ?: throw GarminSignInRequired()
        if (!forceRefresh && t.expiresAt - nowSec() > REFRESH_MARGIN_SEC) return t
        return try {
            exchange(apiSession, t.oauth1Token, t.oauth1Secret, t.mfaToken).also { store.save(it) }
        } catch (e: GarminSignInExpired) {
            signInLost()
        }
    }

    /**
     * A Garmin Connect API call. Renews the access token when it is about to expire, and once more
     * if Garmin rejects it anyway.
     */
    internal fun api(method: String, path: String, body: JsonElement? = null, params: Map<String, String> = emptyMap()): Res {
        fun send(t: GarminTokens) = apiSession.call(
            url(endpoints.connectApi.trimEnd('/') + path, params), method,
            mapOf("authorization" to "${t.tokenType} ${t.accessToken}", "User-Agent" to API_USER_AGENT, "Accept" to "application/json"),
            body?.toString()?.toRequestBody(JSON_TYPE),
        )
        var res = send(tokens())
        if (res.code == 401) res = send(tokens(forceRefresh = true))
        if (res.code == 401) signInLost()
        if (res.code == 429) throw GarminRateLimited(retryAfter(res))
        return res
    }

    internal fun apiJson(method: String, path: String, body: JsonElement? = null, params: Map<String, String> = emptyMap()): JsonElement {
        val res = api(method, path, body, params)
        if (!res.ok) throw GarminException("Garmin Connect $method $path failed (HTTP ${res.code}).", res.code)
        return if (res.body.isBlank()) JsonPrimitive("") else GarminJson.parseToJsonElement(res.body)
    }
}
