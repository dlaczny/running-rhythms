package com.dlaczny.runningrhythms.garmin

/** Something went wrong talking to Garmin. [message] is safe to show: it never holds credentials. */
open class GarminException(message: String, val status: Int? = null) : Exception(message)

/** Wrong email or password, a locked account, or a rejected MFA code. */
class GarminAuthException(message: String) : GarminException(message)

/** Not signed in, or the saved sign-in no longer works: the user has to sign in again. */
open class GarminSignInRequired(message: String = "Sign in to Garmin Connect.") : GarminException(message)

/** Garmin rejected the saved sign-in for good (it expired or was revoked). The saved tokens are dropped. */
class GarminSignInExpired(message: String = "Your Garmin sign-in has expired. Sign in again.") : GarminSignInRequired(message)

/** Garmin is limiting requests. Try again after [retryAfterSec] seconds when known. */
class GarminRateLimited(val retryAfterSec: Long?) :
    GarminException("Garmin is limiting requests right now. Try again in a few minutes.", 429)

/** Garmin could not be reached at all: no network, or the connection broke. */
class GarminNoConnection(message: String) : GarminException(message)
