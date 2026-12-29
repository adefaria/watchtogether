package com.watchtogether.tv.sync

import kotlin.math.abs

object DriftCalculator {
    const val DEFAULT_DRIFT_THRESHOLD_MS = 1500L

    /**
     * Estimate target playback position in milliseconds, accounting for server/client clock offset.
     */
    fun computeTargetPositionMs(
        room: RoomState,
        localNowMs: Long,
        serverTimeOffsetMs: Long
    ): Long {
        if (!room.isPlaying) return room.positionMs.coerceAtLeast(0L)
        val estimatedServerNow = localNowMs + serverTimeOffsetMs
        val elapsed = (estimatedServerNow - room.updatedAt).coerceAtLeast(0L)
        return (room.positionMs + elapsed).coerceAtLeast(0L)
    }

    /**
     * Returns true if local playback has drifted beyond [thresholdMs] from [targetPosMs].
     */
    fun shouldSeekForDrift(
        localPosMs: Long,
        targetPosMs: Long,
        thresholdMs: Long = DEFAULT_DRIFT_THRESHOLD_MS
    ): Boolean {
        return abs(localPosMs - targetPosMs) > thresholdMs
    }

    /**
     * Build a human-readable sync status label for the player overlay.
     */
    fun buildSyncStatusLabel(
        room: RoomState,
        myClientId: String?,
        localPosMs: Long,
        targetPosMs: Long
    ): String {
        val bufferingPeers = room.participants.filter { it.clientId != myClientId && it.buffering }
        if (bufferingPeers.isNotEmpty()) {
            val names = bufferingPeers.joinToString(", ") { it.name }
            return "Waiting for $names..."
        }
        val driftMs = abs(localPosMs - targetPosMs)
        return when {
            !room.isPlaying -> "Paused"
            driftMs <= DEFAULT_DRIFT_THRESHOLD_MS -> "In sync"
            else -> "Syncing (${driftMs / 1000.0}s)"
        }
    }
}
