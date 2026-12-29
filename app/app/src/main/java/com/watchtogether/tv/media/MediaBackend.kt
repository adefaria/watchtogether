package com.watchtogether.tv.media

interface MediaBackend {
    val type: BackendType

    suspend fun testConnection(): Result<String>

    suspend fun getLibraries(): List<MediaLibrary>

    suspend fun getNextUp(limit: Int = 24): List<MediaItem>

    suspend fun getContinueWatching(limit: Int = 24): List<MediaItem> = getNextUp(limit)

    suspend fun getRecentlyAdded(limit: Int = 20): List<MediaItem>

    suspend fun getRecentlyAddedMovies(limit: Int = 24): List<MediaItem> = getRecentlyAdded(limit)

    suspend fun getRecentlyAddedShows(limit: Int = 24): List<MediaItem> = getRecentlyAdded(limit)

    suspend fun getPlaylists(limit: Int = 24): List<MediaItem> = emptyList()

    suspend fun getWatchlist(limit: Int = 24): List<MediaItem> = emptyList()

    suspend fun getLibraryItems(
        libraryId: String,
        offset: Int = 0,
        limit: Int = 60
    ): List<MediaItem>

    suspend fun getChildren(parentItemId: String): List<MediaItem>

    suspend fun search(query: String, limit: Int = 40): List<MediaItem>

    suspend fun getStreamInfo(itemId: String, preferHls: Boolean = false): StreamInfo
}
