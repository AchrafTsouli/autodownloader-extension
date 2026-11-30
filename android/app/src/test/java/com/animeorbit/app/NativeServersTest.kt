package com.animeorbit.app

import com.animeorbit.app.data.Settings
import com.animeorbit.app.player.NativeServers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeServersTest {
    private fun settings(scores: Map<String, Int>) = Settings(nativeScores = scores)

    @Test fun knownAndNeverServersAreFixed() {
        val s = settings(emptyMap())
        assertTrue(NativeServers.confirmed("hgcloud", s))
        assertTrue(NativeServers.confirmed("HGCloud", s))
        assertFalse(NativeServers.worthTrying("mega", s))
        assertEquals(emptyMap<String, Int>(), NativeServers.record(emptyMap(), "mega", true))
        assertEquals(emptyMap<String, Int>(), NativeServers.record(emptyMap(), "hgcloud", false))
    }

    @Test fun untestedServerIsTriedTwiceThenSkipped() {
        var scores = emptyMap<String, Int>()
        assertEquals("untested", NativeServers.status("videa", settings(scores)))
        scores = NativeServers.record(scores, "videa", false)
        assertTrue("one failure: still tried", NativeServers.worthTrying("videa", settings(scores)))
        scores = NativeServers.record(scores, "videa", false)
        assertFalse("two failures: embedded player only", NativeServers.worthTrying("videa", settings(scores)))
        assertEquals("web", NativeServers.status("videa", settings(scores)))
        assertEquals(-2, NativeServers.record(scores, "videa", false)["videa"])
    }

    @Test fun successMakesNativeAndOneFailureOnlyResets() {
        var scores = NativeServers.record(emptyMap(), "Yourupload", true)
        assertTrue(NativeServers.confirmed("yourupload", settings(scores)))
        scores = NativeServers.record(scores, "yourupload", false)
        assertEquals("a working server that fails once is untested again, not banned", "untested", NativeServers.status("yourupload", settings(scores)))
        scores = NativeServers.record(scores, "yourupload", true)
        assertEquals("native", NativeServers.status("yourupload", settings(scores)))
    }
}
