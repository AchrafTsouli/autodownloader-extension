package com.animeorbit.desktop.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A Chrome DevTools Protocol error answer. */
class CdpException(message: String) : IOException(message)

/**
 * One WebSocket to the browser (the DevTools "browser" endpoint), with
 * flattened sessions: every page and frame the browser attaches is reached
 * through the same connection by its session id.
 */
class Cdp private constructor(private val socket: WebSocket, private val closed: CompletableDeferred<Unit>) {
    private val nextId = AtomicInteger(0)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    private val listeners = CopyOnWriteArrayList<(method: String, params: JSONObject, sessionId: String?) -> Unit>()

    val isOpen get() = !closed.isCompleted

    /** Sends [method] and waits for its answer's `result`. */
    suspend fun call(method: String, params: JSONObject = JSONObject(), sessionId: String? = null, timeoutMs: Long = 30_000): JSONObject {
        val id = nextId.incrementAndGet()
        val answer = CompletableDeferred<JSONObject>()
        pending[id] = answer
        val message = JSONObject().put("id", id).put("method", method).put("params", params)
        if (sessionId != null) message.put("sessionId", sessionId)
        if (!socket.send(message.toString())) { pending.remove(id); throw CdpException("Browser connection closed") }
        val reply = try { withTimeout(timeoutMs) { answer.await() } } finally { pending.remove(id) }
        reply.optJSONObject("error")?.let { throw CdpException("$method: ${it.optString("message")}") }
        return reply.optJSONObject("result") ?: JSONObject()
    }

    /** Fire and forget: for setup calls whose answer does not matter (a frame may already be gone). */
    fun send(method: String, params: JSONObject = JSONObject(), sessionId: String? = null) {
        val message = JSONObject().put("id", nextId.incrementAndGet()).put("method", method).put("params", params)
        if (sessionId != null) message.put("sessionId", sessionId)
        socket.send(message.toString())
    }

    fun onEvent(listener: (method: String, params: JSONObject, sessionId: String?) -> Unit) { listeners += listener }

    fun close() { socket.close(1000, null) }

    private fun receive(text: String) {
        val message = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (message.has("id")) {
            pending[message.getInt("id")]?.complete(message)
            return
        }
        val method = message.optString("method").ifEmpty { return }
        val params = message.optJSONObject("params") ?: JSONObject()
        val session = message.optString("sessionId").ifEmpty { null }
        for (listener in listeners) runCatching { listener(method, params, session) }
    }

    companion object {
        private val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()

        suspend fun connect(url: String): Cdp {
            val opened = CompletableDeferred<Unit>()
            val closed = CompletableDeferred<Unit>()
            var cdp: Cdp? = null
            val early = mutableListOf<String>()
            val socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val current = cdp
                    if (current != null) current.receive(text) else synchronized(early) { early += text }
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.complete(Unit); failAll(cdp) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    opened.completeExceptionally(t); closed.complete(Unit); failAll(cdp)
                }
            })
            withTimeout(15_000) { opened.await() }
            return Cdp(socket, closed).also { created ->
                cdp = created
                synchronized(early) { early.forEach(created::receive); early.clear() }
            }
        }

        private fun failAll(cdp: Cdp?) {
            cdp ?: return
            cdp.pending.values.forEach { it.completeExceptionally(CdpException("Browser connection closed")) }
        }
    }
}
