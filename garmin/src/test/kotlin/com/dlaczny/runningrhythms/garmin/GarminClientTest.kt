package com.dlaczny.runningrhythms.garmin

import com.dlaczny.runningrhythms.domain.SimpleStep
import com.dlaczny.runningrhythms.domain.SimpleStepKind
import com.dlaczny.runningrhythms.domain.Workout
import com.dlaczny.runningrhythms.domain.WorkoutType
import java.util.concurrent.ConcurrentLinkedQueue
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** The sign-in and API calls against a fake Garmin that answers like the real one did in testing. */
class GarminClientTest {
    private lateinit var server: MockWebServer
    private val seen = ConcurrentLinkedQueue<String>()
    private var mobileLogin: () -> MockResponse = { json("""{"responseStatus":{"type":"SUCCESSFUL"},"serviceTicketId":"ST-mobile"}""") }
    private var widgetSignin: () -> MockResponse = { html("Success", """<a href="x?ticket=ST-widget">""") }
    private var exchangeCount = 0
    private var exchangeStatus = 200
    private var expiresIn = 3600
    private var apiStatus: (String) -> Int = { 200 }
    private var now = 1_000_000L

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("content-type", "application/json").setBody(body)
    private fun html(title: String, extra: String = "") = MockResponse().setBody("<html><head><title>$title</title></head><body>$extra</body></html>")

    @BeforeEach
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                seen += "${request.method} $path"
                return when (path) {
                    "/mobile/sso/en/sign-in" -> html("Sign in")
                    "/mobile/api/login" -> mobileLogin()
                    "/mobile/api/mfa/verifyCode" ->
                        if (request.body.readUtf8().contains("\"123456\"")) json("""{"responseStatus":{"type":"SUCCESSFUL"},"serviceTicketId":"ST-mfa"}""")
                        else json("""{"responseStatus":{"type":"INVALID_MFA_CODE"}}""")
                    "/sso/embed" -> html("GAuth Embedded")
                    "/sso/signin" -> if (request.method == "GET") html("Sign In", """<input name="_csrf" value="csrf1"/>""") else widgetSignin()
                    "/sso/verifyMFA/mfaCode" -> json("{}")
                    "/sso/verifyMFA/loginEnterMfaCode" -> html("Success", """<a href="x?ticket=ST-widget-mfa">""")
                    "/portal/sso/embed" -> html("ok")
                    "/oauth_consumer.json" -> json("""{"consumer_key":"ck","consumer_secret":"cs"}""")
                    "/oauth-service/oauth/preauthorized" -> {
                        assertTrue(request.getHeader("authorization")!!.startsWith("OAuth "))
                        MockResponse().setBody("oauth_token=t1&oauth_token_secret=s1")
                    }
                    "/oauth-service/oauth/exchange/user/2.0" -> {
                        exchangeCount++
                        if (exchangeStatus != 200) return MockResponse().setResponseCode(exchangeStatus)
                        json("""{"access_token":"a$exchangeCount","token_type":"bearer","expires_in":$expiresIn}""")
                    }
                    else -> {
                        val code = apiStatus(path)
                        when {
                            code == 429 -> MockResponse().setResponseCode(429).setHeader("Retry-After", "120")
                            code != 200 -> MockResponse().setResponseCode(code)
                            path == "/workout-service/workout" -> json("""{"workoutId":777}""")
                            path.startsWith("/workout-service/schedule/") -> json("""{"workoutScheduleId":1}""")
                            path.startsWith("/activitylist-service") -> json(
                                """[{"activityId":1,"activityName":"Morning Run","startTimeLocal":"2026-12-19 07:00:00","activityType":{"typeKey":"running"},
                                   "distance":10000.0,"duration":2900.5,"averageHR":150.0,"fastestSplit_5000":1400.0,"fastestSplit_1000":0},
                                   {"activityName":"broken"}]""",
                            )
                            else -> MockResponse().setResponseCode(204)
                        }
                    }
                }
            }
        }
        server.start()
    }

    @AfterEach fun stop() = server.shutdown()

    private val store = MemoryTokenStore()

    private fun client(): GarminClient {
        val base = server.url("/").toString().trimEnd('/')
        return GarminClient(
            store,
            GarminEndpoints(sso = base, connectApi = base, oauthConsumer = "$base/oauth_consumer.json", mobileService = "$base/gcm/android"),
            humanPauseMs = { 0 },
            nowSec = { now },
        )
    }

    @Test
    fun `mobile sign-in stores tokens without the password`() {
        val c = client()
        assertEquals(SignInResult.SIGNED_IN, c.signIn("me@example.com", "secret".toCharArray()))
        val t = store.load()!!
        assertEquals("t1", t.oauth1Token)
        assertEquals("a1", t.accessToken)
        assertEquals("Bearer", t.tokenType)
        assertEquals(now + 3600, t.expiresAt)
        assertFalse(GarminJson.encodeToString(GarminTokens.serializer(), t).contains("secret\""))
        assertFalse(seen.any { it.contains("/sso/signin") })
    }

    @Test
    fun `mobile MFA asks for a code and rejects a wrong one`() {
        mobileLogin = { json("""{"responseStatus":{"type":"MFA_REQUIRED"},"customerMfaInfo":{"mfaLastMethodUsed":"email"}}""") }
        val c = client()
        assertEquals(SignInResult.MFA_REQUIRED, c.signIn("me@example.com", "pw".toCharArray()))
        assertTrue(c.mfaPending)
        assertThrows<GarminAuthException> { c.submitMfa("000000") }
        c.submitMfa("123456")
        assertTrue(c.signedIn)
    }

    @Test
    fun `rate-limited mobile sign-in falls back to the widget, with MFA`() {
        mobileLogin = { MockResponse().setResponseCode(429) }
        widgetSignin = { html("Enter MFA code", """<input name="_csrf" value="csrf2"/><script>var mfaMethod = "email";</script>""") }
        val c = client()
        assertEquals(SignInResult.MFA_REQUIRED, c.signIn("me@example.com", "pw".toCharArray()))
        assertTrue(seen.contains("POST /sso/verifyMFA/mfaCode"))
        c.submitMfa("123456")
        assertTrue(c.signedIn)
        assertTrue(seen.contains("POST /sso/verifyMFA/loginEnterMfaCode"))
    }

    @Test
    fun `wrong password on the widget`() {
        mobileLogin = { MockResponse().setResponseCode(401) }
        widgetSignin = { html("Invalid sign in") }
        assertThrows<GarminAuthException> { client().signIn("me@example.com", "pw".toCharArray()) }
        assertNull(store.load())
    }

    @Test
    fun `access token is renewed before it expires and after a 401`() {
        val c = client()
        c.signIn("me@example.com", "pw".toCharArray())
        val service = GarminService(c)
        service.remove(1)
        assertEquals(1, exchangeCount)
        now += 3600 - 100 // within the refresh margin
        service.remove(1)
        assertEquals(2, exchangeCount)
        var first = true
        apiStatus = { if (first) { first = false; 401 } else 200 }
        service.remove(1)
        assertEquals(3, exchangeCount)
    }

    @Test
    fun `rate limit on the API is reported with its wait`() {
        val c = client()
        c.signIn("me@example.com", "pw".toCharArray())
        apiStatus = { 429 }
        val e = assertThrows<GarminRateLimited> { GarminService(c).runsSince("2026-12-01") }
        assertEquals(120L, e.retryAfterSec)
    }

    @Test
    fun `pushing re-sends by deleting first, then creates and schedules`() {
        val c = client()
        c.signIn("me@example.com", "pw".toCharArray())
        val w = Workout(
            "w1", "2026-12-23", WorkoutType.EASY, "5km Easy Run", "", listOf(SimpleStep(SimpleStepKind.RUN, distanceM = 5000.0)), 5.0, 1800.0,
            garmin = com.dlaczny.runningrhythms.domain.GarminLink(555, "2026-12-22", "x"),
        )
        seen.clear()
        val link = GarminService(c).push(w)
        assertEquals(777L, link.workoutId)
        assertEquals("2026-12-23", link.scheduledDate)
        assertEquals(listOf("DELETE /workout-service/workout/555", "POST /workout-service/workout", "POST /workout-service/schedule/777"), seen.toList())
    }

    @Test
    fun `a workout that could not be scheduled is deleted again`() {
        val c = client()
        c.signIn("me@example.com", "pw".toCharArray())
        apiStatus = { if (it.startsWith("/workout-service/schedule/")) 500 else 200 }
        val w = Workout("w1", "2026-12-23", WorkoutType.EASY, "5km Easy Run", "", listOf(SimpleStep(SimpleStepKind.RUN, distanceM = 5000.0)), 5.0, 1800.0)
        seen.clear()
        assertThrows<GarminException> { GarminService(c).push(w) }
        assertEquals("DELETE /workout-service/workout/777", seen.last())
    }

    @Test
    fun `reads runs and skips broken entries`() {
        val c = client()
        c.signIn("me@example.com", "pw".toCharArray())
        val runs = GarminService(c).runsSince("2026-12-01")
        assertEquals(1, runs.size)
        assertEquals(mapOf("5000" to 1400.0), runs[0].bestEfforts)
        assertEquals("2026-12-19", runs[0].date)
    }

    @Test
    fun `a rejected renewal drops the sign-in and tells the app`() {
        val c = client()
        c.signIn("me@example.com", "pw".toCharArray())
        var lost = 0
        c.onSignInLost = { lost++ }
        now += 7200
        exchangeStatus = 401
        assertThrows<GarminSignInExpired> { GarminService(c).runsSince("2026-12-01") }
        assertEquals(1, lost)
        assertNull(store.load())
        assertFalse(c.signedIn)
    }

    @Test
    fun `a blocked renewal keeps the sign-in`() {
        val c = client()
        c.signIn("me@example.com", "pw".toCharArray())
        var lost = 0
        c.onSignInLost = { lost++ }
        now += 7200
        exchangeStatus = 403
        val e = assertThrows<GarminSignInRequired> { GarminService(c).runsSince("2026-12-01") }
        assertFalse(e is GarminSignInExpired)
        assertEquals(0, lost)
        assertTrue(c.signedIn)
    }

    @Test
    fun `not signed in`() {
        assertThrows<GarminSignInRequired> { GarminService(client()).runsSince("2026-12-01") }
    }
}

class GarminLapsTest {
    @org.junit.jupiter.api.Test
    fun `splits become laps in order and empty ones are dropped`() {
        val raw = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"lapDTOs":[{"distance":1500.0,"duration":540.0,"averageHR":120.0,"intensityType":"WARMUP","wktStepIndex":0},
                {"distance":1000.0,"duration":225.0,"averageHR":165.0,"intensityType":"INTERVAL","wktStepIndex":1},
                {"duration":0.0,"distance":0.0}]}""",
        ) as kotlinx.serialization.json.JsonObject
        val laps = GarminService.normaliseLaps(raw)
        org.junit.jupiter.api.Assertions.assertEquals(2, laps.size)
        org.junit.jupiter.api.Assertions.assertEquals("INTERVAL", laps[1].intensity)
        org.junit.jupiter.api.Assertions.assertEquals(1, laps[1].stepIndex)
        org.junit.jupiter.api.Assertions.assertEquals(165.0, laps[1].avgHr)
    }
}
