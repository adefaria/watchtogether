package com.watchtogether.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.watchtogether.tv.ui.Screen
import com.watchtogether.tv.ui.WatchTogetherViewModel
import com.watchtogether.tv.ui.screens.LibraryBrowserScreen
import com.watchtogether.tv.ui.screens.MediaDetailsScreen
import com.watchtogether.tv.ui.screens.RoomPickerScreen
import com.watchtogether.tv.ui.screens.SettingsScreen
import com.watchtogether.tv.ui.screens.SyncedPlayerScreen
import com.watchtogether.tv.ui.theme.WatchTogetherTheme

class MainActivity : ComponentActivity() {
    private val viewModel: WatchTogetherViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by viewModel.uiState.collectAsState()

            WatchTogetherTheme {
                when (state.screen) {
                    Screen.ROOMS -> {
                        RoomPickerScreen(
                            state = state,
                            onJoinRoom = { room -> viewModel.joinRoom(room, browseOnly = false) },
                            onBrowseRoom = { room -> viewModel.joinRoom(room, browseOnly = true) },
                            onDeleteRoom = viewModel::deleteRoom,
                            onOpenSettings = viewModel::openSettings
                        )
                    }

                    Screen.SETTINGS -> {
                        SettingsScreen(
                            state = state,
                            onSave = viewModel::saveSettings,
                            onTestConnections = viewModel::testConnections,
                            onRefreshRooms = viewModel::refreshRooms,
                            onCreateRoom = viewModel::createRoom,
                            onPlexPinLogin = viewModel::startPlexPinLogin,
                            onPlexDiscover = viewModel::discoverPlexServer,
                            onJellyfinLogin = viewModel::loginJellyfin,
                            onBack = viewModel::closeSettings
                        )
                    }

                    Screen.BROWSER -> {
                        BackHandler {
                            if (!viewModel.navigateBrowserBack()) {
                                viewModel.leaveRoom()
                            }
                        }
                        LibraryBrowserScreen(
                            state = state,
                            onSelectLibrary = viewModel::selectLibrary,
                            onSearch = viewModel::searchMedia,
                            onItemClick = viewModel::onMediaItemClicked,
                            onNavigateBackLevel = { viewModel.navigateBrowserBack() },
                            onLeaveRoom = viewModel::leaveRoom
                        )
                    }

                    Screen.DETAILS -> {
                        BackHandler { viewModel.closeDetails() }
                        val item = state.selectedItem
                        if (item != null) {
                            MediaDetailsScreen(
                                item = item,
                                onPlay = viewModel::playSelectedItem,
                                onBack = viewModel::closeDetails
                            )
                        }
                    }

                    Screen.PLAYER -> {
                        BackHandler { viewModel.openBrowserFromPlayer() }
                        SyncedPlayerScreen(
                            state = state,
                            onRegisterPositionProvider = viewModel::registerPositionProvider,
                            onSendPlay = viewModel.syncClient::sendPlay,
                            onSendPause = viewModel.syncClient::sendPause,
                            onSendSeek = viewModel.syncClient::sendSeek,
                            onSendBuffering = viewModel.syncClient::sendBuffering,
                            onFallbackToHls = viewModel::fallbackToHls,
                            onChangeMedia = viewModel::openBrowserFromPlayer,
                            onLeaveRoom = viewModel::leaveRoom
                        )
                    }
                }
            }
        }
    }
}
