package com.animeorbit.app.site

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PlayerHubsTest {
    @Test fun recognisesHubPlayers() {
        assertTrue(PlayerHubs.handles("https://mid.yonaplay.net/embed/fa4597b00537d743/"))
        assertTrue(PlayerHubs.handles("https://dotplay.net/embed/9e011f2ae6095b61f3e57e16094e782a"))
        assertTrue(PlayerHubs.handles("https://app.videas.fr/embed/7e5f755b-047c-458f-9151-9b938dc7292a/"))
        assertFalse(PlayerHubs.handles("https://yonaplay.net.evil.example/embed/x"))
    }

    @Test fun readsVideasConfig() {
        val page = """<div id="videas-embed-root"></div><script id="videas-embed-config" type="application/json">{"apiBaseUrl":"/api/visitor/embed","assetType":"video","embedId":"7e5f755b","opening":"eyJ1aWQi:1xawus:d3Ib"}</script>"""
        val config = PlayerHubs.Videas.config(page)!!
        assertEquals("7e5f755b", config.getString("embedId"))
        assertEquals("eyJ1aWQi:1xawus:d3Ib", config.getString("opening"))
    }

    @Test fun decryptsYonaplayAnswer() {
        // Real answer from yonaplay's api.php (8 Dec 2026) with its session's page key.
        val data = Base64.getDecoder().decode("D4avDY2wadNyVZ835UDunsBPUfqcLm5xylq3ZKNJQfiDI9SKLJHdZzK3gIOA+sDuoMb7AlxAEaIip8noarg8ge8xshWbpYL8RFFNsWBD1DodCVUmi3s=")
        assertEquals("https://dotplay.net/embed/9e011f2ae6095b61f3e57e16094e782a",
            PlayerHubs.Yonaplay.decrypt(data, "789264faf7a4831b93547b0f1e6272c5"))
    }

    @Test fun decodesDotplayAddress() {
        assertEquals("https://archive.org/download/33_20250709/1.mp4",
            PlayerHubs.Dotplay.decode("aHR0cHM6Ly9hcmNoaXZlLm9yZy9kb3dubG9hZC8zM18yMDI1MDcwOS8xLm1wNHwxNzk2NzQxMDg0"))
    }

    @Test fun ordersServersByQuality() {
        val qualities = JSONObject("""{"sd":{"servers":[{"token":"s1"}]},"fhd":{"servers":[{"token":"f1"},{"token":"f2"}]},"4k":{"servers":[{"token":"k1"}]},"hd":{"servers":[{"token":"h1"}]}}""")
        assertEquals(listOf("f1", "f2", "h1", "s1", "k1"), PlayerHubs.Yonaplay.order(qualities, 1080))
        assertEquals(listOf("h1", "s1", "f1", "f2", "k1"), PlayerHubs.Yonaplay.order(qualities, 720))
    }
}
