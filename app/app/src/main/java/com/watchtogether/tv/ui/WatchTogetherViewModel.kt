package com.watchtogether.tv.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.watchtogether.tv.data.AppSettings
import com.watchtogether.tv.data.SettingsStore
import com.watchtogether.tv.media.BackendType
import com.watchtogether.tv.media.JellyfinBackend
import com.watchtogether.tv.media.MediaBackend
import com.watchtogether.tv.media.MediaItem
import com.watchtogether.tv.media.MediaLibrary
import com.watchtogether.tv.media.MediaType
import com.watchtogether.tv.media.PlexBackend
import com.watchtogether.tv.media.StreamInfo
import com.watchtogether.tv.media.VirtualCategory
import com.watchtogether.tv.media.buildOrderedTabs
import com.watchtogether.tv.sync.DriftCalculator
import com.watchtogether.tv.sync.RoomState
import com.watchtogether.tv.sync.RoomSyncClient
import com.watchtogether.tv.sync.SyncEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Screen {
    ROOMS,
    SETTINGS,
    BROWSER,
    DETAILS,
    PLAYER
}

data class UiState(
    val settings: AppSettings = AppSettings(),
    val screen: Screen = Screen.ROOMS,
    val rooms: List<RoomState> = emptyList(),
    val activeRoom: RoomState? = null,
    val myClientId: String? = null,
    val libraries: List<MediaLibrary> = emptyList(),
    val selectedLibraryId: String = VirtualCategory.NEXT_UP.id,
    val mediaItems: List<MediaItem> = emptyList(),
    val navigationStack: List<MediaItem> = emptyList(),
    val selectedItem: MediaItem? = null,
    val searchQuery: String = "",
    val currentStream: StreamInfo? = null,
    val usingHlsFallback: Boolean = false,
    val serverTimeOffsetMs: Long = 0L,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val infoMessage: String? = null
)

class WatchTogetherViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = SettingsStore(application)
    val syncClient = RoomSyncClient()

    private val _uiState = MutableStateFlow(UiState(settings = settingsStore.load()))
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private var heartbeatJob: Job? = null
    private var plexPinJob: Job? = null
    private var joinToBrowseOnly: Boolean = false
    private var currentLocalPositionProvider: () -> Long = { 0L }

    init {
        observeSyncEvents()
        refreshRooms()
    }

    fun registerPositionProvider(provider: () -> Long) {
        currentLocalPositionProvider = provider
    }

    private fun activeBackend(
        overrideType: BackendType? = null,
        settingsOverride: AppSettings? = null
    ): MediaBackend {
        val s = settingsOverride ?: _uiState.value.settings
        val type = overrideType ?: s.backendType
        return when (type) {
            BackendType.PLEX -> PlexBackend(s.plexUrl, s.plexToken)
            BackendType.JELLYFIN -> JellyfinBackend(s.jellyfinUrl, s.jellyfinToken, s.jellyfinUserId)
        }
    }

    private fun observeSyncEvents() {
        viewModelScope.launch {
            syncClient.events.collect { event ->
                when (event) {
                    is SyncEvent.Connected -> {
                        val offset = event.room.serverTime - System.currentTimeMillis()
                        _uiState.update {
                            it.copy(
                                activeRoom = event.room,
                                myClientId = event.clientId,
                                serverTimeOffsetMs = offset,
                                isLoading = false,
                                errorMessage = null
                            )
                        }
                        startHeartbeat()
                        val browseOnly = joinToBrowseOnly
                        joinToBrowseOnly = false
                        if (!browseOnly && !event.room.itemId.isNullOrBlank()) {
                            loadStreamForRoom(event.room)
                        } else {
                            _uiState.update { it.copy(screen = Screen.BROWSER) }
                            loadBrowserHome()
                        }
                    }

                    is SyncEvent.RoomUpdated -> {
                        val prevItemId = _uiState.value.activeRoom?.itemId
                        val offset = event.room.serverTime - System.currentTimeMillis()
                        _uiState.update {
                            it.copy(
                                activeRoom = event.room,
                                serverTimeOffsetMs = offset
                            )
                        }
                        if (event.reason == "LOAD" || (event.room.itemId != null && event.room.itemId != prevItemId)) {
                            loadStreamForRoom(event.room)
                        }
                    }

                    is SyncEvent.Pong -> {
                        val now = System.currentTimeMillis()
                        val rtt = event.clientTime?.let { (now - it).coerceAtLeast(0L) } ?: 0L
                        val offset = (event.serverTime + rtt / 2L) - now
                        _uiState.update {
                            it.copy(
                                activeRoom = event.room,
                                serverTimeOffsetMs = offset
                            )
                        }
                    }

                    is SyncEvent.RoomDeleted -> {
                        stopHeartbeat()
                        _uiState.update {
                            it.copy(
                                activeRoom = null,
                                currentStream = null,
                                screen = Screen.ROOMS,
                                infoMessage = "Room was deleted"
                            )
                        }
                        refreshRooms()
                    }

                    is SyncEvent.Error -> {
                        _uiState.update { it.copy(errorMessage = event.message, isLoading = false) }
                    }

                    is SyncEvent.Disconnected -> {
                        stopHeartbeat()
                    }
                }
            }
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = viewModelScope.launch {
            while (true) {
                delay(5000L)
                if (_uiState.value.activeRoom != null) {
                    syncClient.sendPing(currentLocalPositionProvider())
                }
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    fun refreshRooms() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                syncClient.fetchRooms(_uiState.value.settings.roomServerUrl)
            }.onSuccess { rooms ->
                _uiState.update { it.copy(rooms = rooms, isLoading = false) }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Room server unreachable: ${err.message}"
                    )
                }
            }
        }
    }

    fun createRoom(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                syncClient.createRoom(
                    _uiState.value.settings.roomServerUrl,
                    name.trim(),
                    _uiState.value.settings.backendType
                )
            }.onSuccess {
                refreshRooms()
            }.onFailure { err ->
                _uiState.update { it.copy(isLoading = false, errorMessage = err.message) }
            }
        }
    }

    fun deleteRoom(roomId: String) {
        viewModelScope.launch {
            runCatching {
                syncClient.deleteRoom(_uiState.value.settings.roomServerUrl, roomId)
            }.onSuccess {
                refreshRooms()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    fun joinRoom(room: RoomState, browseOnly: Boolean = false) {
        joinToBrowseOnly = browseOnly
        val s = _uiState.value.settings
        val updated = if (s.lastRoomId != room.id) {
            s.copy(lastRoomId = room.id).also { settingsStore.save(it) }
        } else s
        _uiState.update { it.copy(settings = updated, isLoading = true, errorMessage = null) }
        syncClient.connectAndJoin(
            serverBaseUrl = s.roomServerUrl,
            roomId = room.id,
            participantName = s.participantName.ifBlank { "TV" }
        )
    }

    fun leaveRoom() {
        stopHeartbeat()
        syncClient.disconnect()
        _uiState.update {
            it.copy(
                activeRoom = null,
                myClientId = null,
                currentStream = null,
                navigationStack = emptyList(),
                screen = Screen.ROOMS
            )
        }
        refreshRooms()
    }

    fun openSettings() {
        _uiState.update { it.copy(screen = Screen.SETTINGS, errorMessage = null, infoMessage = null) }
        if (_uiState.value.libraries.isEmpty()) {
            viewModelScope.launch {
                runCatching { activeBackend().getLibraries() }
                    .onSuccess { libs -> _uiState.update { it.copy(libraries = libs) } }
            }
        }
    }

    fun closeSettings() {
        plexPinJob?.cancel()
        _uiState.update { it.copy(screen = Screen.ROOMS, errorMessage = null, infoMessage = null) }
        refreshRooms()
    }

    fun startPlexPinLogin(draftSettings: AppSettings) {
        plexPinJob?.cancel()
        plexPinJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = "Requesting Plex link code...") }
            val pinResult = PlexBackend.requestPin()
            val pin = pinResult.getOrElse { err ->
                _uiState.update {
                    it.copy(isLoading = false, infoMessage = null, errorMessage = "Plex link failed: ${err.message}")
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    isLoading = false,
                    infoMessage = "Go to https://plex.tv/link and enter code: ${pin.code}"
                )
            }
            repeat(60) {
                delay(2000L)
                val tokenResult = PlexBackend.checkPinToken(pin.id)
                val token = tokenResult.getOrNull()
                if (!token.isNullOrBlank()) {
                    _uiState.update {
                        it.copy(infoMessage = "Token retrieved; finding Plex server...")
                    }
                    val discovered = PlexBackend.discoverBestServerUrl(token).getOrNull()
                    val updated = draftSettings.copy(
                        plexToken = token,
                        plexUrl = discovered?.first ?: draftSettings.plexUrl,
                        plexServerName = discovered?.second ?: draftSettings.plexServerName,
                        backendType = BackendType.PLEX
                    )
                    settingsStore.save(updated)
                    _uiState.update {
                        it.copy(
                            settings = updated,
                            infoMessage = if (discovered != null) {
                                "Plex linked & connected: ${discovered.second}"
                            } else {
                                "Plex token retrieved and saved"
                            }
                        )
                    }
                    return@launch
                }
            }
            _uiState.update {
                it.copy(infoMessage = null, errorMessage = "Plex link timed out; please try again")
            }
        }
    }

    fun discoverPlexServer(draftSettings: AppSettings) {
        val token = draftSettings.plexToken.trim()
        if (token.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Enter or get a Plex token first") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = "Finding reachable Plex server...") }
            PlexBackend.discoverBestServerUrl(token)
                .onSuccess { (url, name) ->
                    val updated = draftSettings.copy(
                        plexUrl = url,
                        plexToken = token,
                        plexServerName = name,
                        backendType = BackendType.PLEX
                    )
                    settingsStore.save(updated)
                    _uiState.update {
                        it.copy(
                            settings = updated,
                            isLoading = false,
                            infoMessage = "Found Plex server: $name"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, infoMessage = null, errorMessage = err.message ?: "Plex discovery failed")
                    }
                }
        }
    }

    fun saveSettings(newSettings: AppSettings) {
        settingsStore.save(newSettings)
        _uiState.update {
            it.copy(
                settings = newSettings,
                screen = Screen.ROOMS,
                errorMessage = null,
                infoMessage = null
            )
        }
        refreshRooms()
    }

    fun loginJellyfin(url: String, username: String, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            JellyfinBackend.authenticateByName(url, username, password)
                .onSuccess { (token, userId) ->
                    val updated = _uiState.value.settings.copy(
                        jellyfinUrl = url.trim(),
                        jellyfinToken = token,
                        jellyfinUserId = userId,
                        backendType = BackendType.JELLYFIN
                    )
                    settingsStore.save(updated)
                    _uiState.update {
                        it.copy(
                            settings = updated,
                            isLoading = false,
                            infoMessage = "Signed in to Jellyfin"
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = err.message ?: "Jellyfin login failed")
                    }
                }
        }
    }

    fun testConnections(settings: AppSettings) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, infoMessage = null) }
            val roomCheck = runCatching { syncClient.fetchRooms(settings.roomServerUrl) }
            val mediaCheck = activeBackend(settings.backendType, settings).testConnection()
            val msg = buildString {
                append(if (roomCheck.isSuccess) "Room Server: OK (${roomCheck.getOrNull()?.size ?: 0} rooms)" else "Room Server: FAILED (${roomCheck.exceptionOrNull()?.message})")
                append(" | ")
                append(if (mediaCheck.isSuccess) "${settings.backendType.displayName}: OK (${mediaCheck.getOrNull()})" else "${settings.backendType.displayName}: FAILED (${mediaCheck.exceptionOrNull()?.message})")
            }
            _uiState.update { it.copy(isLoading = false, infoMessage = msg) }
        }
    }

    fun loadBrowserHome() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, navigationStack = emptyList(), selectedItem = null) }
            val backend = activeBackend()
            val settings = _uiState.value.settings
            val hidden = settings.hiddenTabIds
            runCatching {
                val libs = backend.getLibraries()
                val ordered = buildOrderedTabs(libs, settings.tabOrder)
                val firstTabId = ordered.firstOrNull { it.id !in hidden }?.id
                    ?: VirtualCategory.NEXT_UP.id
                val items = fetchTabItems(backend, firstTabId)
                Triple(libs, firstTabId, items)
            }.onSuccess { (libs, tabId, items) ->
                _uiState.update {
                    it.copy(
                        libraries = libs,
                        selectedLibraryId = tabId,
                        mediaItems = items,
                        isLoading = false
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = "Media load failed: ${err.message}")
                }
            }
        }
    }

    private suspend fun fetchTabItems(backend: MediaBackend, tabId: String): List<MediaItem> =
        when (tabId) {
            VirtualCategory.NEXT_UP.id -> backend.getNextUp(24)
            VirtualCategory.CONTINUE_WATCHING.id -> backend.getContinueWatching(24)
            VirtualCategory.RECENT_MOVIES.id -> backend.getRecentlyAddedMovies(24)
            VirtualCategory.RECENT_SHOWS.id -> backend.getRecentlyAddedShows(24)
            VirtualCategory.PLAYLISTS.id -> backend.getPlaylists(24)
            VirtualCategory.WATCHLIST.id -> backend.getWatchlist(24)
            else -> backend.getLibraryItems(tabId, 0, 60)
        }

    fun selectLibrary(libraryId: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    selectedLibraryId = libraryId,
                    navigationStack = emptyList(),
                    isLoading = true,
                    errorMessage = null
                )
            }
            val backend = activeBackend()
            runCatching {
                fetchTabItems(backend, libraryId)
            }.onSuccess { items ->
                _uiState.update { it.copy(mediaItems = items, isLoading = false) }
            }.onFailure { err ->
                _uiState.update { it.copy(isLoading = false, errorMessage = err.message) }
            }
        }
    }

    fun searchMedia(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        if (query.isBlank()) {
            selectLibrary(_uiState.value.selectedLibraryId)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, navigationStack = emptyList()) }
            runCatching {
                activeBackend().search(query.trim(), 40)
            }.onSuccess { items ->
                _uiState.update { it.copy(mediaItems = items, isLoading = false) }
            }.onFailure { err ->
                _uiState.update { it.copy(isLoading = false, errorMessage = err.message) }
            }
        }
    }

    fun onMediaItemClicked(item: MediaItem) {
        if (item.type == MediaType.SERIES || item.type == MediaType.SEASON || item.type == MediaType.PLAYLIST) {
            viewModelScope.launch {
                _uiState.update { it.copy(isLoading = true, errorMessage = null) }
                runCatching {
                    activeBackend().getChildren(item.id)
                }.onSuccess { children ->
                    _uiState.update {
                        it.copy(
                            navigationStack = it.navigationStack + item,
                            mediaItems = children,
                            isLoading = false
                        )
                    }
                }.onFailure { err ->
                    _uiState.update { it.copy(isLoading = false, errorMessage = err.message) }
                }
            }
        } else if (item.isPlayable) {
            _uiState.update { it.copy(selectedItem = item, screen = Screen.DETAILS, errorMessage = null) }
        }
    }

    fun playSelectedItem(item: MediaItem) {
        val backendType = _uiState.value.settings.backendType
        syncClient.sendLoad(
            backend = backendType,
            itemId = item.id,
            title = item.title,
            subtitle = item.subtitle,
            posterUrl = item.posterUrl,
            durationMs = item.durationMs,
            autoPlay = true
        )
    }

    fun closeDetails() {
        _uiState.update { it.copy(selectedItem = null, screen = Screen.BROWSER) }
    }

    fun navigateBrowserBack(): Boolean {
        val stack = _uiState.value.navigationStack
        if (stack.isEmpty()) return false
        val newStack = stack.dropLast(1)
        if (newStack.isEmpty()) {
            selectLibrary(_uiState.value.selectedLibraryId)
        } else {
            val parent = newStack.last()
            viewModelScope.launch {
                _uiState.update { it.copy(isLoading = true) }
                runCatching { activeBackend().getChildren(parent.id) }
                    .onSuccess { children ->
                        _uiState.update {
                            it.copy(
                                navigationStack = newStack,
                                mediaItems = children,
                                isLoading = false
                            )
                        }
                    }
                    .onFailure { err ->
                        _uiState.update { it.copy(isLoading = false, errorMessage = err.message) }
                    }
            }
        }
        return true
    }

    private fun loadStreamForRoom(room: RoomState, forceHls: Boolean = false) {
        val itemId = room.itemId ?: return
        val backend = activeBackend(room.backend ?: _uiState.value.settings.backendType)
        val preferHls = forceHls || _uiState.value.settings.preferHlsTranscode
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                backend.getStreamInfo(itemId, preferHls = preferHls)
            }.onSuccess { stream ->
                _uiState.update {
                    it.copy(
                        currentStream = stream,
                        usingHlsFallback = preferHls,
                        screen = Screen.PLAYER,
                        isLoading = false
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Stream error: ${err.message}",
                        screen = Screen.BROWSER
                    )
                }
            }
        }
    }

    fun fallbackToHls() {
        val room = _uiState.value.activeRoom ?: return
        if (_uiState.value.usingHlsFallback) return
        loadStreamForRoom(room, forceHls = true)
    }

    fun openBrowserFromPlayer() {
        _uiState.update { it.copy(screen = Screen.BROWSER) }
        if (_uiState.value.libraries.isEmpty()) {
            loadBrowserHome()
        }
    }

    fun getTargetPositionMs(): Long {
        val state = _uiState.value
        val room = state.activeRoom ?: return 0L
        return DriftCalculator.computeTargetPositionMs(
            room = room,
            localNowMs = System.currentTimeMillis(),
            serverTimeOffsetMs = state.serverTimeOffsetMs
        )
    }

    override fun onCleared() {
        super.onCleared()
        stopHeartbeat()
        syncClient.disconnect()
    }
}
