package com.dlaczny.runningrhythms.garmin

/**
 * Where the Garmin client sends requests. Tests point these at a local fake server.
 *
 * Sign-in is ported from the Kotlin login test (garmin-spike-kotlin): mobile SSO first, then the
 * SSO web widget (/sso/embed) as a required fallback, because the mobile sign-in answered 401 and
 * then 429 in testing while the widget worked.
 */
data class GarminEndpoints(
    val sso: String = "https://sso.garmin.com",
    val connectApi: String = "https://connectapi.garmin.com",
    /** OAuth consumer key and secret of the Garmin Connect mobile app, published by the garth project. */
    val oauthConsumer: String = "https://thegarth.s3.amazonaws.com/oauth_consumer.json",
    /** The service URL mobile SSO tickets are issued for. */
    val mobileService: String = "https://mobile.integration.garmin.com/gcm/android",
)
