// SPDX-License-Identifier: GPL-3.0-only
package au.internal.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalYouTubeTest {
    private val home = "au.internal.home"
    private val yt = "com.google.android.youtube.tv"
    private val ytKids = "com.google.android.youtube.tvkids"
    private val wholphin = "com.github.damontecres.wholphin"
    private val smartTube = "app.smarttube.fdroid"
    private val netflix = "com.netflix.ninja"

    @Test fun homeToYouTubeIsKidsMode() {
        val t = ExternalYouTube(home)
        t.onHomeOnTop()
        assertFalse(t.onResumed(yt, ".ShellActivity", true, true, false, 1000))
        // ShellActivity -> MainActivity handoff must stay in kids' mode
        assertFalse(t.onResumed(yt, ".MainActivity", true, true, false, 1200))
        assertNull(t.activeBypassPkg())
    }

    @Test fun coldStartYouTubeIsKidsMode() {
        val t = ExternalYouTube(home)
        assertFalse(t.onResumed(yt, ".MainActivity", true, true, false, 1000))
        assertNull(t.activeBypassPkg())
    }

    @Test fun wholphinTrailerBypassesKidsMode() {
        val t = ExternalYouTube(home)
        t.onHomeOnTop()
        assertFalse(t.onResumed(wholphin, ".MainActivity", false, false, false, 1000))
        // Wholphin launches YouTube trailer (ShellActivity -> MainActivity)
        assertTrue(t.onResumed(yt, ".ShellActivity", true, true, false, 2000))
        assertEquals(yt, t.activeBypassPkg())
        assertTrue(t.onResumed(yt, ".MainActivity", true, true, false, 2200))
        t.onStopped(yt, ".ShellActivity")
        assertEquals(yt, t.activeBypassPkg())

        // Back to Wholphin clears active bypass, and a second trailer also bypasses
        assertFalse(t.onResumed(wholphin, ".MainActivity", false, false, false, 5000))
        assertNull(t.activeBypassPkg())
        assertTrue(t.onResumed(yt, ".MainActivity", true, true, false, 6000))
        assertEquals(yt, t.activeBypassPkg())

        // Returning Home ends bypass so opening YouTube next uses kids' mode
        t.onHomeOnTop()
        assertNull(t.activeBypassPkg())
        assertFalse(t.onResumed(yt, ".MainActivity", true, true, false, 7000))
    }

    @Test fun intentResolverBetweenWholphinAndYouTubeStillBypasses() {
        val t = ExternalYouTube(home)
        assertFalse(t.onResumed(wholphin, ".MainActivity", false, false, false, 1000))
        assertFalse(t.onResumed("android", ".ResolverActivity", false, false, false, 1500))
        assertFalse(t.onResumed("com.android.intentresolver", ".ChooserActivity", false, false, false, 1600))
        assertTrue(t.onResumed(yt, ".MainActivity", true, true, false, 2000))
        assertEquals(yt, t.activeBypassPkg())
    }

    @Test fun mappedRemoteButtonFromWholphinStillUsesKidsMode() {
        val t = ExternalYouTube(home)
        assertFalse(t.onResumed(wholphin, ".MainActivity", false, false, false, 1000))
        // WatchActivity calls noteHomeLaunch before starting YouTube
        t.noteHomeLaunch(yt, 2000)
        assertFalse(t.onResumed(yt, ".ShellActivity", true, true, false, 2300))
        assertFalse(t.onResumed(yt, ".MainActivity", true, true, false, 2500))
        assertNull(t.activeBypassPkg())
    }

    @Test fun timedOrGrownUpAppCannotBypassYouTube() {
        val t = ExternalYouTube(home)
        assertFalse(t.onResumed(ytKids, ".MainActivity", true, true, false, 1000))
        assertFalse(t.onResumed(yt, ".MainActivity", true, true, false, 2000))
        assertNull(t.activeBypassPkg())

        assertFalse(t.onResumed(smartTube, ".MainActivity", false, false, true, 3000))
        assertFalse(t.onResumed(yt, ".MainActivity", true, true, false, 4000))
        assertNull(t.activeBypassPkg())
    }

    @Test fun nonYouTubeTimedAppFromWholphinDoesNotBypass() {
        val t = ExternalYouTube(home)
        assertFalse(t.onResumed(wholphin, ".MainActivity", false, false, false, 1000))
        assertFalse(t.onResumed(netflix, ".MainActivity", true, false, false, 2000))
        assertNull(t.activeBypassPkg())
    }

    @Test fun frameHolderDoesNotDisturbCallerOrBypass() {
        val t = ExternalYouTube(home)
        assertFalse(t.onResumed(wholphin, ".MainActivity", false, false, false, 1000))
        assertFalse(t.onResumed(home, "au.internal.home.FrameHolder", false, false, false, 1500))
        assertTrue(t.onResumed(yt, ".MainActivity", true, true, false, 2000))
    }
}
