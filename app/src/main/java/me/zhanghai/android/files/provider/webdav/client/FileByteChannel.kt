/*
 * Copyright (c) 2024 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.webdav.client

import at.bitfire.dav4jvm.DavResource
import at.bitfire.dav4jvm.exception.HttpException
import at.bitfire.dav4jvm.property.webdav.GetContentLength
import me.zhanghai.android.files.provider.common.AbstractFileByteChannel
import me.zhanghai.android.files.provider.common.EMPTY
import me.zhanghai.android.files.provider.common.readFully
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer

// https://blog.sphere.chronosempire.org.uk/2012/11/21/webdav-and-the-http-patch-nightmare
class FileByteChannel(
    private val resource: DavResource,
    private val patchSupport: PatchSupport,
    isAppend: Boolean
) : AbstractFileByteChannel(isAppend) {
    private var nextSequentialWritePosition = 0L
    // Players ask for the size repeatedly; each uncached call is a PROPFIND round trip.
    @Volatile
    private var cachedSize: Long? = null
    private var sequentialWriteOutputStream: OutputStream? = null

    @Throws(IOException::class)
    override fun onRead(position: Long, size: Int): ByteBuffer {
        // Long transfers from cloud drives are often cut ("Connection reset"); retrying the same
        // range request resumes exactly where it stopped.
        var attempt = 0
        while (true) {
            try {
                return readRange(position, size)
            } catch (e: HttpException) {
                throw e
            } catch (e: IOException) {
                if (e is java.io.InterruptedIOException || ++attempt > MAX_READ_RETRIES) {
                    throw e
                }
                try {
                    Thread.sleep(1000L * attempt)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException()
                }
            }
        }
    }

    @Throws(IOException::class)
    private fun readRange(position: Long, size: Int): ByteBuffer {
        val inputStream = try {
            resource.getRangeCompat("*/*", position, size, null) { cachedSize = it }
        } catch (e: HttpException) {
            if (e.code == HTTP_RANGE_NOT_SATISFIABLE) {
                // We were reading at/past end of file
                return ByteBuffer::class.EMPTY
            }
            throw e
        }
        val destination = ByteBuffer.allocate(size)
        val limit = inputStream.use {
            it.readFully(destination.array(), destination.arrayOffset(), size)
        }
        destination.limit(limit)
        return destination
    }

    @Throws(IOException::class)
    override fun onWrite(position: Long, source: ByteBuffer) {
        cachedSize = null
        when (patchSupport) {
            PatchSupport.APACHE ->
                resource.putRangeCompat(source, position) {}
            PatchSupport.SABRE ->
                resource.patchCompat(source, position) {}
            PatchSupport.NONE -> {
                if (position != nextSequentialWritePosition) {
                    throw IOException("Unsupported non-sequential write")
                }
                val outputStream = sequentialWriteOutputStream
                    ?: resource.putCompat().also { sequentialWriteOutputStream = it }
                val remaining = source.remaining()
                // I don't think we are using native or read-only ByteBuffer, so just call array()
                // here.
                outputStream.write(
                    source.array(), source.arrayOffset() + source.position(), remaining
                )
                nextSequentialWritePosition += remaining
            }
        }
    }

    @Throws(IOException::class)
    override fun onTruncate(size: Long) {
        cachedSize = null
        if (size == 0L) {
            resource.put(byteArrayOf().toRequestBody()) {}
        } else {
            throw IOException("Unsupported truncate to non-zero size")
        }
    }

    @Throws(IOException::class)
    override fun onSize(): Long {
        cachedSize?.let { return it }
        val getContentLength =
            Client.findProperties(resource, GetContentLength.NAME)[GetContentLength::class.java]
                ?: throw IOException("Missing GetContentLength")
        val size = getContentLength.contentLength ?: throw IOException("Invalid GetContentLength")
        cachedSize = size
        return size
    }

    @Throws(IOException::class)
    override fun onClose() {
        sequentialWriteOutputStream?.close()
    }

    companion object {
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
        private const val MAX_READ_RETRIES = 8
    }
}
