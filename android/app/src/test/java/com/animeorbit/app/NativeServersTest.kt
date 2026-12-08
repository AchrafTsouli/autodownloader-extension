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
        // MEGA and videa are read by HostStreams: always native, never banned by failures.
        assertTrue(NativeServers.confirmed("mega", s))
        assertTrue(NativeServers.worthTrying("videa", settings(mapOf("videa" to -2))))
        assertEquals(emptyMap<String, Int>(), NativeServers.record(emptyMap(), "mega", true))
        assertEquals(emptyMap<String, Int>(), NativeServers.record(emptyMap(), "hgcloud", false))
    }

    @Test fun untestedServerIsTriedTwiceThenSkipped() {
        var scores = emptyMap<String, Int>()
        assertEquals("untested", NativeServers.status("newhost", settings(scores)))
        scores = NativeServers.record(scores, "newhost", false)
        assertTrue("one failure: still tried", NativeServers.worthTrying("newhost", settings(scores)))
        scores = NativeServers.record(scores, "newhost", false)
        assertFalse("two failures: embedded player only", NativeServers.worthTrying("newhost", settings(scores)))
        assertEquals("web", NativeServers.status("newhost", settings(scores)))
        assertEquals(-2, NativeServers.record(scores, "newhost", false)["newhost"])
    }

    @Test fun successMakesNativeAndOneFailureOnlyResets() {
        var scores = NativeServers.record(emptyMap(), "Otherhost", true)
        assertTrue(NativeServers.confirmed("otherhost", settings(scores)))
        scores = NativeServers.record(scores, "otherhost", false)
        assertEquals("a working server that fails once is untested again, not banned", "untested", NativeServers.status("otherhost", settings(scores)))
        scores = NativeServers.record(scores, "otherhost", true)
        assertEquals("native", NativeServers.status("otherhost", settings(scores)))
    }
}
