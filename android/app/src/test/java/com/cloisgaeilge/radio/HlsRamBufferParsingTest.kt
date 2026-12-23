package com.cloisgaeilge.radio

import com.cloisgaeilge.radio.data.AdSubtitleCue
import com.cloisgaeilge.radio.data.AdSubtitleEntry
import com.cloisgaeilge.radio.player.HlsRamBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsRamBufferParsingTest {

    private fun makeId3Tag(version: Int, body: ByteArray): ByteArray {
        val out = ByteArray(10 + body.size)
        out[0] = 'I'.code.toByte()
        out[1] = 'D'.code.toByte()
        out[2] = '3'.code.toByte()
        out[3] = version.toByte()
        val len = body.size
        out[6] = ((len ushr 21) and 0x7F).toByte()
        out[7] = ((len ushr 14) and 0x7F).toByte()
        out[8] = ((len ushr 7) and 0x7F).toByte()
        out[9] = (len and 0x7F).toByte()
        System.arraycopy(body, 0, out, 10, body.size)
        return out
    }

    private fun makeSyntheticAdtsFrames(count: Int, payloadLen: Int = 40): ByteArray {
        val frameLen = 7 + payloadLen
        val out = ByteArray(count * frameLen)
        for (i in 0 until count) {
            val base = i * frameLen
            out[base] = 0xFF.toByte()
            out[base + 1] = 0xF1.toByte()
            out[base + 2] = 0x50.toByte() // AAC-LC, 44.1 kHz
            out[base + 3] = (0x80 or ((frameLen ushr 11) and 0x03)).toByte()
            out[base + 4] = ((frameLen ushr 3) and 0xFF).toByte()
            out[base + 5] = (((frameLen and 0x07) shl 5) or 0x1F).toByte()
            out[base + 6] = 0xFC.toByte()
            for (p in 0 until payloadLen) {
                out[base + 7 + p] = ((i * 31 + p) and 0xFF).toByte()
            }
        }
        return out
    }

    @Test
    fun id3v23SignedIntegerOverflowFrameSizeDoesNotCrash() {
        // Construct an ID3v2.3 tag with a TIT2 frame whose 32-bit size is 0x7FFFFFF5:
        // adding dataStart (20) would overflow Int negative if unchecked.
        val body = ByteArray(24)
        body[0] = 'T'.code.toByte()
        body[1] = 'I'.code.toByte()
        body[2] = 'T'.code.toByte()
        body[3] = '2'.code.toByte()
        body[4] = 0x7F.toByte()
        body[5] = 0xFF.toByte()
        body[6] = 0xFF.toByte()
        body[7] = 0xF5.toByte()
        val raw = makeId3Tag(version = 3, body = body) + makeSyntheticAdtsFrames(4)
        val (id3End, frameCount) = HlsRamBuffer.parseSegmentSummaryForTest(raw)
        assertEquals(34, id3End)
        assertEquals(4, frameCount)
    }

    @Test
    fun stackedId3TagsAreStrippedAndFnv1aMatchesNodePublisher() {
        val tag1 = makeId3Tag(version = 4, body = ByteArray(10))
        val tag2 = makeId3Tag(version = 4, body = ByteArray(6))
        val adts = makeSyntheticAdtsFrames(5, payloadLen = 40)
        val combined = tag1 + tag2 + adts

        val (id3End, frameCount) = HlsRamBuffer.parseSegmentSummaryForTest(combined)
        assertEquals(tag1.size + tag2.size, id3End)
        assertEquals(5, frameCount)

        // Exact cross-language 64-bit FNV-1a parity against ad-cache.mjs / hls-publisher.mjs
        val hashes = HlsRamBuffer.hashWindowHexForTest(combined)
        assertEquals(listOf("e4bfddf168c3674d", "4b30ea264f5965ed"), hashes)
    }

    @Test
    fun adSubtitleEntryMatchesPrimaryAndAliasAdIds() {
        val entry = AdSubtitleEntry(
            cacheKey = "ad-main|30000|abcd1234",
            adId = "ad-main",
            adIds = listOf("ad-main", "ad-alias-2"),
            tlenMs = 30_000L,
            durationMs = 30_000L,
            status = "irish",
            cues = listOf(
                AdSubtitleCue(
                    id = 1,
                    startMs = 0L,
                    endMs = 10_000L,
                    ga = "Dia dhuit",
                    en = "Hello",
                )
            ),
        )
        assertTrue(entry.isIrish)
        assertTrue(entry.matchesAdId("ad-main"))
        assertTrue(entry.matchesAdId("ad-alias-2"))
        assertFalse(entry.matchesAdId("ad-other"))
        assertFalse(entry.matchesAdId(""))
    }
}
