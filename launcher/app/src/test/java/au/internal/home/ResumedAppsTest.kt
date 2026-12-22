// SPDX-License-Identifier: GPL-3.0-only
package au.internal.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumedAppsTest {
    private val yt = "com.google.android.youtube.tv"

    @Test fun handoffThenStopLeavesNothing() {
        val r = ResumedApps()
        r.resumed(yt, ".ShellActivity", 1000)
        r.resumed(yt, ".MainActivity", 1200)
        r.stopped(yt, ".ShellActivity", 1300)
        assertEquals(setOf(yt), r.pkgs())
        r.stopped(yt, ".MainActivity", 5000)
        assertTrue(r.isEmpty)
    }

    /** The stop never came (power cut, app killed): Home covering the screen clears it. */
    @Test fun missedStopIsDroppedOnceHomeCoversTheScreen() {
        val r = ResumedApps()
        r.resumed(yt, ".MainActivity", 1000)
        assertTrue(r.dropBefore(9000))
        assertTrue(r.isEmpty)
        assertFalse(r.dropBefore(9000))
    }

    /** A timed app opened from Home just now must stay counted. */
    @Test fun appOpenedAfterHomeCameUpIsKept() {
        val r = ResumedApps()
        r.resumed(yt, ".MainActivity", 9500)
        assertFalse(r.dropBefore(9000))
        assertEquals(setOf(yt), r.pkgs())
    }

    @Test fun staleStopDoesNotRemoveANewerResume() {
        val r = ResumedApps()
        r.resumed(yt, ".MainActivity", 2000)
        r.stopped(yt, ".MainActivity", 1500)
        assertFalse(r.isEmpty)
    }
}
