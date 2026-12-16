package com.hhst.youtubelite.player.engine

import com.hhst.youtubelite.extractor.Stream
import org.junit.Assert.*
import org.junit.Test

class DirectReadWindowTest {
    @Test fun refusedDirectReadsPreferTheManifestUntilHlsIsRefusedToo() {
        DirectReadWindow.noteHlsRefused()
        assertFalse(DirectReadWindow.limited(1_000))
        DirectReadWindow.noteDirectRefused(1_000)
        assertTrue(DirectReadWindow.limited(1_000 + 60 * 60 * 1000L))
        assertFalse(DirectReadWindow.limited(1_000 + 3 * 60 * 60 * 1000L))
        DirectReadWindow.noteHlsRefused()
        assertFalse(DirectReadWindow.limited(2_000))
    }

    @Test fun manifestOnlyKeepsTheHlsUrlAndDropsDirectFormats() {
        val stream = Stream(hlsUrl = "https://manifest.googlevideo.com/api/manifest/hls_variant/x.m3u8")
        assertTrue(DirectReadWindow.onManifest(DirectReadWindow.manifestOnly(stream)))
        assertFalse(DirectReadWindow.onManifest(Stream()))
    }

    @Test fun oneHlsFallbackPerAttempt() {
        val attempt = PlaybackAttempt("video")
        assertTrue(attempt.tryHlsFallback())
        assertFalse(attempt.tryHlsFallback())
    }
}
