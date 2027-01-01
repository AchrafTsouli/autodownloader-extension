package com.animeorbit.app.site

import okhttp3.*
import okio.Pipe
import okio.buffer
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

/**
 * Sequential reader for a MEGA byte interval. Up to six independent requests
 * run ahead: the first block is 512 KiB for fast initial playback/header reads,
 * then subsequent blocks ramp to 1 MiB (~4 MB/s sustained). Each pipe exposes
 * bytes immediately while the caller decrypts strictly in file order.
 */
class RangeInput(
    private val client: OkHttpClient, private val url: String, position: Long, length: Long
) : InputStream() {
    private val end = position + length
    private var next = position
    private var started = 0
    private var completed = 0
    private val pending = ArrayDeque<Part>()
    private var closed = false

    private inner class Part(val start: Long, val count: Long, val attempt: Int = 0) : Callback {
        val call = client.newCall(Request.Builder().url("$url/$start-${start + count - 1}").build())
        val pipe = Pipe(count)
        val input = pipe.source.apply { timeout().timeout(8, TimeUnit.SECONDS) }.buffer().inputStream()
        @Volatile var error: IOException? = null
        var remaining = count

        override fun onFailure(call: Call, e: IOException) {
            error = e
            pipe.sink.close()
        }

        override fun onResponse(call: Call, response: Response) {
            try {
                response.use {
                    if (!it.isSuccessful) throw IOException("Video range HTTP ${it.code}")
                    val stream = it.body.source()
                    var left = count
                    while (left > 0) {
                        if (stream.exhausted()) throw IOException("Incomplete video range")
                        val n = minOf(left, stream.buffer.size)
                        pipe.sink.write(stream.buffer, n)
                        left -= n
                    }
                }
            } catch (e: IOException) {
                error = e
            } finally {
                pipe.sink.close()
            }
        }
    }

    private fun fill() {
        val limit = if (completed == 0) 2 else 6
        while (next < end && pending.size < limit) {
            val chunk = if (started == 0) 512L * 1024 else 1024L * 1024
            val size = minOf(chunk, end - next)
            val part = Part(next, size)
            pending.addLast(part)
            next += size
            started++
            part.call.enqueue(part)
        }
    }

    override fun read(): Int {
        val byte = ByteArray(1)
        return if (read(byte, 0, 1) < 0) -1 else byte[0].toInt() and 255
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (closed) throw IOException("Closed")
        if (length == 0) return 0
        fill()
        val part = pending.firstOrNull() ?: return -1
        val n = try {
            part.input.read(buffer, offset, length)
        } catch (e: InterruptedIOException) {
            // A stalled range must not hold up all the completed ones behind it.
            // Resume at the first unread byte, preserving the caller's stream position.
            if (part.attempt >= 4 || Thread.currentThread().isInterrupted || closed) throw e
            pending.removeFirst()
            part.call.cancel()
            part.input.close()
            val retry = Part(part.start + part.count - part.remaining, part.remaining, part.attempt + 1)
            pending.addFirst(retry)
            retry.call.enqueue(retry)
            return read(buffer, offset, length)
        }
        if (n < 0) throw part.error ?: IOException("Incomplete video range")
        part.remaining -= n
        if (part.remaining == 0L) {
            pending.removeFirst().input.close()
            completed++
            fill()
        }
        return n
    }

    override fun close() {
        closed = true
        for (part in pending) {
            part.call.cancel()
            part.input.close()
        }
        pending.clear()
    }
}
