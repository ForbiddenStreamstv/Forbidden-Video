package com.forbiddenvideo.tv.party

import android.os.Handler
import android.os.Looper
import com.forbiddenvideo.tv.data.AppJson
import com.forbiddenvideo.tv.data.TorrentSource
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** What the host shares with everyone in the room. */
@Serializable
data class PartyMedia(
    val metaId: String,
    val type: String,
    val name: String,
    val poster: String? = null,
    val videoId: String,
    val episodeLabel: String? = null,
    val url: String = "",
    val torrent: TorrentSource? = null,
    val headers: Map<String, String> = emptyMap(),
    val rated: String? = null,
)

sealed interface PartyState {
    data object Idle : PartyState
    data object Connecting : PartyState
    data class InRoom(
        val code: String,
        val isHost: Boolean,
        val members: List<String>,
        val media: PartyMedia,
        val positionMs: Long,
        val playing: Boolean,
    ) : PartyState
    data class Error(val message: String) : PartyState
}

sealed interface PartyCommand {
    data class Play(val positionMs: Long) : PartyCommand
    data class Pause(val positionMs: Long) : PartyCommand
    data class Seek(val positionMs: Long) : PartyCommand
    /** Periodic position from the host; guests correct drift with it. */
    data class Heartbeat(val positionMs: Long, val playing: Boolean) : PartyCommand
}

/**
 * Talks to the watch party server (see /server in the project) over a WebSocket.
 * The host creates a room and gets a 6-character code; guests type the code to join.
 * Play, pause and seek from anyone in the room are relayed to everyone else.
 */
class WatchPartyClient(private val http: OkHttpClient) {
    private val main = Handler(Looper.getMainLooper())
    private var socket: WebSocket? = null

    private val _state = MutableStateFlow<PartyState>(PartyState.Idle)
    val state: StateFlow<PartyState> = _state.asStateFlow()

    private val _commands = MutableSharedFlow<PartyCommand>(extraBufferCapacity = 16)
    val commands: SharedFlow<PartyCommand> = _commands.asSharedFlow()

    val inRoom: PartyState.InRoom? get() = _state.value as? PartyState.InRoom

    fun create(serverUrl: String, name: String, media: PartyMedia) = connect(serverUrl) {
        buildJsonObject {
            put("t", "create")
            put("name", name)
            put("media", AppJson.encodeToJsonElement(PartyMedia.serializer(), media))
        }
    }

    fun join(serverUrl: String, name: String, code: String) = connect(serverUrl) {
        buildJsonObject {
            put("t", "join")
            put("name", name)
            put("code", code.trim().uppercase())
        }
    }

    fun sendPlay(pos: Long) = sendSync("play", pos)
    fun sendPause(pos: Long) = sendSync("pause", pos)
    fun sendSeek(pos: Long) = sendSync("seek", pos)

    fun sendHeartbeat(pos: Long, playing: Boolean) {
        if (inRoom?.isHost != true) return
        socket?.send(buildJsonObject { put("t", "heartbeat"); put("pos", pos); put("playing", playing) }.toString())
    }

    fun leave() {
        socket?.send(buildJsonObject { put("t", "leave") }.toString())
        socket?.close(1000, "bye")
        socket = null
        _state.value = PartyState.Idle
    }

    fun clearError() { if (_state.value is PartyState.Error) _state.value = PartyState.Idle }

    private fun sendSync(action: String, pos: Long) {
        if (inRoom == null) return
        socket?.send(buildJsonObject { put("t", "sync"); put("action", action); put("pos", pos) }.toString())
    }

    private fun connect(serverUrl: String, firstMessage: () -> JsonObject) {
        socket?.cancel()
        _state.value = PartyState.Connecting
        val url = serverUrl.trim().let {
            when {
                it.startsWith("ws://") || it.startsWith("wss://") -> it
                it.startsWith("http://") -> "ws://" + it.removePrefix("http://")
                it.startsWith("https://") -> "wss://" + it.removePrefix("https://")
                else -> "ws://$it"
            }
        }
        val request = runCatching { Request.Builder().url(url).build() }.getOrElse {
            _state.value = PartyState.Error("Invalid server address: $serverUrl")
            return
        }
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(firstMessage().toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                main.post { handle(text) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                main.post {
                    if (socket === webSocket) {
                        socket = null
                        _state.value = PartyState.Error("Lost connection to the watch party server (${t.message ?: "unknown error"})")
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                main.post { if (socket === webSocket) { socket = null; _state.value = PartyState.Idle } }
            }
        })
    }

    private fun handle(text: String) {
        val msg = runCatching { AppJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        fun str(k: String) = msg[k]?.jsonPrimitive?.contentOrNull
        fun long(k: String) = msg[k]?.jsonPrimitive?.longOrNull ?: 0L

        when (str("t")) {
            "created", "joined" -> {
                val room = msg["room"]?.jsonObject ?: return
                val media = AppJson.decodeFromJsonElement(PartyMedia.serializer(), room["media"] ?: return)
                _state.value = PartyState.InRoom(
                    code = room["code"]?.jsonPrimitive?.contentOrNull ?: "",
                    isHost = str("t") == "created",
                    members = room["members"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList(),
                    media = media,
                    positionMs = room["pos"]?.jsonPrimitive?.longOrNull ?: 0L,
                    playing = room["playing"]?.jsonPrimitive?.booleanOrNull ?: false,
                )
            }
            "members" -> inRoom?.let { r ->
                _state.value = r.copy(
                    members = msg["members"]?.jsonArray?.map { it.jsonPrimitive.content } ?: r.members,
                    isHost = msg["youAreHost"]?.jsonPrimitive?.booleanOrNull ?: r.isHost,
                )
            }
            "sync" -> {
                val pos = long("pos")
                when (str("action")) {
                    "play" -> _commands.tryEmit(PartyCommand.Play(pos))
                    "pause" -> _commands.tryEmit(PartyCommand.Pause(pos))
                    "seek" -> _commands.tryEmit(PartyCommand.Seek(pos))
                }
            }
            "heartbeat" -> _commands.tryEmit(
                PartyCommand.Heartbeat(long("pos"), msg["playing"]?.jsonPrimitive?.booleanOrNull ?: true)
            )
            "error" -> {
                socket?.close(1000, null)
                socket = null
                _state.value = PartyState.Error(str("message") ?: "Watch party error")
            }
        }
    }
}
