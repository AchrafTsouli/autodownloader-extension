package com.animeorbit.app.site

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher

private val megaClient = OkHttpClient.Builder()
    .dispatcher(okhttp3.Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 12
    })
    .connectionPool(okhttp3.ConnectionPool(16, 5, TimeUnit.MINUTES))
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .build()

/** Reads `mega://` addresses: fetches the encrypted bytes and decrypts them as they arrive. */
@OptIn(UnstableApi::class)
class MegaDataSource(private val readAhead: Boolean = false) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var input: InputStream? = null
    private var response: okhttp3.Response? = null
    private var cipher: Cipher? = null
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val parts = dataSpec.uri.pathSegments
        val id = dataSpec.uri.host ?: throw IOException("Bad MEGA address")
        val key = parts.firstOrNull() ?: throw IOException("Bad MEGA address")
        val link = HostStreams.Mega.link(id)
        if (dataSpec.position > link.size) throw androidx.media3.datasource.DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        val length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) link.size - dataSpec.position else minOf(dataSpec.length, link.size - dataSpec.position)
        remaining = length
        if (readAhead && length > 512 * 1024) {
            input = RangeInput(megaClient, link.url, dataSpec.position, length)
            cipher = HostStreams.Mega.cipher(key, dataSpec.position)
        } else if (length > 0) {
            val end = dataSpec.position + length - 1
            val call = megaClient.newCall(Request.Builder().url("${link.url}/${dataSpec.position}-$end").build())
            val answer = call.execute()
            if (!answer.isSuccessful) {
                answer.close()
                throw HttpDataSource.InvalidResponseCodeException(answer.code, answer.message, null, emptyMap(), dataSpec, ByteArray(0))
            }
            response = answer
            input = answer.body.byteStream()
            cipher = HostStreams.Mega.cipher(key, dataSpec.position)
        }
        opened = true
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining <= 0) return C.RESULT_END_OF_INPUT
        val stream = input ?: return C.RESULT_END_OF_INPUT
        val read = stream.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (read < 0) {
            if (remaining > 0) throw IOException("MEGA closed the connection early")
            return C.RESULT_END_OF_INPUT
        }
        cipher!!.update(buffer, offset, read, buffer, offset)
        remaining -= read
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        runCatching { input?.close() }
        runCatching { response?.close() }
        input = null; response = null; cipher = null; uri = null
        if (opened) { opened = false; transferEnded() }
    }
}

/** [upstream] for ordinary addresses, [MegaDataSource] for `mega://` ones. */
@OptIn(UnstableApi::class)
class HostDataSourceFactory(private val upstream: DataSource.Factory, private val readAhead: Boolean = false) : DataSource.Factory {
    override fun createDataSource(): DataSource = Routing(upstream.createDataSource(), readAhead)
}

@OptIn(UnstableApi::class)
private class Routing(private val http: DataSource, private val readAhead: Boolean) : DataSource {
    private var current: DataSource? = null
    private val listeners = mutableListOf<androidx.media3.datasource.TransferListener>()
    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
        listeners += transferListener
        http.addTransferListener(transferListener)
    }
    override fun open(dataSpec: DataSpec): Long {
        val source = if (HostStreams.Mega.isAddress(dataSpec.uri.toString())) MegaDataSource(readAhead).also { mega -> listeners.forEach(mega::addTransferListener) } else http
        current = source
        return source.open(dataSpec)
    }
    override fun read(buffer: ByteArray, offset: Int, length: Int) = current!!.read(buffer, offset, length)
    override fun getUri(): Uri? = current?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = current?.responseHeaders ?: emptyMap()
    override fun close() { current?.close(); current = null }
}
