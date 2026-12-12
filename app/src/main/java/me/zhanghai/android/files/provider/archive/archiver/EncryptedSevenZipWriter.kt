/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive.archiver

import java8.nio.channels.SeekableByteChannel
import java8.nio.file.Path
import me.zhanghai.android.files.provider.common.newInputStream
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.IOutCreateCallback
import net.sf.sevenzipjbinding.IOutItem7z
import net.sf.sevenzipjbinding.IOutStream
import net.sf.sevenzipjbinding.ISequentialInStream
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.SevenZipException
import net.sf.sevenzipjbinding.impl.OutItemFactory
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.nio.ByteBuffer

/**
 * Writes a 7z archive whose content and file names (header) are both AES-256 encrypted. libarchive
 * cannot do this, so it goes through 7-Zip-JBinding.
 */
object EncryptedSevenZipWriter {
    class Item(val file: Path, val name: String, val isDirectory: Boolean, val size: Long)

    // Our 0..5 compression levels (no compression ... ultra) to 7-Zip's 0..9.
    private val levelMap = intArrayOf(0, 1, 3, 5, 7, 9)

    @Throws(IOException::class)
    fun write(
        channel: SeekableByteChannel,
        items: List<Item>,
        // Null for no encryption at all.
        password: String?,
        // Also encrypt the file names (the archive header); only meaningful with a password.
        encryptHeader: Boolean,
        solid: Boolean,
        compressionLevel: Int,
        onFileStarted: (Item) -> Unit,
        onFileFinished: (Item) -> Unit,
        onBytes: (Int) -> Unit
    ) {
        var interrupted = false
        var currentStream: ItemInStream? = null
        val baseCallback = object : IOutCreateCallback<IOutItem7z> {
            override fun setOperationResult(operationResultOk: Boolean) {}

            override fun setTotal(total: Long) {}

            override fun setCompleted(complete: Long) {}

            override fun getItemInformation(
                index: Int,
                outItemFactory: OutItemFactory<IOutItem7z>
            ): IOutItem7z {
                val item = items[index]
                val outItem = outItemFactory.createOutItem()
                if (item.isDirectory) {
                    outItem.setPropertyIsDir(true)
                } else {
                    outItem.setDataSize(item.size)
                }
                outItem.setPropertyPath(item.name)
                return outItem
            }

            override fun getStream(i: Int): ISequentialInStream? {
                currentStream?.finish()
                currentStream = null
                if (Thread.currentThread().isInterrupted) {
                    interrupted = true
                    throw SevenZipException("Interrupted")
                }
                val item = items[i]
                onFileStarted(item)
                if (item.isDirectory) {
                    onFileFinished(item)
                    return null
                }
                val stream = try {
                    ItemInStream(item, item.file.newInputStream(), onBytes, onFileFinished) {
                        interrupted = true
                    }
                } catch (e: IOException) {
                    throw SevenZipException("Cannot read " + item.name, e)
                }
                currentStream = stream
                return stream
            }
        }
        // 7-Zip-JBinding encrypts exactly when the callback can supply a password.
        val callback: IOutCreateCallback<IOutItem7z> = if (password != null) {
            object : IOutCreateCallback<IOutItem7z> by baseCallback, ICryptoGetTextPassword {
                override fun cryptoGetTextPassword(): String = password
            }
        } else {
            baseCallback
        }
        val outStream = ChannelOutStream(channel)
        var outArchive: net.sf.sevenzipjbinding.IOutCreateArchive7z? = null
        try {
            outArchive = SevenZip.openOutArchive7z()
            val headerEncrypted = password != null && encryptHeader
            // setSolid(false) makes 7-Zip-JBinding drop the properties set before it (the level,
            // header encryption), so it must come first; with header encryption the archive is
            // always left solid.
            if (!headerEncrypted && !solid) {
                outArchive.setSolid(false)
            }
            if (headerEncrypted) {
                outArchive.setHeaderEncryption(true)
            }
            outArchive.setLevel(levelMap[compressionLevel.coerceIn(0, levelMap.size - 1)])
            outArchive.createArchive(outStream, items.size, callback)
        } catch (e: SevenZipException) {
            if (interrupted || Thread.currentThread().isInterrupted) {
                throw InterruptedIOException()
            }
            throw IOException(e.message, e)
        } finally {
            currentStream?.finish()
            try {
                outArchive?.close()
            } catch (ignored: IOException) {
            }
        }
    }

    private class ItemInStream(
        private val item: Item,
        private val inputStream: InputStream,
        private val onBytes: (Int) -> Unit,
        private val onFileFinished: (Item) -> Unit,
        private val onInterrupted: () -> Unit
    ) : ISequentialInStream {
        private var finished = false

        override fun read(data: ByteArray): Int {
            if (Thread.currentThread().isInterrupted) {
                onInterrupted()
                throw SevenZipException("Interrupted")
            }
            val read = try {
                inputStream.read(data)
            } catch (e: IOException) {
                throw SevenZipException("Cannot read " + item.name, e)
            }
            if (read < 0) {
                finish()
                return 0
            }
            onBytes(read)
            return read
        }

        override fun close() {
            finish()
        }

        fun finish() {
            if (finished) {
                return
            }
            finished = true
            try {
                inputStream.close()
            } catch (ignored: IOException) {
            }
            onFileFinished(item)
        }
    }

    private class ChannelOutStream(private val channel: SeekableByteChannel) : IOutStream {
        override fun seek(offset: Long, seekOrigin: Int): Long {
            try {
                val newPosition = when (seekOrigin) {
                    0 -> offset
                    1 -> channel.position() + offset
                    2 -> channel.size() + offset
                    else -> throw SevenZipException("Unknown seek origin $seekOrigin")
                }
                channel.position(newPosition)
                return newPosition
            } catch (e: IOException) {
                throw SevenZipException("Seek failed", e)
            }
        }

        override fun setSize(newSize: Long) {
            try {
                if (newSize < channel.size()) {
                    channel.truncate(newSize)
                }
            } catch (e: IOException) {
                throw SevenZipException("Set size failed", e)
            }
        }

        override fun write(data: ByteArray): Int {
            try {
                val buffer = ByteBuffer.wrap(data)
                var total = 0
                while (buffer.hasRemaining()) {
                    total += channel.write(buffer)
                }
                return total
            } catch (e: IOException) {
                throw SevenZipException("Write failed", e)
            }
        }

        // The channel is owned and closed by the caller.
        fun close() {}
    }
}
