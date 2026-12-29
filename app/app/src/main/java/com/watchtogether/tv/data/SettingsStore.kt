package com.watchtogether.tv.data

import android.content.Context
import com.watchtogether.tv.media.BackendType

data class AppSettings(
    val roomServerUrl: String = "http://192.168.1.100:8090",
    val participantName: String = "Living Room TV",
    val backendType: BackendType = BackendType.PLEX,
    val plexUrl: String = "http://192.168.1.100:32400",
    val plexToken: String = "",
    val plexServerName: String = "",
    val jellyfinUrl: String = "http://192.168.1.100:8096",
    val jellyfinToken: String = "",
    val jellyfinUserId: String = "",
    val preferHlsTranscode: Boolean = false,
    val hiddenTabIds: Set<String> = emptySet(),
    val tabOrder: List<String> = emptyList(),
    val lastRoomId: String = ""
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("watchtogether_prefs", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        roomServerUrl = prefs.getString("room_server_url", "http://192.168.1.100:8090") ?: "http://192.168.1.100:8090",
        participantName = prefs.getString("participant_name", "Living Room TV") ?: "Living Room TV",
        backendType = BackendType.fromWire(prefs.getString("backend_type", "plex")) ?: BackendType.PLEX,
        plexUrl = prefs.getString("plex_url", "http://192.168.1.100:32400") ?: "http://192.168.1.100:32400",
        plexToken = prefs.getString("plex_token", "") ?: "",
        plexServerName = prefs.getString("plex_server_name", "") ?: "",
        jellyfinUrl = prefs.getString("jellyfin_url", "http://192.168.1.100:8096") ?: "http://192.168.1.100:8096",
        jellyfinToken = prefs.getString("jellyfin_token", "") ?: "",
        jellyfinUserId = prefs.getString("jellyfin_user_id", "") ?: "",
        preferHlsTranscode = prefs.getBoolean("prefer_hls", false),
        hiddenTabIds = prefs.getStringSet("hidden_tab_ids", emptySet())?.toSet() ?: emptySet(),
        tabOrder = prefs.getString("tab_order", "")
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList(),
        lastRoomId = prefs.getString("last_room_id", "") ?: ""
    )

    fun save(settings: AppSettings) {
        prefs.edit()
            .putString("room_server_url", settings.roomServerUrl.trim())
            .putString("participant_name", settings.participantName.trim())
            .putString("backend_type", settings.backendType.wireName)
            .putString("plex_url", settings.plexUrl.trim())
            .putString("plex_token", settings.plexToken.trim())
            .putString("plex_server_name", settings.plexServerName.trim())
            .putString("jellyfin_url", settings.jellyfinUrl.trim())
            .putString("jellyfin_token", settings.jellyfinToken.trim())
            .putString("jellyfin_user_id", settings.jellyfinUserId.trim())
            .putBoolean("prefer_hls", settings.preferHlsTranscode)
            .putStringSet("hidden_tab_ids", settings.hiddenTabIds)
            .putString("tab_order", settings.tabOrder.joinToString(","))
            .putString("last_room_id", settings.lastRoomId)
            .apply()
    }
}
