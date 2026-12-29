package com.watchtogether.tv.ui.screens

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.watchtogether.tv.sync.DriftCalculator
import com.watchtogether.tv.ui.UiState
import com.watchtogether.tv.ui.theme.TvButton
import com.watchtogether.tv.ui.theme.TvOutlinedButton
import kotlinx.coroutines.delay
import java.util.Locale

private data class TrackOption(
    val label: String,
    val group: Tracks.Group,
    val trackIndex: Int,
    val selected: Boolean
)

@OptIn(UnstableApi::class)
@Composable
fun SyncedPlayerScreen(
    state: UiState,
    onRegisterPositionProvider: (() -> Long) -> Unit,
    onSendPlay: (Long) -> Unit,
    onSendPause: (Long) -> Unit,
    onSendSeek: (Long) -> Unit,
    onSendBuffering: (Boolean, Long) -> Unit,
    onFallbackToHls: () -> Unit,
    onChangeMedia: () -> Unit,
    onLeaveRoom: () -> Unit
) {
    val context = LocalContext.current
    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage("eng")
                .build()
        }
    }
    var showOverlay by remember { mutableStateOf(true) }
    var showAudioDialog by remember { mutableStateOf(false) }
    var showSubtitleDialog by remember { mutableStateOf(false) }
    var localPositionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var syncStatusLabel by remember { mutableStateOf("Connecting...") }
    var lastOverlayInteractionMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val rootFocus = remember { FocusRequester() }
    val playButtonFocus = remember { FocusRequester() }

    BackHandler(enabled = showOverlay && !showAudioDialog && !showSubtitleDialog) {
        showOverlay = false
    }

    DisposableEffect(player) {
        onRegisterPositionProvider { player.currentPosition }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                val isBuffering = playbackState == Player.STATE_BUFFERING
                onSendBuffering(isBuffering, player.currentPosition)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!state.usingHlsFallback) {
                    onFallbackToHls()
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    // Load stream when URL changes
    LaunchedEffect(state.currentStream?.url) {
        val stream = state.currentStream ?: return@LaunchedEffect
        val builder = MediaItem.Builder().setUri(stream.url)
        if (stream.isHls) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        player.setMediaItem(builder.build())
        player.prepare()

        val room = state.activeRoom
        if (room != null) {
            val target = DriftCalculator.computeTargetPositionMs(
                room = room,
                localNowMs = System.currentTimeMillis(),
                serverTimeOffsetMs = state.serverTimeOffsetMs
            )
            if (target > 0L) {
                player.seekTo(target)
            }
            player.playWhenReady = room.isPlaying
        }
    }

    // Apply incoming room sync state
    LaunchedEffect(
        state.activeRoom?.isPlaying,
        state.activeRoom?.positionMs,
        state.activeRoom?.updatedAt
    ) {
        val room = state.activeRoom ?: return@LaunchedEffect
        val target = DriftCalculator.computeTargetPositionMs(
            room = room,
            localNowMs = System.currentTimeMillis(),
            serverTimeOffsetMs = state.serverTimeOffsetMs
        )
        if (DriftCalculator.shouldSeekForDrift(player.currentPosition, target)) {
            player.seekTo(target)
        }
        player.playWhenReady = room.isPlaying
    }

    // Periodic UI & drift ticker
    LaunchedEffect(state.activeRoom, state.serverTimeOffsetMs) {
        while (true) {
            localPositionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(state.activeRoom?.durationMs ?: 0L)
            val room = state.activeRoom
            if (room != null) {
                val target = DriftCalculator.computeTargetPositionMs(
                    room = room,
                    localNowMs = System.currentTimeMillis(),
                    serverTimeOffsetMs = state.serverTimeOffsetMs
                )
                syncStatusLabel = DriftCalculator.buildSyncStatusLabel(
                    room = room,
                    myClientId = state.myClientId,
                    localPosMs = localPositionMs,
                    targetPosMs = target
                )
            }
            if (
                showOverlay &&
                !showAudioDialog &&
                !showSubtitleDialog &&
                System.currentTimeMillis() - lastOverlayInteractionMs > 6000L &&
                player.isPlaying
            ) {
                showOverlay = false
            }
            delay(500L)
        }
    }

    LaunchedEffect(showOverlay) {
        if (showOverlay) {
            delay(50L)
            runCatching { playButtonFocus.requestFocus() }
        } else {
            runCatching { rootFocus.requestFocus() }
        }
    }

    fun bumpOverlay() {
        showOverlay = true
        lastOverlayInteractionMs = System.currentTimeMillis()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                when (keyEvent.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        bumpOverlay()
                        val playing = state.activeRoom?.isPlaying == true
                        if (playing) onSendPause(player.currentPosition) else onSendPlay(player.currentPosition)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (!showOverlay) {
                            bumpOverlay()
                            true
                        } else {
                            lastOverlayInteractionMs = System.currentTimeMillis()
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (!showOverlay) {
                            bumpOverlay()
                            true
                        } else {
                            lastOverlayInteractionMs = System.currentTimeMillis()
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (!showOverlay) {
                            bumpOverlay()
                            onSendSeek((player.currentPosition - 10_000L).coerceAtLeast(0L))
                            true
                        } else {
                            lastOverlayInteractionMs = System.currentTimeMillis()
                            false
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (!showOverlay) {
                            bumpOverlay()
                            onSendSeek(player.currentPosition + 10_000L)
                            true
                        } else {
                            lastOverlayInteractionMs = System.currentTimeMillis()
                            false
                        }
                    }
                    else -> false
                }
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    isFocusable = false
                    this.player = player
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Always-subtle top-right sync status pill
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(24.dp)
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Text(
                text = syncStatusLabel,
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
        }

        AnimatedVisibility(
            visible = showOverlay,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.7f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.85f)
                            )
                        )
                    )
                    .padding(32.dp)
            ) {
                Column(modifier = Modifier.align(Alignment.TopStart)) {
                    Text(
                        text = state.activeRoom?.title ?: "Playing",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    if (!state.activeRoom?.subtitle.isNullOrBlank()) {
                        Text(
                            text = state.activeRoom?.subtitle.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White.copy(alpha = 0.8f)
                        )
                    }
                    val names = state.activeRoom?.participants?.joinToString(", ") { it.name }.orEmpty()
                    if (names.isNotBlank()) {
                        Text(
                            text = "${state.activeRoom?.name}: $names",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    val progress = if (durationMs > 0L) (localPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
                    var scrubberFocused by remember { mutableStateOf(false) }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { scrubberFocused = it.isFocused }
                            .focusable()
                            .onPreviewKeyEvent { ev ->
                                if (ev.nativeKeyEvent.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
                                when (ev.nativeKeyEvent.keyCode) {
                                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                                        bumpOverlay()
                                        onSendSeek((player.currentPosition - 15_000L).coerceAtLeast(0L))
                                        true
                                    }
                                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                        bumpOverlay()
                                        onSendSeek(player.currentPosition + 15_000L)
                                        true
                                    }
                                    else -> false
                                }
                            }
                            .then(
                                if (scrubberFocused) {
                                    Modifier.border(BorderStroke(2.dp, Color(0xFF16A34A)), RoundedCornerShape(6.dp))
                                } else Modifier
                            )
                            .padding(vertical = 4.dp, horizontal = 2.dp)
                    ) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (scrubberFocused) 10.dp else 6.dp)
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${formatMs(localPositionMs)} / ${formatMs(durationMs)}",
                            color = Color.White,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TvOutlinedButton(onClick = {
                                bumpOverlay()
                                onSendSeek((player.currentPosition - 10_000L).coerceAtLeast(0L))
                            }) { Text("-10s") }

                            TvButton(
                                onClick = {
                                    bumpOverlay()
                                    if (state.activeRoom?.isPlaying == true) {
                                        onSendPause(player.currentPosition)
                                    } else {
                                        onSendPlay(player.currentPosition)
                                    }
                                },
                                modifier = Modifier.focusRequester(playButtonFocus)
                            ) {
                                Text(if (state.activeRoom?.isPlaying == true) "Pause" else "Play")
                            }

                            TvOutlinedButton(onClick = {
                                bumpOverlay()
                                onSendSeek(player.currentPosition + 10_000L)
                            }) { Text("+10s") }

                            TvOutlinedButton(onClick = {
                                bumpOverlay()
                                showAudioDialog = true
                            }) { Text("Audio") }

                            TvOutlinedButton(onClick = {
                                bumpOverlay()
                                showSubtitleDialog = true
                            }) { Text("CC") }

                            TvOutlinedButton(onClick = onChangeMedia) { Text("Library") }
                            TvOutlinedButton(onClick = onLeaveRoom) { Text("Leave") }
                        }
                    }
                }
            }
        }
    }

    if (showAudioDialog) {
        val audioTracks = extractTrackOptions(player, C.TRACK_TYPE_AUDIO)
        AlertDialog(
            onDismissRequest = { showAudioDialog = false },
            title = { Text("Audio Language") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (audioTracks.isEmpty()) {
                        Text("No alternate audio tracks found.")
                    } else {
                        audioTracks.forEach { opt ->
                            val btnModifier = Modifier.fillMaxWidth()
                            if (opt.selected) {
                                TvButton(
                                    onClick = {
                                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                            .setOverrideForType(TrackSelectionOverride(opt.group.mediaTrackGroup, opt.trackIndex))
                                            .build()
                                        showAudioDialog = false
                                    },
                                    modifier = btnModifier
                                ) { Text("✓ ${opt.label}") }
                            } else {
                                TvOutlinedButton(
                                    onClick = {
                                        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                                            .setOverrideForType(TrackSelectionOverride(opt.group.mediaTrackGroup, opt.trackIndex))
                                            .build()
                                        showAudioDialog = false
                                    },
                                    modifier = btnModifier
                                ) { Text(opt.label) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TvOutlinedButton(onClick = { showAudioDialog = false }) { Text("Close") }
            }
        )
    }

    if (showSubtitleDialog) {
        val subTracks = extractTrackOptions(player, C.TRACK_TYPE_TEXT)
        val ccDisabled = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) ||
            subTracks.none { it.selected }
        AlertDialog(
            onDismissRequest = { showSubtitleDialog = false },
            title = { Text("Closed Captions / Subtitles") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (ccDisabled) {
                        TvButton(
                            onClick = {
                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                    .build()
                                showSubtitleDialog = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("✓ Off") }
                    } else {
                        TvOutlinedButton(
                            onClick = {
                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                    .build()
                                showSubtitleDialog = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Off") }
                    }
                    subTracks.forEach { opt ->
                        if (opt.selected && !ccDisabled) {
                            TvButton(
                                onClick = {
                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setOverrideForType(TrackSelectionOverride(opt.group.mediaTrackGroup, opt.trackIndex))
                                        .build()
                                    showSubtitleDialog = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("✓ ${opt.label}") }
                        } else {
                            TvOutlinedButton(
                                onClick = {
                                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                        .setOverrideForType(TrackSelectionOverride(opt.group.mediaTrackGroup, opt.trackIndex))
                                        .build()
                                    showSubtitleDialog = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(opt.label) }
                        }
                    }
                }
            },
            confirmButton = {
                TvOutlinedButton(onClick = { showSubtitleDialog = false }) { Text("Close") }
            }
        )
    }
}

@OptIn(UnstableApi::class)
private fun extractTrackOptions(player: ExoPlayer, trackType: Int): List<TrackOption> {
    val options = mutableListOf<TrackOption>()
    var counter = 1
    for (group in player.currentTracks.groups) {
        if (group.type != trackType) continue
        for (i in 0 until group.length) {
            if (!group.isTrackSupported(i)) continue
            val fmt = group.getTrackFormat(i)
            val langName = fmt.language?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
                Locale(code).getDisplayLanguage(Locale.ENGLISH).replaceFirstChar { it.uppercase() }
            }
            val labelParts = listOfNotNull(
                langName,
                fmt.label?.takeIf { it.isNotBlank() && it != langName }
            )
            val label = labelParts.joinToString(" • ").ifBlank { "Track $counter" }
            options.add(
                TrackOption(
                    label = label,
                    group = group,
                    trackIndex = i,
                    selected = group.isTrackSelected(i)
                )
            )
            counter++
        }
    }
    return options
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
