package com.animeorbit.app.cast

/**
 * Hosts disguise video segments as pictures: tested 7 Dec 2026, hgcloud's
 * segments start with a 70-byte 1x1 PNG, then the real MPEG-TS. The app's
 * own player searches for the TS sync byte and never notices; TVs and
 * Chromecasts do not, so the relay cuts the disguise off.
 */
object TsAlign {
    private const val SYNC = 0x47.toByte()
    private const val PACKET = 188

    /**
     * Where the MPEG-TS really starts: the first 0x47 followed by two more
     * 188 bytes apart (a single 0x47 can appear by chance in the disguise).
     * 0 when it already starts there or no transport stream is found (the
     * data is then served untouched).
     */
    fun syncOffset(data: ByteArray, length: Int = data.size): Int {
        if (length >= 1 && data[0] == SYNC && (length < PACKET + 1 || data[PACKET] == SYNC)) return 0
        val limit = minOf(length - 2 * PACKET, 64 * 1024)
        for (offset in 0 until limit) {
            if (data[offset] == SYNC && data[offset + PACKET] == SYNC && data[offset + 2 * PACKET] == SYNC) return offset
        }
        return 0
    }
}
