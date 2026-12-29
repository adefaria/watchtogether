package com.watchtogether.tv.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.watchtogether.tv.BuildConfig
import com.watchtogether.tv.sync.RoomState
import com.watchtogether.tv.ui.UiState
import com.watchtogether.tv.ui.theme.TvButton
import com.watchtogether.tv.ui.theme.TvOutlinedButton

@Composable
fun RoomPickerScreen(
    state: UiState,
    onJoinRoom: (RoomState) -> Unit,
    onBrowseRoom: (RoomState) -> Unit,
    onDeleteRoom: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    var roomToDelete by remember { mutableStateOf<RoomState?>(null) }
    val defaultRoomId = remember(state.rooms, state.settings.lastRoomId) {
        state.rooms.firstOrNull { it.id == state.settings.lastRoomId }?.id
            ?: state.rooms.firstOrNull()?.id
    }
    val joinFocusRequester = remember { FocusRequester() }

    LaunchedEffect(defaultRoomId) {
        if (defaultRoomId != null) {
            runCatching { joinFocusRequester.requestFocus() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 48.dp, vertical = 32.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Watch Together v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = "Permanent rooms • ${state.settings.backendType.displayName} • ${state.settings.participantName}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvOutlinedButton(onClick = onOpenSettings) {
                    Text("Settings")
                }
            }
        }

        if (state.errorMessage != null) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = state.errorMessage,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        Spacer(Modifier.height(24.dp))

        if (state.isLoading && state.rooms.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (state.rooms.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "No rooms yet. Press '+ New Room' or check Settings.",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 300.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(state.rooms, key = { it.id }) { room ->
                    RoomCard(
                        room = room,
                        joinModifier = if (room.id == defaultRoomId) {
                            Modifier.focusRequester(joinFocusRequester)
                        } else {
                            Modifier
                        },
                        onJoin = { onJoinRoom(room) },
                        onBrowse = { onBrowseRoom(room) },
                        onDelete = { roomToDelete = room }
                    )
                }
            }
        }
    }

    val deleting = roomToDelete
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { roomToDelete = null },
            title = { Text("Delete Room") },
            text = { Text("Delete \"${deleting.name}\"?") },
            confirmButton = {
                TvButton(onClick = {
                    onDeleteRoom(deleting.id)
                    roomToDelete = null
                }) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TvOutlinedButton(onClick = { roomToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun RoomCard(
    room: RoomState,
    joinModifier: Modifier = Modifier,
    onJoin: () -> Unit,
    onBrowse: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(185.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = room.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                if (!room.subtitle.isNullOrBlank() && !room.title.isNullOrBlank()) {
                    Text(
                        text = room.subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = room.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = room.title?.let { "Loaded: $it" } ?: "Ready to browse & watch",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val count = room.participants.size
                val statusText = when {
                    count == 0 -> "Empty"
                    count == 1 -> "1 watching"
                    else -> "$count watching"
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvOutlinedButton(onClick = onDelete) {
                        Text("Delete")
                    }
                    if (!room.itemId.isNullOrBlank()) {
                        TvOutlinedButton(onClick = onBrowse) {
                            Text("Browse")
                        }
                    }
                    TvButton(onClick = onJoin, modifier = joinModifier) {
                        Text("Join →")
                    }
                }
            }
        }
    }
}
