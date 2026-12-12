package me.zhanghai.android.files.file

import android.net.Uri
import android.webkit.MimeTypeMap
import fi.iki.elonen.NanoHTTPD
import java8.nio.channels.SeekableByteChannel
import java8.nio.file.Path
import java8.nio.file.StandardOpenOption
import me.zhanghai.android.files.provider.common.newByteChannel
import me.zhanghai.android.files.util.DebugLog
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A tiny loopback HTTP server that serves any [Path] with Range support, so that media players
 * can stream files from remote providers (WebDAV, FTP, SFTP...) through a plain http:// URL
 * instead of a proxied file descriptor.
 */
object HttpStreamServer {
    private val tokensByPath = ConcurrentHashMap<Path, String>()
    private val pathsByToken = ConcurrentHashMap<String, Path>()
    private var server: Server? = null

    @Synchronized
    fun uriFor(path: Path): Uri? {
        val server = server ?: try {
            Server().also {
                it.start(NanoHTTPD.SOCKET_READ_TIMEOUT, true)
                this.server = it
            }
        } catch (t: Throwable) {
            DebugLog.log("http stream server start failed", t)
            return null
        }
        val token = tokensByPath.getOrPut(path) {
            UUID.randomUUID().toString().replace("-", "").also { pathsByToken[it] = path }
        }
        val name = path.fileName?.toString() ?: "file"
        return Uri.parse("http://127.0.0.1:${server.listeningPort}/$token/${Uri.encode(name)}")
    }

    private class Server : NanoHTTPD("127.0.0.1", 0) {
        override fun serve(session: IHTTPSession): Response {
            val token = session.uri.trimStart('/').substringBefore('/')
            val path = pathsByToken[token]
                ?: return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "")
            return try {
                respond(session, path)
            } catch (t: Throwable) {
                DebugLog.log("http stream error", t)
                newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "")
            }
        }

        private fun respond(session: IHTTPSession, path: Path): Response {
            val channel = path.newByteChannel(StandardOpenOption.READ)
            var keepOpen = false
            try {
                val size = channel.size()
                val extension = path.fileName?.toString()?.substringAfterLast('.', "")
                    ?.lowercase().orEmpty()
                val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                    ?: "application/octet-stream"
                var start = 0L
                var end = size - 1
                var partial = false
                val range = session.headers["range"]
                if (range != null && range.startsWith("bytes=")) {
                    val spec = range.removePrefix("bytes=").substringBefore(',').trim()
                    val first = spec.substringBefore('-')
                    val last = spec.substringAfter('-', "")
                    if (first.isEmpty()) {
                        // Suffix range: the last N bytes.
                        val suffix = last.toLongOrNull() ?: 0L
                        start = (size - suffix).coerceAtLeast(0)
                    } else {
                        start = first.toLongOrNull() ?: 0L
                        end = last.toLongOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
                    }
                    partial = true
                }
                if (start >= size && size > 0 || start > end) {
                    return newFixedLengthResponse(
                        Response.Status.RANGE_NOT_SATISFIABLE, MIME_PLAINTEXT, ""
                    ).apply { addHeader("Content-Range", "bytes */$size") }
                }
                val length = if (size == 0L) 0L else end - start + 1
                val status = if (partial) Response.Status.PARTIAL_CONTENT else Response.Status.OK
                val response = if (session.method == Method.HEAD) {
                    newFixedLengthResponse(status, mimeType, ByteArrayInputStream(ByteArray(0)), 0)
                        .apply { addHeader("Content-Length", length.toString()) }
                } else {
                    keepOpen = true
                    newFixedLengthResponse(
                        status, mimeType, ChannelInputStream(channel, start, length), length
                    )
                }
                response.addHeader("Accept-Ranges", "bytes")
                if (partial) {
                    response.addHeader("Content-Range", "bytes $start-$end/$size")
                }
                return response
            } finally {
                if (!keepOpen) {
                    try {
                        channel.close()
                    } catch (ignored: Throwable) {
                    }
                }
            }
        }
    }

    private class ChannelInputStream(
        private val channel: SeekableByteChannel,
        start: Long,
        private var remaining: Long
    ) : InputStream() {
        init {
            channel.position(start)
        }

        override fun read(): Int {
            val bytes = ByteArray(1)
            return if (read(bytes, 0, 1) == -1) -1 else bytes[0].toInt() and 0xFF
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            if (remaining <= 0) {
                return -1
            }
            val read = channel.read(ByteBuffer.wrap(bytes, offset, minOf(length.toLong(), remaining).toInt()))
            if (read <= 0) {
                return -1
            }
            remaining -= read
            return read
        }

        override fun close() {
            try {
                channel.close()
            } catch (ignored: Throwable) {
            }
        }
    }
}

/** The URI to hand to a media player: a loopback http:// URL for remote providers. */
fun Path.streamingUriOrNull(): Uri? = HttpStreamServer.uriFor(this)
