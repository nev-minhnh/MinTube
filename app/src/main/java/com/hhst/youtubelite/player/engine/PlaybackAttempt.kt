package com.hhst.youtubelite.player.engine

import com.hhst.youtubelite.diagnostics.DiagnosticContext

/**
 * Recovery belongs to one explicit play/retry across its source generations; the
 * engine's main thread owns this state and performs all IO and player changes.
 */
internal class PlaybackAttempt(val videoId: String) {
    val diagnosticRoot = DiagnosticContext(videoId = videoId)

    var lightRefreshes = 0
        private set
    var fullRefreshes = 0
        private set
    var backupAttempted = false
        private set
    var transportManifestAttempted = false
        private set

    private val recoveryHistory = ArrayDeque<Map<String, Any?>>()
    val history: List<Map<String, Any?>> get() = recoveryHistory.toList()

    private var lastLightPositionMs = -1L
    private var lastLightAtMs = -1L

    /** Call only after the engine has established this recovery path is eligible. */
    fun tryLightRefresh(): Boolean {
        if (lightRefreshes >= MAX_LIGHT_REFRESHES) return false
        lightRefreshes++
        return true
    }

    /**
     * Same budget, renewed once playback has run healthily since the last light refresh: at least
     * [HEALTHY_RUN_MS] further into the media AND of wall time. A long video can then survive several
     * spaced-out route changes (VPN reconnects, Wi-Fi roaming), while a refresh that fails again at
     * once still stops after one try instead of looping.
     */
    fun tryLightRefresh(positionMs: Long, nowMs: Long): Boolean {
        if (lightRefreshes >= MAX_LIGHT_REFRESHES && lastLightPositionMs >= 0 &&
            positionMs - lastLightPositionMs >= HEALTHY_RUN_MS && nowMs - lastLightAtMs >= HEALTHY_RUN_MS) {
            lightRefreshes = 0
        }
        if (!tryLightRefresh()) return false
        lastLightPositionMs = positionMs
        lastLightAtMs = nowMs
        return true
    }

    fun tryFullRefresh(): Boolean {
        if (fullRefreshes >= MAX_FULL_REFRESHES) return false
        fullRefreshes++
        return true
    }

    /** Full refreshes granted again after a healthy run; see [tryFullRefresh] (position, time). */
    var fullRenewals = 0
        private set
    private var lastFullPositionMs = -1L
    private var lastFullAtMs = -1L

    /**
     * Same budget as [tryFullRefresh], renewed (with the backup that follows it) once playback has
     * run healthily since the last full refresh: at least [HEALTHY_RUN_MS] further into the media AND
     * of wall time. A source that only rejects later reads (the ~64 s window of pot-less adaptive
     * URLs, a session flagged mid-video) then gets a fresh extraction instead of ending the video,
     * while one that is refused again at once still stops after one try. [MAX_FULL_RENEWALS] bounds
     * the stalls a video that keeps hitting the window can cause.
     */
    fun tryFullRefresh(positionMs: Long, nowMs: Long): Boolean {
        if (fullRefreshes >= MAX_FULL_REFRESHES && fullRenewals < MAX_FULL_RENEWALS && lastFullPositionMs >= 0 &&
            positionMs - lastFullPositionMs >= HEALTHY_RUN_MS && nowMs - lastFullAtMs >= HEALTHY_RUN_MS) {
            fullRefreshes = 0
            backupAttempted = false
            fullRenewals++
        }
        if (!tryFullRefresh()) return false
        lastFullPositionMs = positionMs
        lastFullAtMs = nowMs
        return true
    }

    /** A failed lookup still consumes the one backup after a full refresh. */
    fun tryBackup(): Boolean {
        if (fullRefreshes == 0 || backupAttempted) return false
        backupAttempted = true
        return true
    }

    fun tryTransportManifest(): Boolean {
        if (transportManifestAttempted) return false
        transportManifestAttempted = true
        return true
    }

    var hlsFallbackAttempted = false
        private set

    /** One switch to the issued HLS manifest per attempt after a refused direct read. */
    fun tryHlsFallback(): Boolean {
        if (hlsFallbackAttempted) return false
        hlsFallbackAttempted = true
        return true
    }

    fun recordRecovery(fields: Map<String, Any?>) {
        recoveryHistory.addLast(fields.toMap())
        while (recoveryHistory.size > MAX_HISTORY) recoveryHistory.removeFirst()
    }

    private companion object {
        const val MAX_LIGHT_REFRESHES = 1
        const val HEALTHY_RUN_MS = 30_000L
        const val MAX_FULL_REFRESHES = 1
        const val MAX_FULL_RENEWALS = 20
        const val MAX_HISTORY = 6
    }
}
