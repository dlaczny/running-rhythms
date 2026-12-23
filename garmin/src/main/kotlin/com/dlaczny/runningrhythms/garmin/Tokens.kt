package com.dlaczny.runningrhythms.garmin

import kotlinx.serialization.Serializable

/**
 * A Garmin sign-in. The OAuth1 token lasts about a year and is used to get new OAuth2 tokens, which
 * last about a day. The password is never kept.
 */
@Serializable
data class GarminTokens(
    val oauth1Token: String,
    val oauth1Secret: String,
    val mfaToken: String? = null,
    val accessToken: String,
    val tokenType: String = "Bearer",
    /** Epoch seconds when [accessToken] expires. */
    val expiresAt: Long,
)

/** Keeps the sign-in between app starts. On the phone this is encrypted with the Android Keystore. */
interface TokenStore {
    fun load(): GarminTokens?
    fun save(tokens: GarminTokens)
    fun clear()
}

class MemoryTokenStore(private var tokens: GarminTokens? = null) : TokenStore {
    override fun load() = tokens
    override fun save(tokens: GarminTokens) { this.tokens = tokens }
    override fun clear() { tokens = null }
}
