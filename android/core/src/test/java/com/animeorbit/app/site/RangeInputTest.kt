package com.animeorbit.app.site

import okhttp3.*
import okio.buffer
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RangeInputTest {
    private val url = "https://example.invalid/video"
    private fun server(reply: (Long, Long) -> ByteArray) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val (start, end) = request.url.pathSegments.last().split("-").map(String::toLong)
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(reply(start, end).toResponseBody()).build()
    }.build()

    @Test fun preservesOrderAcrossUnalignedSeekAndShortFinalBlock() {
        val bytes = ByteArray(3_200_000) { (it * 31).toByte() }
        val second = CountDownLatch(1)
        val client = server { start, end ->
            if (start == 37L && !second.await(3, TimeUnit.SECONDS)) throw IOException("No read ahead")
            second.countDown()
            bytes.copyOfRange(start.toInt(), end.toInt() + 1)
        }
        RangeInput(client, url, 37, 3_100_001).use {
            assertArrayEquals(bytes.copyOfRange(37, 3_100_038), it.readBytes())
            assertEquals(-1, it.read())
        }
    }

    @Test fun incompleteResponseIsNotEndOfFile() {
        RangeInput(server { _, _ -> byteArrayOf(1) }, url, 0, 3).use {
            assertEquals(1, it.read())
            assertThrows(IOException::class.java) { it.read() }
        }
    }

    @Test fun closeCancelsPendingRanges() {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (!request.url.pathSegments.last().startsWith("0-")) {
                started.countDown()
                repeat(300) { if (!chain.call().isCanceled()) Thread.sleep(10) }
                if (!chain.call().isCanceled()) throw IOException("Not cancelled")
                cancelled.countDown()
                throw IOException("cancelled")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ByteArray(512 * 1024).toResponseBody()).build()
        }.build()
        val reader = RangeInput(client, url, 0, 2_000_000)
        reader.use { assertEquals(0, it.read()); assertTrue(started.await(3, TimeUnit.SECONDS)) }
        assertTrue(cancelled.await(3, TimeUnit.SECONDS))
        assertThrows(IOException::class.java) { reader.read() }
    }

    @Test(timeout = 12000) fun retriesOnlyTheUnreadSuffixAfterAStall() {
        val pipe = okio.Pipe(8)
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val paths = java.util.concurrent.CopyOnWriteArrayList<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            paths.add(request.url.pathSegments.last())
            val body = if (attempts.getAndIncrement() == 0) {
                pipe.sink.write(okio.Buffer().write(byteArrayOf(1, 2)), 2)
                pipe.source.buffer().asResponseBody()
            } else byteArrayOf(3, 4, 5).toResponseBody()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body).build()
        }.build()
        try {
            RangeInput(client, url, 12, 5).use {
                assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), it.readBytes())
            }
            assertEquals(listOf("12-16", "14-16"), paths)
        } finally { pipe.sink.close() }
    }
}
