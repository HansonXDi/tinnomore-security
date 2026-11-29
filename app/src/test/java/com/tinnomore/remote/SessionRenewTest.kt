package com.tinnomore.remote

import com.tinnomore.data.remote.ApiRuntime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.5.11: el token se renueva antes de vencer, sin pedir la contraseña ni insistir si el servidor no puede. */
class SessionRenewTest {
    private val hour = 60L * 60 * 1000
    private val now = 1_000L * 24 * hour

    @Test fun renewsWhenLessThanThreeDaysRemain() {
        assertTrue(ApiRuntime.shouldRenew(now + 2 * 24 * hour, now, 0L, false))
        assertTrue(ApiRuntime.shouldRenew(now + 20 * 60 * 1000, now, 0L, false))
    }

    @Test fun keepsAFreshTokenAsIs() {
        assertFalse(ApiRuntime.shouldRenew(now + 7 * 24 * hour, now, 0L, false))
    }

    @Test fun neverRenewsAnExpiredToken() {
        assertFalse(ApiRuntime.shouldRenew(now - 1, now, 0L, false))
    }

    @Test fun waitsTenMinutesBetweenAttemptsAndStopsWhenUnsupported() {
        assertFalse(ApiRuntime.shouldRenew(now + hour, now, now - 5 * 60 * 1000, false))
        assertTrue(ApiRuntime.shouldRenew(now + hour, now, now - 11 * 60 * 1000, false))
        assertFalse(ApiRuntime.shouldRenew(now + hour, now, 0L, true))
    }
}
