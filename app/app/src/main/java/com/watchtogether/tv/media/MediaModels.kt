package com.watchtogether.tv.media

enum class BackendType(val wireName: String, val displayName: String) {
    PLEX("plex", "Plex"),
    JELLYFIN("jellyfin", "Jellyfin");

    companion object {
        fun fromWire(value: String?): BackendType? =
            entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) }
    }
}

enum class MediaType {
    MOVIE,
    SERIES,
    SEASON,
    EPISODE,
    PLAYLIST,
    OTHER
}

enum class VirtualCategory(val id: String, val title: String) {
    NEXT_UP("NEXT_UP", "Next Up"),
    CONTINUE_WATCHING("CONTINUE_WATCHING", "Continue Watching"),
    RECENT_MOVIES("RECENT_MOVIES", "New Movies"),
    RECENT_SHOWS("RECENT_SHOWS", "New Shows"),
    PLAYLISTS("PLAYLISTS", "Playlists"),
    WATCHLIST("WATCHLIST", "Watchlist")
}

data class BrowserTab(
    val id: String,
    val title: String
)

fun buildOrderedTabs(libraries: List<MediaLibrary>, tabOrder: List<String>): List<BrowserTab> {
    val all = VirtualCategory.entries.map { BrowserTab(it.id, it.title) } +
        libraries.map { BrowserTab(it.id, it.title) }
    if (tabOrder.isEmpty()) return all
    val byId = all.associateBy { it.id }
    val ordered = tabOrder.mapNotNull { byId[it] }
    val remaining = all.filter { it.id !in tabOrder }
    return ordered + remaining
}

data class MediaLibrary(
    val id: String,
    val title: String,
    val type: String
)

data class MediaItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val overview: String? = null,
    val type: MediaType = MediaType.MOVIE,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val durationMs: Long = 0L,
    val year: Int? = null,
    val parentTitle: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null
) {
    val isPlayable: Boolean
        get() = type == MediaType.MOVIE || type == MediaType.EPISODE
}

data class StreamInfo(
    val url: String,
    val mimeType: String? = null,
    val isHls: Boolean = false,
    val headers: Map<String, String> = emptyMap()
)
