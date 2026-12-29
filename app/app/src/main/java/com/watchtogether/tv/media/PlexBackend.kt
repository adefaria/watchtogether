package com.watchtogether.tv.media

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import java.security.cert.X509Certificate
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class PlexBackend(
    baseUrl: String,
    private val token: String,
    private val client: OkHttpClient = OkHttpClient(),
    private val clientIdentifier: String = "watchtogether-tv"
) : MediaBackend {

    override val type: BackendType = BackendType.PLEX

    private val rawBaseUrl: String = baseUrl.trimEnd('/')
    @Volatile
    private var resolvedBaseUrl: String? = null

    private suspend fun ensureBaseUrl(): String {
        resolvedBaseUrl?.let { return it }
        val resolved = resolvePlexDirectIfNeeded(rawBaseUrl)
        resolvedBaseUrl = resolved
        return resolved
    }

    private suspend fun resolvePlexDirectIfNeeded(urlStr: String): String = withContext(Dispatchers.IO) {
        val parsed = urlStr.toHttpUrlOrNull() ?: return@withContext urlStr
        if (!parsed.isHttps || parsed.host.endsWith(".plex.direct", ignoreCase = true)) {
            return@withContext urlStr
        }
        val ipv4 = runCatching {
            InetAddress.getAllByName(parsed.host)
                .filterIsInstance<Inet4Address>()
                .firstOrNull()
                ?.hostAddress
        }.getOrNull() ?: return@withContext urlStr

        val machineHash = runCatching {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            (factory.createSocket() as SSLSocket).use { socket ->
                socket.connect(InetSocketAddress(ipv4, parsed.port), 5000)
                socket.soTimeout = 5000
                socket.startHandshake()
                val certs = socket.session.peerCertificates
                extractPlexDirectHash(certs.firstOrNull() as? X509Certificate)
            }
        }.getOrNull() ?: return@withContext urlStr

        val dashedIp = ipv4.replace('.', '-')
        parsed.newBuilder()
            .host("$dashedIp.$machineHash.plex.direct")
            .build()
            .toString()
            .trimEnd('/')
    }

    private fun extractPlexDirectHash(cert: X509Certificate?): String? {
        if (cert == null) return null
        val sanNames = cert.subjectAlternativeNames
            ?.mapNotNull { entry -> entry.getOrNull(1) as? String }
            .orEmpty()
        val candidates = sanNames + listOf(cert.subjectX500Principal.name)
        for (candidate in candidates) {
            val match = PLEX_DIRECT_SAN_REGEX.find(candidate)
            if (match != null) return match.groupValues[1]
        }
        return null
    }

    private fun buildRequest(base: String, pathWithQuery: String): Request {
        val url = "$base$pathWithQuery"
        return Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("X-Plex-Token", token)
            .header("X-Plex-Client-Identifier", clientIdentifier)
            .header("X-Plex-Product", "WatchTogether")
            .header("X-Plex-Version", "0.1.0")
            .build()
    }

    private suspend fun getJson(pathWithQuery: String): JSONObject {
        val base = ensureBaseUrl()
        return withContext(Dispatchers.IO) {
            val req = buildRequest(base, pathWithQuery)
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Plex HTTP ${resp.code}: ${resp.message}")
                }
                val body = resp.body?.string().orEmpty()
                JSONObject(body)
            }
        }
    }

    override suspend fun testConnection(): Result<String> = runCatching {
        val json = getJson("/")
        val container = json.optJSONObject("MediaContainer")
        container?.optString("friendlyName")?.takeIf { it.isNotBlank() } ?: "Plex Media Server"
    }

    override suspend fun getLibraries(): List<MediaLibrary> {
        val json = getJson("/library/sections")
        val dirs = json.optJSONObject("MediaContainer")?.optJSONArray("Directory") ?: return emptyList()
        return buildList {
            for (i in 0 until dirs.length()) {
                val d = dirs.getJSONObject(i)
                val sectionType = d.optString("type")
                if (sectionType == "movie" || sectionType == "show") {
                    add(
                        MediaLibrary(
                            id = d.optString("key"),
                            title = d.optString("title", "Library"),
                            type = sectionType
                        )
                    )
                }
            }
        }
    }

    override suspend fun getNextUp(limit: Int): List<MediaItem> {
        val base = ensureBaseUrl()
        val cwJson = runCatching {
            getJson("/hubs/continueWatching?X-Plex-Container-Start=0&X-Plex-Container-Size=$limit")
        }.getOrNull()
        val cwContainer = cwJson?.optJSONObject("MediaContainer")
        val cwArr = cwContainer?.optJSONArray("Metadata")
            ?: cwContainer?.optJSONArray("Hub")?.optJSONObject(0)?.optJSONArray("Metadata")
        val cwItems = parseMetadataArray(cwArr, base).filter { it.type != MediaType.OTHER }
        if (cwItems.isNotEmpty()) return cwItems

        val deckJson = getJson("/library/onDeck?X-Plex-Container-Start=0&X-Plex-Container-Size=$limit")
        return parseMetadataArray(
            deckJson.optJSONObject("MediaContainer")?.optJSONArray("Metadata"),
            base
        ).filter { it.type != MediaType.OTHER }
    }

    override suspend fun getContinueWatching(limit: Int): List<MediaItem> {
        val base = ensureBaseUrl()
        val cwJson = getJson("/hubs/continueWatching?X-Plex-Container-Start=0&X-Plex-Container-Size=$limit")
        val cwContainer = cwJson.optJSONObject("MediaContainer")
        val cwArr = cwContainer?.optJSONArray("Metadata")
            ?: cwContainer?.optJSONArray("Hub")?.optJSONObject(0)?.optJSONArray("Metadata")
        return parseMetadataArray(cwArr, base).filter { it.type != MediaType.OTHER }
    }

    override suspend fun getRecentlyAdded(limit: Int): List<MediaItem> {
        val json = getJson("/library/recentlyAdded?X-Plex-Container-Start=0&X-Plex-Container-Size=$limit")
        return parseMetadataArray(json.optJSONObject("MediaContainer")?.optJSONArray("Metadata"), ensureBaseUrl())
    }

    override suspend fun getRecentlyAddedMovies(limit: Int): List<MediaItem> {
        val json = getJson("/library/recentlyAdded?type=1&X-Plex-Container-Start=0&X-Plex-Container-Size=$limit")
        return parseMetadataArray(json.optJSONObject("MediaContainer")?.optJSONArray("Metadata"), ensureBaseUrl())
    }

    override suspend fun getRecentlyAddedShows(limit: Int): List<MediaItem> {
        val json = getJson("/library/recentlyAdded?type=4&X-Plex-Container-Start=0&X-Plex-Container-Size=$limit")
        return parseMetadataArray(json.optJSONObject("MediaContainer")?.optJSONArray("Metadata"), ensureBaseUrl())
    }

    override suspend fun getPlaylists(limit: Int): List<MediaItem> {
        val json = getJson("/playlists?playlistType=video&X-Plex-Container-Start=0&X-Plex-Container-Size=$limit")
        return parseMetadataArray(json.optJSONObject("MediaContainer")?.optJSONArray("Metadata"), ensureBaseUrl())
    }

    override suspend fun getWatchlist(limit: Int): List<MediaItem> {
        val base = ensureBaseUrl()
        val wlJson = withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://discover.provider.plex.tv/library/sections/watchlist/all?X-Plex-Container-Start=0&X-Plex-Container-Size=$limit")
                .header("Accept", "application/json")
                .header("X-Plex-Token", token)
                .header("X-Plex-Client-Identifier", clientIdentifier)
                .header("X-Plex-Product", PRODUCT)
                .header("X-Plex-Version", VERSION)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Plex Watchlist HTTP ${resp.code}")
                JSONObject(resp.body?.string().orEmpty())
            }
        }
        val wlArr = wlJson.optJSONObject("MediaContainer")?.optJSONArray("Metadata") ?: return emptyList()
        val matched = mutableListOf<MediaItem>()
        for (i in 0 until wlArr.length()) {
            val title = wlArr.optJSONObject(i)?.optString("title")?.takeIf { it.isNotBlank() } ?: continue
            val hit = search(title, 1).firstOrNull()
            if (hit != null) matched.add(hit)
        }
        return matched
    }

    override suspend fun getLibraryItems(libraryId: String, offset: Int, limit: Int): List<MediaItem> {
        val json = getJson(
            "/library/sections/$libraryId/all?X-Plex-Container-Start=$offset&X-Plex-Container-Size=$limit"
        )
        return parseMetadataArray(json.optJSONObject("MediaContainer")?.optJSONArray("Metadata"), ensureBaseUrl())
    }

    override suspend fun getChildren(parentItemId: String): List<MediaItem> {
        if (parentItemId.startsWith("playlist:")) {
            val pid = parentItemId.removePrefix("playlist:")
            val json = getJson("/playlists/$pid/items")
            return parseMetadataArray(json.optJSONObject("MediaContainer")?.optJSONArray("Metadata"), ensureBaseUrl())
        }
        val json = getJson("/library/metadata/$parentItemId/children")
        return parseMetadataArray(json.optJSONObject("MediaContainer")?.optJSONArray("Metadata"), ensureBaseUrl())
    }

    override suspend fun search(query: String, limit: Int): List<MediaItem> {
        val encoded = query.trim().let {
            ("http://localhost/?" + "q=$it").toHttpUrlOrNull()?.encodedQuery?.removePrefix("q=") ?: it
        }
        val json = getJson("/hubs/search?query=$encoded&limit=$limit")
        val hubs = json.optJSONObject("MediaContainer")?.optJSONArray("Hub") ?: return emptyList()
        val base = ensureBaseUrl()
        val results = mutableListOf<MediaItem>()
        for (i in 0 until hubs.length()) {
            val hub = hubs.getJSONObject(i)
            val items = parseMetadataArray(hub.optJSONArray("Metadata"), base)
            results.addAll(items.filter { it.type != MediaType.OTHER })
        }
        return results.take(limit)
    }

    override suspend fun getStreamInfo(itemId: String, preferHls: Boolean): StreamInfo {
        val base = ensureBaseUrl()
        if (preferHls) {
            val hlsUrl = "$base/video/:/transcode/universal/start.m3u8" +
                "?path=%2Flibrary%2Fmetadata%2F$itemId" +
                "&mediaIndex=0&partIndex=0&protocol=hls&directPlay=0&directStream=1" +
                "&X-Plex-Token=$token&X-Plex-Client-Identifier=$clientIdentifier"
            return StreamInfo(
                url = hlsUrl,
                mimeType = "application/x-mpegURL",
                isHls = true
            )
        }

        val json = getJson("/library/metadata/$itemId")
        val meta = json.optJSONObject("MediaContainer")
            ?.optJSONArray("Metadata")
            ?.optJSONObject(0)
            ?: throw IOException("Plex metadata not found for $itemId")

        val partKey = meta.optJSONArray("Media")
            ?.optJSONObject(0)
            ?.optJSONArray("Part")
            ?.optJSONObject(0)
            ?.optString("key")
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("No playable media part found for $itemId")

        return StreamInfo(
            url = "$base$partKey?X-Plex-Token=$token",
            isHls = false
        )
    }

    private fun parseMetadataArray(arr: JSONArray?, base: String): List<MediaItem> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val mediaType = when (obj.optString("type")) {
                    "movie" -> MediaType.MOVIE
                    "show" -> MediaType.SERIES
                    "season" -> MediaType.SEASON
                    "episode" -> MediaType.EPISODE
                    "playlist" -> MediaType.PLAYLIST
                    else -> MediaType.OTHER
                }
                val rawKey = obj.optString("ratingKey")
                val itemId = if (mediaType == MediaType.PLAYLIST) "playlist:$rawKey" else rawKey
                val thumbPath = obj.optString("thumb").takeIf { it.isNotBlank() }
                    ?: obj.optString("parentThumb").takeIf { it.isNotBlank() }
                val artPath = obj.optString("art").takeIf { it.isNotBlank() }
                    ?: obj.optString("grandparentArt").takeIf { it.isNotBlank() }
                    ?: obj.optString("parentArt").takeIf { it.isNotBlank() }

                val year = obj.optInt("year", 0).takeIf { it > 0 }
                val parentTitle = obj.optString("grandparentTitle").takeIf { it.isNotBlank() }
                    ?: obj.optString("parentTitle").takeIf { it.isNotBlank() }
                val seasonNum = obj.optInt("parentIndex", -1).takeIf { it >= 0 }
                val episodeNum = obj.optInt("index", -1).takeIf { it >= 0 }

                val subtitle = when (mediaType) {
                    MediaType.EPISODE -> {
                        val code = if (seasonNum != null && episodeNum != null) {
                            "S%02dE%02d".format(seasonNum, episodeNum)
                        } else null
                        listOfNotNull(parentTitle, code).joinToString(" • ").ifBlank { null }
                    }
                    MediaType.MOVIE -> year?.toString()
                    else -> year?.toString() ?: parentTitle
                }

                add(
                    MediaItem(
                        id = itemId,
                        title = obj.optString("title", "Untitled"),
                        subtitle = subtitle,
                        overview = obj.optString("summary").takeIf { it.isNotBlank() },
                        type = mediaType,
                        posterUrl = thumbPath?.let { "$base$it?X-Plex-Token=$token" },
                        backdropUrl = artPath?.let { "$base$it?X-Plex-Token=$token" },
                        durationMs = obj.optLong("duration", 0L),
                        year = year,
                        parentTitle = parentTitle,
                        seasonNumber = seasonNum,
                        episodeNumber = episodeNum
                    )
                )
            }
        }
    }

    data class PlexPin(val id: Long, val code: String)

    companion object {
        private val IPV4_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
        private val PLEX_DIRECT_SAN_REGEX = Regex("""\*\.([a-zA-Z0-9]+)\.plex\.direct""")
        private const val PLEX_TV_PINS_URL = "https://plex.tv/api/v2/pins"
        private const val PLEX_TV_RESOURCES_URL = "https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1"
        private const val PRODUCT = "WatchTogether"
        private const val VERSION = "0.1.0"

        suspend fun discoverBestServerUrl(
            token: String,
            client: OkHttpClient = OkHttpClient(),
            clientIdentifier: String = "watchtogether-tv"
        ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(PLEX_TV_RESOURCES_URL)
                    .get()
                    .header("Accept", "application/json")
                    .header("X-Plex-Token", token)
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .header("X-Plex-Product", PRODUCT)
                    .header("X-Plex-Version", VERSION)
                    .build()

                val resources = client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Plex resources HTTP ${resp.code}: ${resp.message}")
                    }
                    JSONArray(resp.body?.string().orEmpty())
                }

                data class Candidate(val serverName: String, val uri: String, val priority: Int)
                val candidates = mutableListOf<Candidate>()

                for (i in 0 until resources.length()) {
                    val res = resources.optJSONObject(i) ?: continue
                    val provides = res.optString("provides")
                    if (!provides.contains("server")) continue
                    val name = res.optString("name", "Plex Server")
                    val owned = res.optBoolean("owned", false)
                    val conns = res.optJSONArray("connections") ?: continue
                    for (j in 0 until conns.length()) {
                        val c = conns.optJSONObject(j) ?: continue
                        val uri = c.optString("uri").trimEnd('/')
                        if (uri.isBlank()) continue
                        val local = c.optBoolean("local", false)
                        val relay = c.optBoolean("relay", false)
                        val isHttps = uri.startsWith("https://", ignoreCase = true)
                        var score = if (owned) 0 else 100
                        score += when {
                            local && isHttps -> 0
                            local -> 10
                            !relay && isHttps -> 20
                            !relay -> 30
                            isHttps -> 40
                            else -> 50
                        }
                        candidates.add(Candidate(name, uri, score))
                    }
                }

                val probeClient = client.newBuilder()
                    .connectTimeout(3, TimeUnit.SECONDS)
                    .readTimeout(3, TimeUnit.SECONDS)
                    .build()

                for (cand in candidates.sortedBy { it.priority }) {
                    val ok = runCatching {
                        val probeReq = Request.Builder()
                            .url("${cand.uri}/")
                            .get()
                            .header("Accept", "application/json")
                            .header("X-Plex-Token", token)
                            .header("X-Plex-Client-Identifier", clientIdentifier)
                            .header("X-Plex-Product", PRODUCT)
                            .header("X-Plex-Version", VERSION)
                            .build()
                        probeClient.newCall(probeReq).execute().use { it.isSuccessful }
                    }.getOrDefault(false)
                    if (ok) {
                        return@runCatching cand.uri to cand.serverName
                    }
                }

                throw IOException("No reachable Plex server found for this account")
            }
        }

        suspend fun requestPin(
            client: OkHttpClient = OkHttpClient(),
            clientIdentifier: String = "watchtogether-tv"
        ): Result<PlexPin> = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(PLEX_TV_PINS_URL)
                    .post("".toRequestBody(null))
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .header("X-Plex-Product", PRODUCT)
                    .header("X-Plex-Version", VERSION)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Plex PIN HTTP ${resp.code}: ${resp.message}")
                    }
                    val json = JSONObject(resp.body?.string().orEmpty())
                    PlexPin(id = json.getLong("id"), code = json.getString("code"))
                }
            }
        }

        suspend fun checkPinToken(
            pinId: Long,
            client: OkHttpClient = OkHttpClient(),
            clientIdentifier: String = "watchtogether-tv"
        ): Result<String?> = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$PLEX_TV_PINS_URL/$pinId")
                    .get()
                    .header("Accept", "application/json")
                    .header("X-Plex-Client-Identifier", clientIdentifier)
                    .header("X-Plex-Product", PRODUCT)
                    .header("X-Plex-Version", VERSION)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Plex PIN check HTTP ${resp.code}: ${resp.message}")
                    }
                    val json = JSONObject(resp.body?.string().orEmpty())
                    json.optString("authToken").takeIf { it.isNotBlank() && it != "null" }
                }
            }
        }
    }
}
