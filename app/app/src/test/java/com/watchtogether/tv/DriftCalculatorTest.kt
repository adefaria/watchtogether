package com.watchtogether.tv

import com.watchtogether.tv.media.BackendType
import com.watchtogether.tv.sync.DriftCalculator
import com.watchtogether.tv.sync.ParticipantState
import com.watchtogether.tv.sync.RoomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DriftCalculatorTest {
    private fun sampleRoom(
        isPlaying: Boolean = true,
        positionMs: Long = 10_000L,
        updatedAt: Long = 1_000_000L,
        participants: List<ParticipantState> = emptyList()
    ) = RoomState(
        id = "andrew-silvia",
        name = "Andrew & Silvia",
        backend = BackendType.PLEX,
        itemId = "555",
        title = "Inception",
        subtitle = "2010",
        posterUrl = null,
        durationMs = 8_000_000L,
        isPlaying = isPlaying,
        positionMs = positionMs,
        projectedPositionMs = positionMs,
        updatedAt = updatedAt,
        serverTime = updatedAt,
        participants = participants
    )

    @Test
    fun `computeTargetPositionMs projects elapsed time when playing`() {
        val room = sampleRoom(isPlaying = true, positionMs = 10_000L, updatedAt = 1_000_000L)
        val target = DriftCalculator.computeTargetPositionMs(
            room = room,
            localNowMs = 1_005_000L,
            serverTimeOffsetMs = 0L
        )
        assertEquals(15_000L, target)
    }

    @Test
    fun `shouldSeekForDrift triggers only beyond threshold`() {
        assertFalse(DriftCalculator.shouldSeekForDrift(10_000L, 11_000L))
        assertTrue(DriftCalculator.shouldSeekForDrift(10_000L, 12_000L))
    }

    @Test
    fun `buildSyncStatusLabel reports buffering peer`() {
        val room = sampleRoom(
            participants = listOf(
                ParticipantState("c1", "Andrew TV", buffering = false, positionMs = 10_000L),
                ParticipantState("c2", "Silvia", buffering = true, positionMs = 9_800L)
            )
        )
        val label = DriftCalculator.buildSyncStatusLabel(room, "c1", 10_000L, 10_000L)
        assertEquals("Waiting for Silvia...", label)
    }
}
