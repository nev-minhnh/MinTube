package com.hhst.youtubelite.player.engine

import com.hhst.youtubelite.extractor.Stream

/**
 * Measured 2026-12: without a poToken, YouTube serves only about the first minute of a direct
 * (adaptive) URL on some networks, for VISIONOS as well as ANDROID_VR and IOS, and refuses later
 * byte ranges with 403 however fresh the URL is. The HLS manifest issued with the same VISIONOS
 * response is segmented server-side and is not bound to that window. Once a direct read has been
 * refused, the app therefore plays the HLS manifest for a while instead of stalling one minute
 * into every video. A refused HLS read clears the preference again.
 */
internal object DirectReadWindow {
    private const val HOLD_MS = 2 * 60 * 60 * 1000L
    @Volatile private var limitedUntilMs = 0L

    fun limited(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs < limitedUntilMs
    fun noteDirectRefused(nowMs: Long = System.currentTimeMillis()) { limitedUntilMs = nowMs + HOLD_MS }
    fun noteHlsRefused() { limitedUntilMs = 0L }

    /** True for the manifest-only copy made by [manifestOnly]. */
    fun onManifest(stream: Stream): Boolean = stream.formats.isEmpty() && !stream.hlsUrl.isNullOrBlank()

    /** The same response without its direct formats: the resolver then plays the HLS manifest. */
    fun manifestOnly(stream: Stream): Stream = Stream().also { it.copyFrom(stream); it.formats = emptyList() }
}
