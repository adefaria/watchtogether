package com.watchtogether.tv.sync

import com.watchtogether.tv.media.BackendType

data class ParticipantState(
    val clientId: String,
    val name: String,
    val buffering: Boolean,
    val positionMs: Long
)

data class RoomState(
    val id: String,
    val name: String,
    val backend: BackendType?,
    val itemId: String?,
    val title: String?,
    val subtitle: String?,
    val posterUrl: String?,
    val durationMs: Long,
    val isPlaying: Boolean,
    val positionMs: Long,
    val projectedPositionMs: Long,
    val updatedAt: Long,
    val serverTime: Long,
    val participants: List<ParticipantState>
)

sealed class SyncEvent {
    data class Connected(val clientId: String, val room: RoomState) : SyncEvent()
    data class RoomUpdated(val room: RoomState, val reason: String, val actorId: String?) : SyncEvent()
    data class Pong(val room: RoomState, val serverTime: Long, val clientTime: Long?) : SyncEvent()
    data class RoomDeleted(val roomId: String) : SyncEvent()
    data class Error(val message: String) : SyncEvent()
    data object Disconnected : SyncEvent()
}
