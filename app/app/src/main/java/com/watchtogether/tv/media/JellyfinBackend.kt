package com.watchtogether.tv.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

class JellyfinBackend(
    baseUrl: String,
    private val token: String,
    private val userId: String = "",
    private val client: OkHttpClient = OkHttpClient(),
    private val deviceId: String = "watchtogether-tv"
) : MediaBackend {

    override val type: BackendType = BackendType.JELLYFIN

    private val normalizedBaseUrl: String = baseUrl.trimEnd('/')

    private fun authHeaderValue(): String =
        "MediaBrowser Client=\"WatchTogether\", Device=\"AndroidTV\", DeviceId=\"$deviceId\", Version=\"0.1.0\", Token=\"$token\""

    private fun buildRequest(pathWithQuery: String): Request {
        val builder = Request.Builder()
            .url("$normalizedBaseUrl$pathWithQuery")
            .header("Accept", "application/json")
            .header("Authorization", authHeaderValue())
            .header("X-Emby-Authorization", authHeaderValue())
        if (token.isNotBlank()) {
            builder.header("X-Emby-Token", token)
        }
        return builder.build()
    }

    private suspend fun getJsonString(pathWithQuery: String): String = withContext(Dispatchers.IO) {
        val req = buildRequest(pathWithQuery)
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Jellyfin HTTP ${resp.code}: ${resp.message}")
            }
            resp.body?.string().orEmpty()
        }
    }

    override suspend fun testConnection(): Result<String> = runCatching {
        val raw = getJsonString("/System/Info")
        val json = JSONObject(raw)
        json.optString("ServerName").takeIf { it.isNotBlank() } ?: "Jellyfin Server"
    }

    private suspend fun resolveUserId(): String {
        if (userId.isNotBlank()) return userId
        val meId = runCatching {
            val raw = getJsonString("/Users/Me")
            JSONObject(raw).optString("Id").takeIf { it.isNotBlank() }
        }.getOrNull()
        if (meId != null) return meId

        val usersRaw = getJsonString("/Users")
        val users = JSONArray(usersRaw)
        for (i in 0 until users.length()) {
            val id = users.optJSONObject(i)?.optString("Id")?.takeIf { it.isNotBlank() }
            if (id != null) return id
        }
        throw IOException("Unable to resolve Jellyfin user ID")
    }

    override suspend fun getLibraries(): List<MediaLibrary> {
        val uid = resolveUserId()
        val raw = getJsonString("/Users/$uid/Views")
        val items = JSONObject(raw).optJSONArray("Items") ?: return emptyList()
        return buildList {
            for (i in 0 until items.length()) {
                val obj = items.getJSONObject(i)
                val collectionType = obj.optString("CollectionType", "mixed")
                if (collectionType in listOf("movies", "tvshows", "mixed", "")) {
                    add(
                        MediaLibrary(
                            id = obj.optString("Id"),
                            title = obj.optString("Name", "Library"),
                            type = collectionType
                        )
                    )
                }
            }
        }
    }

    override suspend fun getNextUp(limit: Int): List<MediaItem> {
        val uid = resolveUserId()
        val raw = getJsonString("/Shows/NextUp?UserId=$uid&Limit=$limit&Fields=Overview,RunTimeTicks")
        return parseItemsArray(JSONObject(raw).optJSONArray("Items"))
    }

    override suspend fun getContinueWatching(limit: Int): List<MediaItem> {
        val uid = resolveUserId()
        val raw = getJsonString("/Users/$uid/Items/Resume?Limit=$limit&Fields=Overview,RunTimeTicks")
        return parseItemsArray(JSONObject(raw).optJSONArray("Items"))
    }

    override suspend fun getRecentlyAdded(limit: Int): List<MediaItem> {
        val uid = resolveUserId()
        val raw = getJsonString("/Users/$uid/Items/Latest?Limit=$limit&Fields=Overview,RunTimeTicks")
        return parseItemsArray(JSONArray(raw))
    }

    override suspend fun getRecentlyAddedMovies(limit: Int): List<MediaItem> {
        val uid = resolveUserId()
        val raw = getJsonString("/Users/$uid/Items/Latest?Limit=$limit&IncludeItemTypes=Movie&Fields=Overview,RunTimeTicks")
        return parseItemsArray(JSONArray(raw))
    }

    override suspend fun getRecentlyAddedShows(limit: Int): List<MediaItem> {
        val uid = resolveUserId()
        val raw = getJsonString("/Users/$uid/Items/Latest?Limit=$limit&IncludeItemTypes=Episode,Series&Fields=Overview,RunTimeTicks")
        return parseItemsArray(JSONArray(raw))
    }

    override suspend fun getPlaylists(limit: Int): List<MediaItem> {
        val uid = resolveUserId()
        val raw = getJsonString("/Users/$uid/Items?Recursive=true&IncludeItemTypes=Playlist&Limit=$limit&Fields=Overview")
        return parseItemsArray(JSONObject(raw).optJSONArray("Items"))
    }

    override suspend fun getLibraryItems(libraryId: String, offset: Int, limit: Int): List<MediaItem> {
        val uid = resolveUserId()
        val raw = getJsonString(
            "/Users/$uid/Items?ParentId=$libraryId&StartIndex=$offset&Limit=$limit" +
                "&Recursive=true&IncludeItemTypes=Movie,Series&SortBy=SortName&SortOrder=Ascending&Fields=Overview"
        )
        return parseItemsArray(JSONObject(raw).optJSONArray("Items"))
    }

    override suspend fun getChildren(parentItemId: String): List<MediaItem> {
        val uid = resolveUserId()
        val raw = getJsonString(
            "/Users/$uid/Items?ParentId=$parentItemId&SortBy=IndexNumber&SortOrder=Ascending&Fields=Overview"
        )
        return parseItemsArray(JSONObject(raw).optJSONArray("Items"))
    }

    override suspend fun search(query: String, limit: Int): List<MediaItem> {
        val uid = resolveUserId()
        val encoded = query.trim().let {
            ("http://localhost/?q=$it").toHttpUrlOrNull()?.encodedQuery?.removePrefix("q=") ?: it
        }
        val raw = getJsonString(
            "/Users/$uid/Items?SearchTerm=$encoded&Recursive=true&IncludeItemTypes=Movie,Series,Episode&Limit=$limit&Fields=Overview"
        )
        return parseItemsArray(JSONObject(raw).optJSONArray("Items"))
    }

    override suspend fun getStreamInfo(itemId: String, preferHls: Boolean): StreamInfo {
        return if (preferHls) {
            StreamInfo(
                url = "$normalizedBaseUrl/Videos/$itemId/master.m3u8?MediaSourceId=$itemId&api_key=$token&VideoCodec=h264&AudioCodec=aac",
                mimeType = "application/x-mpegURL",
                isHls = true
            )
        } else {
            StreamInfo(
                url = "$normalizedBaseUrl/Videos/$itemId/stream?Static=true&api_key=$token",
                isHls = false
            )
        }
    }

    private fun parseItemsArray(arr: JSONArray?): List<MediaItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("Id")
                val mediaType = when (obj.optString("Type")) {
                    "Movie" -> MediaType.MOVIE
                    "Series" -> MediaType.SERIES
                    "Season" -> MediaType.SEASON
                    "Episode" -> MediaType.EPISODE
                    else -> MediaType.OTHER
                }
                val year = obj.optInt("ProductionYear", 0).takeIf { it > 0 }
                val seriesName = obj.optString("SeriesName").takeIf { it.isNotBlank() }
                val seasonNum = obj.optInt("ParentIndexNumber", -1).takeIf { it >= 0 }
                val episodeNum = obj.optInt("IndexNumber", -1).takeIf { it >= 0 }
                val ticks = obj.optLong("RunTimeTicks", 0L)
                val durationMs = if (ticks > 0) ticks / 10_000L else 0L

                val subtitle = when (mediaType) {
                    MediaType.EPISODE -> {
                        val code = if (seasonNum != null && episodeNum != null) {
                            "S%02dE%02d".format(seasonNum, episodeNum)
                        } else null
                        listOfNotNull(seriesName, code).joinToString(" • ").ifBlank { null }
                    }
                    MediaType.MOVIE -> year?.toString()
                    else -> year?.toString()
                }

                val hasPrimary = obj.optJSONObject("ImageTags")?.has("Primary") == true
                val posterId = if (hasPrimary) id else obj.optString("SeriesId").takeIf { it.isNotBlank() } ?: id
                val hasBackdrop = (obj.optJSONArray("BackdropImageTags")?.length() ?: 0) > 0
                val backdropId = if (hasBackdrop) {
                    id
                } else {
                    obj.optString("ParentBackdropItemId").takeIf { it.isNotBlank() }
                        ?: obj.optString("SeriesId").takeIf { it.isNotBlank() }
                        ?: id
                }

                add(
                    MediaItem(
                        id = id,
                        title = obj.optString("Name", "Untitled"),
                        subtitle = subtitle,
                        overview = obj.optString("Overview").takeIf { it.isNotBlank() },
                        type = mediaType,
                        posterUrl = "$normalizedBaseUrl/Items/$posterId/Images/Primary?maxWidth=400&api_key=$token",
                        backdropUrl = "$normalizedBaseUrl/Items/$backdropId/Images/Backdrop?maxWidth=1280&api_key=$token",
                        durationMs = durationMs,
                        year = year,
                        parentTitle = seriesName,
                        seasonNumber = seasonNum,
                        episodeNumber = episodeNum
                    )
                )
            }
        }
    }

    companion object {
        suspend fun authenticateByName(
            baseUrl: String,
            username: String,
            password: String,
            client: OkHttpClient = OkHttpClient(),
            deviceId: String = "watchtogether-tv"
        ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
            runCatching {
                val trimmedUser = username.trim()
                if (trimmedUser.isEmpty()) {
                    throw IOException("Enter your Jellyfin username first")
                }
                val normalized = baseUrl.trim().trimEnd('/')
                val payload = JSONObject()
                    .put("Username", trimmedUser)
                    .put("Pw", password)
                    .toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())

                val authHeader =
                    "MediaBrowser Client=\"WatchTogether\", Device=\"AndroidTV\", DeviceId=\"$deviceId\", Version=\"0.2.0\""
                val req = Request.Builder()
                    .url("$normalized/Users/AuthenticateByName")
                    .header("Accept", "application/json")
                    .header("Authorization", authHeader)
                    .header("X-Emby-Authorization", authHeader)
                    .post(payload)
                    .build()

                client.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val detail = bodyStr.take(120).ifBlank { resp.message }
                        throw IOException("Jellyfin login failed (${resp.code}): $detail")
                    }
                    val json = JSONObject(bodyStr)
                    val token = json.getString("AccessToken")
                    val uid = json.getJSONObject("User").getString("Id")
                    token to uid
                }
            }
        }
    }
}
