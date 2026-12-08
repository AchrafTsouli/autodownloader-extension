package com.animeorbit.app.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream

class TsCodecsTest {
    private fun packet(pid: Int, unitStart: Boolean, payload: ByteArray): ByteArray {
        val out = ByteArray(188) { 0xff.toByte() }
        out[0] = 0x47
        out[1] = ((if (unitStart) 0x40 else 0) or (pid shr 8)).toByte()
        out[2] = pid.toByte()
        out[3] = 0x10
        payload.copyInto(out, 4, 0, minOf(payload.size, 184))
        return out
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun stream(sps: ByteArray, audio: ByteArray, disguise: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(ByteArray(disguise) { 0x89.toByte() })
        // PAT: program 1 -> PMT on PID 0x1000
        out.write(packet(0, true, bytes(0, 0x00, 0xb0, 13, 0, 1, 0xc1, 0, 0, 0, 1, 0xf0, 0x00, 0, 0, 0, 0)))
        // PMT: H.264 on 0x100, AAC on 0x101
        out.write(packet(0x1000, true, bytes(0, 0x02, 0xb0, 23, 0, 1, 0xc1, 0, 0, 0xe1, 0x00, 0xf0, 0x00,
            0x1b, 0xe1, 0x00, 0xf0, 0x00, 0x0f, 0xe1, 0x01, 0xf0, 0x00, 0, 0, 0, 0)))
        out.write(packet(0x100, true, bytes(0, 0, 1, 0xe0, 0, 0, 0x80, 0x80, 0) + sps))
        out.write(packet(0x101, true, bytes(0, 0, 1, 0xc0, 0, 0, 0x80, 0x80, 0) + audio + audio))
        return out.toByteArray()
    }

    // ADTS, AAC LC, 44.1 kHz, stereo, 9-byte frame (7 header + 2 data)
    private val adts = bytes(0xff, 0xf1, 0x50, 0x80, 0x01, 0x3f, 0xfc, 0x21, 0x00)

    @Test fun readsHighProfileAndAacLc() {
        val sps = bytes(0, 0, 0, 1, 0x67, 0x64, 0x00, 0x28, 0xac)
        assertEquals("avc1.640028,mp4a.40.2", TsCodecs.probe(stream(sps, adts)))
    }

    @Test fun skipsThePictureDisguise() {
        val sps = bytes(0, 0, 1, 0x67, 0x4d, 0x40, 0x1f, 0xaa)
        assertEquals("avc1.4d401f,mp4a.40.2", TsCodecs.probe(stream(sps, adts, disguise = 70)))
    }

    @Test fun givesUpWithoutAnSps() {
        assertNull(TsCodecs.probe(stream(bytes(0, 0, 1, 0x65, 0x88, 0x80), adts)))
    }
}
