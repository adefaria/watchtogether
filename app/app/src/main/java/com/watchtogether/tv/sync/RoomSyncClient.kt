package com.watchtogether.tv.sync

import com.watchtogether.tv.media.BackendType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class RoomSyncClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
) {
    private var webSocket: WebSocket? = null
    var myClientId: String? = null
        private set

    private val _events = MutableSharedFlow<SyncEvent>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<SyncEvent> = _events.asSharedFlow()

    suspend fun fetchRooms(serverBaseUrl: String): List<RoomState> = withContext(Dispatchers.IO) {
        val base = serverBaseUrl.trimEnd('/')
        val req = Request.Builder().url("$base/api/rooms").build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Server HTTP ${resp.code}")
            val json = JSONObject(resp.body?.string().orEmpty())
            val arr = json.optJSONArray("rooms") ?: return@withContext emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    add(parseRoom(arr.getJSONObject(i)))
                }
            }
        }
    }

    suspend fun createRoom(serverBaseUrl: String, name: String, backend: BackendType? = null): RoomState =
        withContext(Dispatchers.IO) {
            val base = serverBaseUrl.trimEnd('/')
            val bodyJson = JSONObject().put("name", name)
            if (backend != null) bodyJson.put("backend", backend.wireName)
            val req = Request.Builder()
                .url("$base/api/rooms")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Create room failed (${resp.code})")
                val json = JSONObject(resp.body?.string().orEmpty())
                parseRoom(json.getJSONObject("room"))
            }
        }

    suspend fun deleteRoom(serverBaseUrl: String, roomId: String) = withContext(Dispatchers.IO) {
        val base = serverBaseUrl.trimEnd('/')
        val req = Request.Builder().url("$base/api/rooms/$roomId").delete().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Delete room failed (${resp.code})")
        }
    }

    fun connectAndJoin(serverBaseUrl: String, roomId: String, participantName: String, clientId: String? = null) {
        disconnect()
        val wsUrl = toWebSocketUrl(serverBaseUrl)
        val req = Request.Builder().url(wsUrl).build()

        webSocket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val joinMsg = JSONObject()
                    .put("type", "JOIN")
                    .put("roomId", roomId)
                    .put("name", participantName)
                if (!clientId.isNullOrBlank()) {
                    joinMsg.put("clientId", clientId)
                }
                webSocket.send(joinMsg.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val json = JSONObject(text)
                    when (val type = json.optString("type")) {
                        "JOINED" -> {
                            val cid = json.optString("clientId")
                            myClientId = cid
                            val room = parseRoom(json.getJSONObject("room"))
                            _events.tryEmit(SyncEvent.Connected(cid, room))
                        }
                        "ROOM_STATE" -> {
                            val room = parseRoom(json.getJSONObject("room"))
                            val reason = json.optString("reason")
                            val actorId = json.optString("actorId").takeIf { it.isNotBlank() }
                            _events.tryEmit(SyncEvent.RoomUpdated(room, reason, actorId))
                        }
                        "PONG" -> {
                            val room = parseRoom(json.getJSONObject("room"))
                            val serverTime = json.optLong("serverTime", System.currentTimeMillis())
                            val clientTime = if (json.has("clientTime") && !json.isNull("clientTime")) {
                                json.optLong("clientTime")
                            } else null
                            _events.tryEmit(SyncEvent.Pong(room, serverTime, clientTime))
                        }
                        "ROOM_DELETED" -> {
                            _events.tryEmit(SyncEvent.RoomDeleted(json.optString("roomId")))
                        }
                        "ERROR" -> {
                            _events.tryEmit(SyncEvent.Error(json.optString("error", "Sync error")))
                        }
                        else -> Unit
                    }
                }.onFailure { err ->
                    _events.tryEmit(SyncEvent.Error(err.message ?: "Malformed sync message"))
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _events.tryEmit(SyncEvent.Disconnected)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _events.tryEmit(SyncEvent.Error(t.message ?: "WebSocket connection failed"))
                _events.tryEmit(SyncEvent.Disconnected)
            }
        })
    }

    fun sendLoad(
        backend: BackendType,
        itemId: String,
        title: String,
        subtitle: String?,
        posterUrl: String?,
        durationMs: Long,
        autoPlay: Boolean = true
    ) {
        val msg = JSONObject()
            .put("type", "LOAD")
            .put("backend", backend.wireName)
            .put("itemId", itemId)
            .put("title", title)
            .put("subtitle", subtitle ?: JSONObject.NULL)
            .put("posterUrl", posterUrl ?: JSONObject.NULL)
            .put("durationMs", durationMs)
            .put("autoPlay", autoPlay)
        webSocket?.send(msg.toString())
    }

    fun sendPlay(positionMs: Long) {
        val msg = JSONObject().put("type", "PLAY").put("positionMs", positionMs.coerceAtLeast(0L))
        webSocket?.send(msg.toString())
    }

    fun sendPause(positionMs: Long) {
        val msg = JSONObject().put("type", "PAUSE").put("positionMs", positionMs.coerceAtLeast(0L))
        webSocket?.send(msg.toString())
    }

    fun sendSeek(positionMs: Long) {
        val msg = JSONObject().put("type", "SEEK").put("positionMs", positionMs.coerceAtLeast(0L))
        webSocket?.send(msg.toString())
    }

    fun sendBuffering(buffering: Boolean, positionMs: Long) {
        val msg = JSONObject()
            .put("type", "BUFFERING")
            .put("buffering", buffering)
            .put("positionMs", positionMs.coerceAtLeast(0L))
        webSocket?.send(msg.toString())
    }

    fun sendPing(positionMs: Long) {
        val msg = JSONObject()
            .put("type", "PING")
            .put("positionMs", positionMs.coerceAtLeast(0L))
            .put("clientTime", System.currentTimeMillis())
        webSocket?.send(msg.toString())
    }

    fun disconnect() {
        webSocket?.close(1000, "Client disconnected")
        webSocket = null
        myClientId = null
    }

    companion object {
        fun toWebSocketUrl(serverBaseUrl: String): String {
            val trimmed = serverBaseUrl.trim().trimEnd('/')
            return when {
                trimmed.startsWith("https://", ignoreCase = true) ->
                    "wss://${trimmed.removePrefix("https://")}/ws"
                trimmed.startsWith("http://", ignoreCase = true) ->
                    "ws://${trimmed.removePrefix("http://")}/ws"
                trimmed.startsWith("wss://", ignoreCase = true) || trimmed.startsWith("ws://", ignoreCase = true) ->
                    "$trimmed/ws"
                else -> "ws://$trimmed/ws"
            }
        }

        fun parseRoom(obj: JSONObject): RoomState {
            val participantsArr = obj.optJSONArray("participants")
            val participants = buildList {
                if (participantsArr != null) {
                    for (i in 0 until participantsArr.length()) {
                        val p = participantsArr.getJSONObject(i)
                        add(
                            ParticipantState(
                                clientId = p.optString("clientId"),
                                name = p.optString("name", "TV"),
                                buffering = p.optBoolean("buffering", false),
                                positionMs = p.optLong("positionMs", 0L)
                            )
                        )
                    }
                }
            }
            return RoomState(
                id = obj.optString("id"),
                name = obj.optString("name", "Room"),
                backend = BackendType.fromWire(obj.optString("backend").takeIf { it.isNotBlank() && it != "null" }),
                itemId = obj.optString("itemId").takeIf { it.isNotBlank() && it != "null" },
                title = obj.optString("title").takeIf { it.isNotBlank() && it != "null" },
                subtitle = obj.optString("subtitle").takeIf { it.isNotBlank() && it != "null" },
                posterUrl = obj.optString("posterUrl").takeIf { it.isNotBlank() && it != "null" },
                durationMs = obj.optLong("durationMs", 0L),
                isPlaying = obj.optBoolean("isPlaying", false),
                positionMs = obj.optLong("positionMs", 0L),
                projectedPositionMs = obj.optLong("projectedPositionMs", obj.optLong("positionMs", 0L)),
                updatedAt = obj.optLong("updatedAt", 0L),
                serverTime = obj.optLong("serverTime", System.currentTimeMillis()),
                participants = participants
            )
        }
    }
}
