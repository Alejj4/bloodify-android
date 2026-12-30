package com.bloodify.android.core

import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Android OkHttp backend backing Blood `librespot`'s `bm_http_*` and `bm_ws_*` FFI hooks.
 */
object NetBridge {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val nextId = AtomicLong(1L)
    private val underWay = AtomicInteger(0)

    private class HttpReqState {
        val lock = Object()
        @Volatile var call: Call? = null
        @Volatile var state: Int = 0 // 0=Running, 1=Done, 2=Failed
        @Volatile var status: Int = 0
        @Volatile var headers: Map<String, String> = emptyMap()
        @Volatile var why: String = ""
        val buf = ArrayDeque<ByteArray>()
        var bufOffset = 0
        var cancelled = false
    }

    private class WsState {
        val lock = Object()
        @Volatile var ws: WebSocket? = null
        val messages = ArrayDeque<ByteArray>()
        @Volatile var closed = false
        @Volatile var lastHeardMs = System.currentTimeMillis()
    }

    private val httpMap = ConcurrentHashMap<Long, HttpReqState>()
    private val wsMap = ConcurrentHashMap<Long, WsState>()

    @JvmStatic
    fun httpStart(
        method: String,
        url: String,
        headersText: String,
        body: ByteArray,
        timeoutMs: Int,
        gentle: Int
    ): Long {
        val id = nextId.getAndIncrement()
        val st = HttpReqState()
        httpMap[id] = st
        underWay.incrementAndGet()

        val reqBuilder = try {
            Request.Builder().url(url)
        } catch (e: Exception) {
            httpMap.remove(id)
            underWay.decrementAndGet()
            return 0L
        }

        var contentType: String? = null
        if (headersText.isNotEmpty()) {
            for (line in headersText.split('\n')) {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim()
                    if (k.isNotEmpty()) {
                        if (k.equals("Content-Type", ignoreCase = true)) contentType = v
                        try { reqBuilder.addHeader(k, v) } catch (_: Exception) {}
                    }
                }
            }
        }

        val upper = method.uppercase()
        val reqBody = when {
            upper == "GET" || upper == "HEAD" -> null
            else -> body.toRequestBody(contentType?.toMediaTypeOrNull())
        }
        try {
            reqBuilder.method(upper, reqBody)
        } catch (_: Exception) {
            httpMap.remove(id)
            underWay.decrementAndGet()
            return 0L
        }

        val reqClient = if (timeoutMs > 0 && timeoutMs != 15000) {
            client.newBuilder()
                .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .writeTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .build()
        } else client

        val call = reqClient.newCall(reqBuilder.build())
        st.call = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                synchronized(st.lock) {
                    if (!st.cancelled) {
                        st.why = e.message ?: "network failure"
                        st.state = 2
                    }
                    st.lock.notifyAll()
                }
                underWay.decrementAndGet()
            }

            override fun onResponse(call: Call, response: Response) {
                try {
                    val hdrMap = HashMap<String, String>()
                    for (i in 0 until response.headers.size) {
                        hdrMap[response.headers.name(i).lowercase()] = response.headers.value(i)
                    }
                    synchronized(st.lock) {
                        st.status = response.code
                        st.headers = hdrMap
                        st.lock.notifyAll()
                    }
                    val stream = response.body?.byteStream()
                    if (stream != null) {
                        val tmp = ByteArray(16384)
                        while (!st.cancelled) {
                            val n = stream.read(tmp)
                            if (n <= 0) break
                            val chunk = tmp.copyOf(n)
                            synchronized(st.lock) {
                                st.buf.addLast(chunk)
                                st.lock.notifyAll()
                            }
                        }
                    }
                    synchronized(st.lock) {
                        if (st.state == 0) st.state = 1
                        st.lock.notifyAll()
                    }
                } catch (e: Exception) {
                    synchronized(st.lock) {
                        if (!st.cancelled) {
                            st.why = e.message ?: "stream read error"
                            st.state = 2
                        }
                        st.lock.notifyAll()
                    }
                } finally {
                    response.close()
                    underWay.decrementAndGet()
                }
            }
        })
        return id
    }

    @JvmStatic
    fun httpUnderWay(): Long = underWay.get().toLong().coerceAtLeast(0L)

    @JvmStatic
    fun httpState(h: Long): Int = httpMap[h]?.state ?: 2

    @JvmStatic
    fun httpStatus(h: Long): Int = httpMap[h]?.status ?: 0

    @JvmStatic
    fun httpHeader(h: Long, name: String): String {
        val st = httpMap[h] ?: return ""
        return st.headers[name.lowercase()] ?: ""
    }

    @JvmStatic
    fun httpWhy(h: Long): String = httpMap[h]?.why ?: ""

    @JvmStatic
    fun httpTake(h: Long, maxBytes: Int): ByteArray {
        val st = httpMap[h] ?: return ByteArray(0)
        synchronized(st.lock) {
            if (st.buf.isEmpty() || maxBytes <= 0) return ByteArray(0)
            val out = ByteArrayOutputStream(minOf(maxBytes, 16384))
            var remain = maxBytes
            while (remain > 0 && st.buf.isNotEmpty()) {
                val head = st.buf.peekFirst() ?: break
                val avail = head.size - st.bufOffset
                val take = minOf(remain, avail)
                out.write(head, st.bufOffset, take)
                st.bufOffset += take
                remain -= take
                if (st.bufOffset >= head.size) {
                    st.buf.removeFirst()
                    st.bufOffset = 0
                }
            }
            return out.toByteArray()
        }
    }

    @JvmStatic
    fun httpWait(h: Long, ms: Int) {
        val st = httpMap[h] ?: return
        synchronized(st.lock) {
            if (st.buf.isEmpty() && st.state == 0) {
                try {
                    st.lock.wait(ms.toLong().coerceAtLeast(1L))
                } catch (_: InterruptedException) {}
            }
        }
    }

    @JvmStatic
    fun httpDrop(h: Long) {
        val st = httpMap.remove(h) ?: return
        synchronized(st.lock) {
            st.cancelled = true
            st.lock.notifyAll()
        }
        st.call?.cancel()
    }

    @JvmStatic
    fun wsStart(url: String): Long {
        val req = try {
            Request.Builder().url(url).build()
        } catch (_: Exception) {
            return 0L
        }
        val id = nextId.getAndIncrement()
        val st = WsState()
        wsMap[id] = st
        st.ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                st.lastHeardMs = System.currentTimeMillis()
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                synchronized(st.lock) {
                    st.lastHeardMs = System.currentTimeMillis()
                    st.messages.addLast(text.toByteArray(Charsets.UTF_8))
                }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                synchronized(st.lock) {
                    st.lastHeardMs = System.currentTimeMillis()
                    st.messages.addLast(bytes.toByteArray())
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                st.closed = true
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                st.closed = true
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                st.closed = true
            }
        })
        return id
    }

    @JvmStatic
    fun wsSize(h: Long): Long {
        val st = wsMap[h] ?: return -2L
        synchronized(st.lock) {
            val head = st.messages.peekFirst()
            return when {
                head != null -> head.size.toLong()
                st.closed -> -2L
                else -> -1L
            }
        }
    }

    @JvmStatic
    fun wsTake(h: Long): ByteArray {
        val st = wsMap[h] ?: return ByteArray(0)
        synchronized(st.lock) {
            return st.messages.pollFirst() ?: ByteArray(0)
        }
    }

    @JvmStatic
    fun wsSend(h: Long, msg: String) {
        wsMap[h]?.ws?.send(msg)
    }

    @JvmStatic
    fun wsPing(h: Long, send: Int): Long {
        val st = wsMap[h] ?: return 0L
        if (send != 0) {
            st.ws?.send("{\"type\":\"ping\"}")
        }
        return (System.currentTimeMillis() - st.lastHeardMs).coerceAtLeast(0L)
    }

    @JvmStatic
    fun wsDrop(h: Long) {
        val st = wsMap.remove(h) ?: return
        st.closed = true
        st.ws?.close(1000, "bye")
    }
}
