package com.animeorbit.app.site

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbedHostsTest {
    @Test fun recognisesHostPlayers() {
        assertTrue(EmbedHosts.handles("https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz012345/preview"))
        assertTrue(EmbedHosts.handles("https://my.mail.ru/video/embed/1234567890123456789"))
        assertTrue(EmbedHosts.handles("https://www.yourupload.com/embed/abcDEF123"))
        assertTrue(EmbedHosts.handles("https://www.mp4upload.com/embed-abc123.html"))
        assertTrue(EmbedHosts.handles("https://www.4shared.com/web/embed/file/AbCdEf"))
        assertFalse(EmbedHosts.handles("https://witanime.site/watch/stream-gate/abc"))
        assertFalse(EmbedHosts.handles("https://evil.example/yourupload.com"))
    }

    @Test fun unpacksPackedScripts() {
        // packer('player.src({src:"https://a1.host.com/d/xyz/video.mp4"})') with radix 10.
        val words = listOf("player", "src", "https", "a1", "host", "com", "d", "xyz", "video", "mp4")
        val html = "<script>eval(function(p,a,c,k,e,d){return p}('0.1({1:\"2://3.4.5/6/7/8.9\"})',10,10,'${words.joinToString("|")}'.split('|'),0,{}))</script>"
        assertEquals("""player.src({src:"https://a1.host.com/d/xyz/video.mp4"})""", EmbedHosts.Packer.unpackAll(html))
        assertEquals("https://a1.host.com/d/xyz/video.mp4", EmbedHosts.Page.find(html))
    }

    @Test fun packerUsesBase62Digits() {
        val words = MutableList(40) { "" }.apply { this[37] = "found" }
        assertEquals("found", EmbedHosts.Packer.unpack("B", 62, 40, words))
    }

    @Test fun findsVideoAddressInPages() {
        assertEquals("https://cdn.example.com/v/1.mp4?token=a&b=c",
            EmbedHosts.Page.find("""<meta property="og:video" content="https://cdn.example.com/v/1.mp4?token=a&amp;b=c">"""))
        assertEquals("https://s1.example.com/hls/master.m3u8?t=1",
            EmbedHosts.Page.find("""var a="https:\/\/x.example.com\/ads\/pre.mp4"; file:"https:\/\/s1.example.com\/hls\/master.m3u8?t=1""""))
        assertNull(EmbedHosts.Page.find("<html>no video here</html>"))
    }

    @Test fun picksDriveTranscode() {
        val json = JSONObject("""{"mediaStreamingData":{"formatStreamingData":{"progressiveTranscodes":[
            {"url":"https://v.example/360","transcodeMetadata":{"height":360}},
            {"url":"https://v.example/720","transcodeMetadata":{"height":720}},
            {"url":"https://v.example/1080","transcodeMetadata":{"height":1080}}]}}}""")
        assertEquals("https://v.example/720", EmbedHosts.Drive.pick(json, 720))
        assertEquals("https://v.example/360", EmbedHosts.Drive.pick(json, 240))
    }

    @Test fun picksMailRuFile() {
        val json = JSONObject("""{"videos":[{"key":"360p","url":"//cdn.mail.ru/360.mp4"},{"key":"720p","url":"//cdn.mail.ru/720.mp4"}]}""")
        assertEquals("https://cdn.mail.ru/720.mp4", EmbedHosts.MailRu.pick(json, 1080))
        assertEquals("https://cdn.mail.ru/360.mp4", EmbedHosts.MailRu.pick(json, 480))
    }
}
