package com.nuvio.tv.core.party

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Forbidden Video: the live part of a watch party — play/pause/seek messages and who is online —
 * over a WebSocket to the account website. Reconnects by itself if the connection drops.
 */
internal class PartyChannel(
    private val api: PartyApi,
    private val partyId: String,
    private val memberId: String,
) {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var connected = false
    @Volatile private var closed = false
    @Volatile private var lastTracked: JsonObject? = null
    private var loop: Job? = null

    val isConnected: Boolean
        get() = connected

    suspend fun open(
        scope: CoroutineScope,
        onMessage: (String, JsonObject) -> Unit,
        onPresence: (joins: Map<String, JsonObject>, leaves: Map<String, JsonObject>) -> Unit,
        onConnected: (Boolean) -> Unit,
    ) {
        closed = false
        loop = scope.launch {
            var backoffMs = 1_000L
            while (isActive && !closed) {
                val finished = kotlinx.coroutines.CompletableDeferred<Unit>()
                val listener = object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        connected = true
                        backoffMs = 1_000L
                        lastTracked?.let { send(webSocket, "track", it) }
                        onConnected(true)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val msg = runCatching { PartyApi.json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                        when (msg["t"]?.jsonPrimitive?.contentOrNull) {
                            "broadcast" -> {
                                val event = msg["event"]?.jsonPrimitive?.contentOrNull ?: return
                                val payload = runCatching { msg["payload"]!!.jsonObject }.getOrNull() ?: return
                                onMessage(event, payload)
                            }
                            "presence" -> {
                                val joins = runCatching { msg["joins"]!!.jsonObject.mapValues { it.value.jsonObject } }.getOrDefault(emptyMap())
                                val leaves = runCatching { msg["leaves"]!!.jsonObject.mapValues { it.value.jsonObject } }.getOrDefault(emptyMap())
                                onPresence(joins, leaves)
                            }
                        }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = done()
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = done()

                    private fun done() {
                        if (connected) {
                            connected = false
                            onConnected(false)
                        }
                        finished.complete(Unit)
                    }
                }
                socket = api.http.newWebSocket(
                    Request.Builder().url(api.socketUrl(partyId, memberId)).build(),
                    listener
                )
                finished.await()
                socket = null
                if (closed) break
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
            }
        }
    }

    suspend fun send(event: String, payload: JsonObject) {
        val ws = socket ?: return
        if (!connected) return
        ws.send(buildJsonObject {
            put("t", "broadcast")
            put("event", event)
            put("payload", payload)
        }.toString())
    }

    suspend fun track(payload: JsonObject) {
        lastTracked = payload
        val ws = socket ?: return
        if (!connected) return
        send(ws, "track", payload)
    }

    private fun send(ws: WebSocket, type: String, state: JsonObject) {
        ws.send(buildJsonObject {
            put("t", type)
            put("state", state)
        }.toString())
    }

    suspend fun close() {
        closed = true
        connected = false
        socket?.close(1000, "bye")
        socket = null
        loop?.cancel()
        loop = null
    }
}
