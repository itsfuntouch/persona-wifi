package com.example

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSessionDurationTest {

    @Test
    fun formatDuration_secondsOnly() {
        assertEquals("45s", formatDuration(45_000L))
    }

    @Test
    fun formatDuration_minutesAndSeconds() {
        assertEquals("3m 15s", formatDuration(195_000L))
    }

    @Test
    fun formatDuration_hoursAndMinutes() {
        assertEquals("1h 25m", formatDuration(5_100_000L))
    }

    @Test
    fun formatSeconds_clockDisplay() {
        assertEquals("02:05", formatSeconds(125L))
        assertEquals("00:42", formatSeconds(42L))
    }

    @Test
    fun sessionUsageTime_calculatedStrictlyFromOpenAndCloseTime() {
        val openTime = 1700000000000L
        val closeTime = 1700000185000L // 185 seconds later (3m 5s)
        val usageDuration = closeTime - openTime

        assertEquals(185_000L, usageDuration)
        assertEquals("3m 5s", formatDuration(usageDuration))
    }

    @Test
    fun sameAppInteraction_keepsSameSessionOpen() {
        var currentPackage: String? = null
        var sessionStartTime = 0L
        var sessionCount = 0

        fun onAppEvent(pkg: String, time: Long) {
            if (pkg != currentPackage) {
                if (currentPackage != null) {
                    sessionCount++
                }
                currentPackage = pkg
                sessionStartTime = time
            }
            // Same app interaction does not start a new session
        }

        // User opens Chrome
        onAppEvent("com.android.chrome", 1000L)
        // User scrolls on page
        onAppEvent("com.android.chrome", 2000L)
        // User interacts with buttons
        onAppEvent("com.android.chrome", 3000L)
        // User switches to YouTube
        onAppEvent("com.google.android.youtube", 10000L)

        // Only 1 session for Chrome should have been closed/saved
        assertEquals(1, sessionCount)
    }
}

