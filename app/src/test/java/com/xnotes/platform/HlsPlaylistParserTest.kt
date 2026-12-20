package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsPlaylistParserTest {
    @Test
    fun parsesMasterAndSelectsHighestVariant() {
        val master = HlsPlaylistParser.parseMaster(
            """#EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=500000,CODECS="avc1.64001f,mp4a.40.2"
                low/index.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=2200000,RESOLUTION=1920x1080
                ../high/index.m3u8
            """.trimIndent(),
            "https://media.example/level/master.m3u8",
        )!!

        assertEquals("https://media.example/level/low/index.m3u8", master.variants[0].url)
        assertEquals("https://media.example/high/index.m3u8", HlsPlaylistParser.chooseVariant(master)?.url)
        assertFalse(HlsPlaylistParser.hasSeparateAudio(master.variants[1], master))
    }

    @Test
    fun reportsSeparateAudioRenditionInsteadOfSilentlyDroppingIt() {
        val master = HlsPlaylistParser.parseMaster(
            """#EXTM3U
                #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aac",NAME="English",URI="audio/index.m3u8"
                #EXT-X-STREAM-INF:BANDWIDTH=1200000,AUDIO="aac"
                video/index.m3u8
            """.trimIndent(),
            "https://media.example/master.m3u8",
        )!!
        assertTrue(HlsPlaylistParser.hasSeparateAudio(master.variants.single(), master))
    }

    @Test
    fun parsesRelativeSegmentsByteRangesAndSequenceIvs() {
        val playlist = HlsPlaylistParser.parseMedia(
            """#EXTM3U
                #EXT-X-MEDIA-SEQUENCE:19
                #EXT-X-KEY:METHOD=AES-128,URI="../keys/key.bin"
                #EXT-X-BYTERANGE:4@3
                #EXTINF:6.0,
                segments.bin
                #EXT-X-BYTERANGE:4
                #EXTINF:6.0,
                segments.bin
                #EXT-X-ENDLIST
            """.trimIndent(),
            "https://media.example/path/index.m3u8",
        )!!

        assertEquals(2, playlist.segments.size)
        assertEquals("https://media.example/keys/key.bin", playlist.segments[0].encryptionKey?.url)
        assertEquals("00000000000000000000000000000013", playlist.segments[0].encryptionKey?.ivHex)
        assertEquals(HlsByteRange(3, 4), playlist.segments[0].byteRange)
        assertEquals(HlsByteRange(7, 4), playlist.segments[1].byteRange)
        assertFalse(playlist.isLiveSnapshot)
    }

    @Test(expected = UnsupportedOperationException::class)
    fun rejectsDrmLikeSampleAesRatherThanSavingEncryptedGarbage() {
        HlsPlaylistParser.parseMedia(
            """#EXTM3U
                #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://protected"
                #EXTINF:5,
                segment.ts
            """.trimIndent(),
            "https://media.example/index.m3u8",
        )
    }

    @Test
    fun rejectsNonHttpUrlsAndMalformedPlaylists() {
        assertNull(HlsPlaylistParser.parseMedia("not a playlist", "https://media.example/index.m3u8"))
        assertNull(HlsPlaylistParser.parseMaster("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=10\nblob:bad", "https://media.example/master.m3u8"))
    }
}
