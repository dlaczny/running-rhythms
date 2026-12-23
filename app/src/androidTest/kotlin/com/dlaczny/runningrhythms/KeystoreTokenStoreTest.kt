package com.dlaczny.runningrhythms

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dlaczny.runningrhythms.garmin.GarminTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeystoreTokenStoreTest {
    @Test fun savesEncryptedAndReadsBack() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = KeystoreTokenStore(ctx)
        val t = GarminTokens("tok1", "sec1", null, "access-xyz", "Bearer", 123)
        store.save(t)
        assertEquals(t, KeystoreTokenStore(ctx).load())
        val raw = ctx.getSharedPreferences("garmin", 0).getString("tokens", "")!!
        assertFalse(raw.contains("access-xyz"))
        store.clear()
        assertNull(store.load())
    }
}
