package com.animeorbit.app

import com.animeorbit.app.cast.Dlna
import com.animeorbit.app.cast.HlsRewrite
import com.animeorbit.app.cast.HlsRewrite.Kind
import com.animeorbit.app.cast.LanHttp
import com.animeorbit.app.cast.Mime
import com.animeorbit.app.cast.RelayMedia
import com.animeorbit.app.cast.RelayRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class CastProtocolTest {
    /** Records what the rewriter registers, numbering addresses like the relay does. */
    private class Registry {
        val seen = LinkedHashMap<String, Kind>()
        fun register(url: String, kind: Kind): String {
            if (url !in seen) seen[url] = kind
            return "r${seen.keys.indexOf(url)}.${kind.extension}"
        }
    }

    private val master = """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Japanese",URI="audio/ja.m3u8"
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",URI="audio/en.m3u8"
        #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="Arabic",URI="subs/ar.m3u8"
        #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=854x480,AUDIO="aud",SUBTITLES="subs"
        480/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1920x1080,AUDIO="aud",SUBTITLES="subs"
        https://cdn2.example/1080/master.txt?token=a b
        #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=90000,URI="480/iframes.m3u8"
    """.trimIndent()

    @Test fun masterPlaylistPointsEverythingAtTheRelay() {
        val registry = Registry()
        val out = HlsRewrite.rewrite(master, "https://cdn.example/hls/ep1/master.m3u8", register = registry::register)
        assertEquals(Kind.PLAYLIST, registry.seen["https://cdn.example/hls/ep1/audio/ja.m3u8"])
        assertEquals(Kind.SUBTITLE_PLAYLIST, registry.seen["https://cdn.example/hls/ep1/subs/ar.m3u8"])
        assertEquals(Kind.PLAYLIST, registry.seen["https://cdn.example/hls/ep1/480/index.m3u8"])
        // Absolute addresses stay on their own host; disguised playlists still count as playlists.
        assertEquals(Kind.PLAYLIST, registry.seen["https://cdn2.example/1080/master.txt?token=a%20b"])
        assertEquals(Kind.PLAYLIST, registry.seen["https://cdn.example/hls/ep1/480/iframes.m3u8"])
        assertFalse("no host address may remain", out.contains("example"))
        assertTrue(out.contains("URI=\"r0.m3u8\""))
        assertTrue(out.lines().contains("#EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1920x1080,AUDIO=\"aud\",SUBTITLES=\"subs\""))
    }

    @Test fun savedEpisodesOfferOnlyWhatWasDownloaded() {
        val registry = Registry()
        val out = HlsRewrite.rewrite(master, "https://cdn.example/hls/ep1/master.m3u8", HlsRewrite.Keep(variant = 1, audio = listOf(1), subtitles = emptyList()),
            register = registry::register)
        assertEquals(listOf(
            "https://cdn.example/hls/ep1/audio/en.m3u8",
            "https://cdn2.example/1080/master.txt?token=a%20b"
        ), registry.seen.keys.toList())
        assertEquals(1, out.lines().count { it.startsWith("#EXT-X-STREAM-INF") })
        assertFalse(out.contains("SUBTITLES\",") || out.contains("TYPE=SUBTITLES"))
        assertFalse(out.contains("I-FRAME"))
    }

    @Test fun mediaPlaylistSegmentsKeysAndInitSegments() {
        val ts = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXT-X-KEY:METHOD=AES-128,URI="../keys/k1.bin",IV=0x0102
            #EXTINF:6.0,
            seg-1.jpg
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:5.5,
            /abs/seg-2.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val registry = Registry()
        val out = HlsRewrite.rewrite(ts, "https://cdn.example/hls/ep1/1080/index.m3u8", register = registry::register)
        assertEquals(mapOf(
            "https://cdn.example/hls/ep1/keys/k1.bin" to Kind.KEY,
            "https://cdn.example/hls/ep1/1080/seg-1.jpg" to Kind.SEGMENT,
            "https://cdn.example/abs/seg-2.ts" to Kind.SEGMENT
        ), registry.seen)
        assertTrue(out.contains("#EXT-X-KEY:METHOD=AES-128,URI=\"r0.key\",IV=0x0102"))
        assertTrue(out.contains("#EXT-X-KEY:METHOD=NONE\n"))
        assertTrue(out.trimEnd().endsWith("#EXT-X-ENDLIST"))

        val fmp4 = "#EXTM3U\r\n#EXT-X-MAP:URI=\"init.mp4\"\r\n#EXTINF:4,\r\nchunk1.m4s\r\n"
        val second = Registry()
        HlsRewrite.rewrite(fmp4, "https://cdn.example/v/index.m3u8", register = second::register)
        assertEquals(mapOf("https://cdn.example/v/init.mp4" to Kind.INIT, "https://cdn.example/v/chunk1.m4s" to Kind.FMP4_SEGMENT), second.seen)

        val subs = Registry()
        HlsRewrite.rewrite("#EXTM3U\n#EXTINF:60,\nar-1.vtt\n", "https://cdn.example/subs/ar.m3u8", subtitlePlaylist = true, register = subs::register)
        assertEquals(Kind.SUBTITLE, subs.seen.values.single())
    }

    @Test fun playlistHelpers() {
        assertTrue(HlsRewrite.looksLikePlaylist("﻿#EXTM3U\n".toByteArray()))
        assertFalse(HlsRewrite.looksLikePlaylist(byteArrayOf(0x47, 0x40, 0x11)))
        assertEquals("AUDIO", HlsRewrite.attribute("#EXT-X-MEDIA:TYPE=AUDIO,NAME=\"a,b\"", "TYPE"))
        assertEquals("a,b", HlsRewrite.attribute("#EXT-X-MEDIA:TYPE=AUDIO,NAME=\"a,b\"", "NAME"))
        assertNull(HlsRewrite.attribute("#EXT-X-MEDIA:TYPE=AUDIO", "URI"))
        assertTrue(HlsRewrite.isMultivariant(master))
    }

    @Test fun lanResponsesInEveryFraming() {
        fun parse(raw: String) = LanHttp.readResponse(raw.byteInputStream())
        val sized = parse("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nContent-Type: text/xml\r\n\r\nhello-extra")
        assertEquals(200, sized.status)
        assertEquals("hello", sized.body)
        assertEquals("text/xml", sized.header("Content-Type"))
        assertEquals("Wikipedia", parse("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n4\r\nWiki\r\n5;x=1\r\npedia\r\n0\r\n\r\n").body)
        assertEquals("until close", parse("HTTP/1.0 500 Internal Server Error\nServer: TV\n\nuntil close").body)
    }

    @Test fun onlyHomeNetworkAddressesAreContacted() {
        assertTrue(LanHttp.isLanAddress(InetAddress.getByName("192.168.1.20")))
        assertTrue(LanHttp.isLanAddress(InetAddress.getByName("10.0.0.5")))
        assertTrue(LanHttp.isLanAddress(InetAddress.getByName("172.20.1.1")))
        assertTrue(LanHttp.isLanAddress(InetAddress.getByName("fd12:3456::1")))
        assertFalse(LanHttp.isLanAddress(InetAddress.getByName("8.8.8.8")))
        assertFalse(LanHttp.isLanAddress(InetAddress.getByName("2001:4860::8888")))
    }

    @Test fun ssdpAnswers() {
        val answer = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLOCATION: http://192.168.1.20:9197/dmr\r\n" +
            "ST: urn:schemas-upnp-org:service:AVTransport:1\r\nUSN: uuid:abc::urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n"
        assertEquals("http://192.168.1.20:9197/dmr", Dlna.parseSsdp(answer)!!["location"])
        assertNull(Dlna.parseSsdp("M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\n\r\n"))
        val search = Dlna.searchMessage(Dlna.AV_TRANSPORT)
        assertTrue(search.startsWith("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n"))
        assertTrue(search.endsWith("ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n"))
    }

    @Test fun deviceDescriptions() {
        val samsung = """
            <?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:sec="http://www.sec.co.kr/dlna">
              <device>
                <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                <friendlyName>[TV] Living Room &amp; Kitchen</friendlyName>
                <manufacturer>Samsung Electronics</manufacturer>
                <modelName>UE55TU7100</modelName>
                <UDN>uuid:0a1b-2c3d</UDN>
                <serviceList>
                  <service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <controlURL>/upnp/control/RenderingControl1</controlURL></service>
                  <service><serviceType>urn:schemas-upnp-org:service:ConnectionManager:1</serviceType>
                    <controlURL>/upnp/control/ConnectionManager1</controlURL></service>
                  <service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/upnp/control/AVTransport1</controlURL></service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val tv = Dlna.parseDescription(samsung, "http://192.168.1.20:9197/dmr")!!
        assertEquals("[TV] Living Room & Kitchen", tv.name)
        assertEquals("Samsung Electronics UE55TU7100", tv.model)
        assertEquals("uuid:0a1b-2c3d", tv.udn)
        assertEquals("http://192.168.1.20:9197/upnp/control/AVTransport1", tv.avTransportUrl)
        assertEquals("http://192.168.1.20:9197/upnp/control/RenderingControl1", tv.renderingControlUrl)

        // URLBase wins over the description address; prefixed tags are read too.
        val lg = "<root><URLBase>http://192.168.1.30:1234/</URLBase><device><friendlyName>LG</friendlyName><serviceList>" +
            "<service><serviceType>urn:schemas-upnp-org:service:AVTransport:2</serviceType><controlURL>AVTransport/ctrl</controlURL></service>" +
            "</serviceList></device></root>"
        assertEquals("http://192.168.1.30:1234/AVTransport/ctrl", Dlna.parseDescription(lg, "http://192.168.1.30:1999/desc.xml")!!.avTransportUrl)
        // A speaker or media server without AVTransport is not a TV.
        assertNull(Dlna.parseDescription("<root><device><friendlyName>NAS</friendlyName><serviceList></serviceList></device></root>", "http://192.168.1.40/"))
    }

    @Test fun soapMessagesAndAnswers() {
        val envelope = Dlna.soapEnvelope(Dlna.AV_TRANSPORT, "SetAVTransportURI",
            listOf("InstanceID" to "0", "CurrentURI" to "http://192.168.1.5:4000/s/a/video.ts?t=1&x=2", "CurrentURIMetaData" to "<DIDL-Lite/>"))
        assertTrue(envelope.contains("<u:SetAVTransportURI xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">"))
        assertTrue(envelope.contains("<CurrentURI>http://192.168.1.5:4000/s/a/video.ts?t=1&amp;x=2</CurrentURI>"))
        assertTrue(envelope.contains("<CurrentURIMetaData>&lt;DIDL-Lite/&gt;</CurrentURIMetaData>"))

        val position = "<s:Envelope><s:Body><u:GetPositionInfoResponse xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
            "<Track>1</Track><TrackDuration>0:23:40</TrackDuration><RelTime>00:01:05.500</RelTime>" +
            "</u:GetPositionInfoResponse></s:Body></s:Envelope>"
        assertEquals(65_500L, Dlna.parseTime(Dlna.tag(position, "RelTime")))
        assertEquals(1_420_000L, Dlna.parseTime(Dlna.tag(position, "TrackDuration")))
        assertNull(Dlna.parseTime("NOT_IMPLEMENTED"))
        assertEquals("PLAYING", Dlna.tag("<s:Body><u:R><CurrentTransportState>PLAYING</CurrentTransportState></u:R></s:Body>", "CurrentTransportState"))
        assertEquals(701, Dlna.faultCode("<s:Fault><detail><UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\"><errorCode>701</errorCode></UPnPError></detail></s:Fault>"))
        assertEquals("1:02:03", Dlna.formatTime(3_723_999))
        assertEquals("0:00:00", Dlna.formatTime(-5))
    }

    @Test fun didlDescribesTheVideo() {
        val didl = Dlna.didl("Frieren & Fern <E5>", "http://192.168.1.5:4000/s/a/video.ts?t=0&b=1", Mime.TS, 1_425_000, "https://images.example/p.jpg", seekable = false)
        assertTrue(didl.contains("<dc:title>Frieren &amp; Fern &lt;E5&gt;</dc:title>"))
        assertTrue(didl.contains("protocolInfo=\"http-get:*:video/mp2t:DLNA.ORG_OP=00;"))
        assertTrue(didl.contains("duration=\"0:23:45.000\""))
        assertTrue(didl.contains(">http://192.168.1.5:4000/s/a/video.ts?t=0&amp;b=1</res>"))
        assertTrue(Dlna.didl("x", "http://a/v.mp4", "video/mp4", 0, "", seekable = true).contains("DLNA.ORG_OP=01;"))
    }

    @Test fun relayRequestsAndRanges() {
        val request = RelayRequest.parse("GET /secret/abc/video.ts?t=125&x=1 HTTP/1.1", mapOf("range" to "bytes=0-"))!!
        assertEquals("GET", request.method)
        assertEquals("secret", request.secret)
        assertEquals("abc", request.id)
        assertEquals("video.ts", request.name)
        assertEquals("125", request.query["t"])
        assertEquals(0L..Long.MAX_VALUE, request.range)
        assertNull(RelayRequest.parse("GET /favicon.ico HTTP/1.1", emptyMap()))
        assertEquals(100L..199L, RelayRequest.parseRange("bytes=100-199"))
        assertNull(RelayRequest.parseRange("bytes=-500"))
        assertNull(RelayRequest.parseRange("bytes=9-3"))
    }

    @Test fun disguisedSegmentsLoseTheirPicture() {
        // The 1x1 PNG hgcloud put in front of every segment (seen 7 Dec 2026), then three TS packets.
        val png = ("89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4" +
            "890000000d49444154789c636060606000000005000 1a5f6454000000000 49454e44ae426082").replace(" ", "")
            .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals(70, png.size)
        val packets = ByteArray(3 * 188) { if (it % 188 == 0) 0x47 else 0x11 }
        // A stray 0x47 inside the disguise must not be taken for the start.
        png[20] = 0x47
        assertEquals(70, com.animeorbit.app.cast.TsAlign.syncOffset(png + packets))
        assertEquals(0, com.animeorbit.app.cast.TsAlign.syncOffset(packets))
        val notTs = ByteArray(1000) { 0x22 }
        assertEquals(0, com.animeorbit.app.cast.TsAlign.syncOffset(notTs))
        assertEquals(0, com.animeorbit.app.cast.TsAlign.syncOffset(ByteArray(0)))
    }

    @Test fun joinedStreamStartsAtTheSegmentHoldingTheTime() {
        val media = RelayMedia("id", "http://h/index.m3u8", null, null, "http://h/video.ts", 30_000, false, listOf(0, 6_000, 12_000, 18_000, 24_000))
        assertEquals(12_000, media.joinedStartMs(15_000))
        assertEquals(0, media.joinedStartMs(0))
        assertEquals(24_000, media.joinedStartMs(99_000))
        assertEquals("http://h/video.ts?t=15", media.streamAt(15))
        assertEquals("http://h/video.ts", media.streamAt(0))
        assertEquals("video/x-matroska", Mime.forFileName("One Piece - E1100 [FHD].MKV"))
        assertNull(Mime.forFileName("episode.zip"))
    }
}
