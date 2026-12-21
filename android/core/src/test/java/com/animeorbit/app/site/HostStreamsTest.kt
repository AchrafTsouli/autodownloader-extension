package com.animeorbit.app.site

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class HostStreamsTest {
    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test fun rc4MatchesTheReferenceVector() {
        // RC4 test vector: key "Key", plaintext "Plaintext".
        assertEquals("Plaintext", HostStreams.Videa.rc4(hex("BBF316E8D940AF0AD3"), "Key"))
    }

    @Test fun unscramblesTheNonce() {
        val s = "abcdefghijklmnopqrstuvwxyz012345"
        // 'k' sits at index 31 of videa's secret: every character stays in place.
        assertEquals(s, HostStreams.Videa.unscramble("k".repeat(32) + s))
        // 'f' (index 30) takes the next character, wrapping around at the end.
        assertEquals(s.drop(1) + s.first(), HostStreams.Videa.unscramble("f".repeat(32) + s))
    }

    @Test fun megaDecryptsFromAnyPosition() {
        val raw = ByteArray(32) { (it * 7 + 3).toByte() }
        val keys = HostStreams.Mega.keys(raw)
        val plain = ByteArray(1000) { (it % 251).toByte() }
        val encrypted = HostStreams.Mega.cipher(keys, 0).doFinal(plain) // CTR: the same operation both ways
        for (position in listOf(0, 1, 15, 16, 37, 999)) {
            val part = HostStreams.Mega.cipher(keys, position.toLong()).update(encrypted, position, encrypted.size - position)
            assertArrayEquals("from $position", plain.copyOfRange(position, plain.size), part)
        }
    }

    @Test fun megaKeyFolding() {
        val raw = ByteArray(32) { if (it < 16) 0x0f else 0xf0.toByte() }
        val (aes, nonce) = HostStreams.Mega.keys(raw)
        assertArrayEquals(ByteArray(16) { 0xff.toByte() }, aes)
        assertArrayEquals(ByteArray(8) { 0xf0.toByte() }, nonce)
    }
}
