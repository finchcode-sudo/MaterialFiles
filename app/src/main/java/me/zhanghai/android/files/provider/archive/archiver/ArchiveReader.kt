/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive.archiver

import androidx.preference.PreferenceManager
import java8.nio.channels.SeekableByteChannel
import java8.nio.charset.StandardCharsets
import java8.nio.file.Path
import me.zhanghai.android.files.R
import me.zhanghai.android.files.provider.common.DelegateForceableSeekableByteChannel
import me.zhanghai.android.files.provider.common.DelegateInputStream
import me.zhanghai.android.files.provider.common.DelegateNonForceableSeekableByteChannel
import me.zhanghai.android.files.provider.common.ForceableChannel
import me.zhanghai.android.files.provider.common.PosixFileMode
import me.zhanghai.android.files.provider.common.PosixFileType
import me.zhanghai.android.files.provider.common.exists
import me.zhanghai.android.files.provider.common.newByteChannel
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.root.isRunningAsRoot
import me.zhanghai.android.files.provider.root.rootContext
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.valueCompat
import java.io.Closeable
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset

object ArchiveReader {
    @Throws(IOException::class)
    fun readEntries(
        file: Path,
        passwords: List<String>,
        rootPath: Path
    ): Pair<Map<Path, ReadArchive.Entry>, Map<Path, List<Path>>> {
        val entries = mutableMapOf<Path, ReadArchive.Entry>()
        val rawEntries = readEntries(file, passwords)
        for (entry in rawEntries) {
            var path = rootPath.resolve(entry.name)
            // Normalize an absolute path to prevent path traversal attack.
            if (!path.isAbsolute) {
                // TODO: Will this actually happen?
                throw AssertionError("Path must be absolute: $path")
            }
            if (path.nameCount > 0) {
                path = path.normalize()
                if (path.nameCount == 0) {
                    // Don't allow a path to become the root path only after normalization.
                    continue
                }
            } else {
                if (!entry.isDirectory) {
                    // Ignore a root path that's not a directory
                    continue
                }
            }
            entries.getOrPut(path) { entry }
        }
        entries.getOrPut(rootPath) { createDirectoryEntry("") }
        val tree = mutableMapOf<Path, MutableList<Path>>()
        tree[rootPath] = mutableListOf()
        val paths = entries.keys.toList()
        for (path in paths) {
            var path = path
            while (true) {
                val parentPath = path.parent ?: break
                val entry = entries[path]!!
                if (entry.isDirectory) {
                    tree.getOrPut(path) { mutableListOf() }
                }
                tree.getOrPut(parentPath) { mutableListOf() }.add(path)
                if (entries.containsKey(parentPath)) {
                    break
                }
                entries[parentPath] = createDirectoryEntry(parentPath.toString())
                path = parentPath
            }
        }
        return entries to tree
    }

    private fun createDirectoryEntry(name: String): ReadArchive.Entry {
        require(!name.endsWith("/")) { "name $name should not end with a slash" }
        return ReadArchive.Entry(
            name, false, null, null, null, PosixFileType.DIRECTORY, 0, null, null,
            PosixFileMode.DIRECTORY_DEFAULT, null
        )
    }

    @Throws(IOException::class)
    private fun readEntries(file: Path, passwords: List<String>): List<ReadArchive.Entry> {
        val charset = archiveFileNameCharset
        val (archive, closeable) = openArchive(file, passwords)
        return closeable.use {
            buildList {
                while (true) {
                    this += archive.readEntry(charset) ?: break
                }
            }
        }
    }

    @Throws(IOException::class)
    fun newInputStream(file: Path, passwords: List<String>, entry: ReadArchive.Entry): InputStream? {
        val charset = archiveFileNameCharset
        val (archive, closeable) = openArchive(file, passwords)
        var successful = false
        return try {
            while (true) {
                val currentEntry = archive.readEntry(charset) ?: break
                if (currentEntry.name != entry.name) {
                    continue
                }
                successful = true
                break
            }
            if (successful) {
                CloseableInputStream(archive.newDataInputStream(), closeable)
            } else {
                null
            }
        } finally {
            if (!successful) {
                closeable.close()
            }
        }
    }

    @Throws(IOException::class)
    private fun openArchive(
        file: Path,
        passwords: List<String>
    ): Pair<ReadArchive, ArchiveCloseable> {
        val volumes = findVolumes(file)
        val channel = try {
            CacheSizeSeekableByteChannel(openVolumeAwareChannel(file, volumes))
        } catch (e: Exception) {
            if (volumes.size > 1) {
                // Falling back to reading a single volume would only produce a misleading
                // "corrupted archive" error.
                throw e as? IOException ?: IOException(e)
            }
            e.printStackTrace()
            null
        }
        if (channel != null) {
            var successful = false
            try {
                val archive = ReadArchive(channel, passwords)
                successful = true
                return archive to ArchiveCloseable(archive, channel)
            } finally {
                if (!successful) {
                    channel.close()
                }
            }
        }
        val inputStream = file.newInputStream()
        var successful = false
        try {
            val archive = ReadArchive(inputStream, passwords)
            successful = true
            return archive to ArchiveCloseable(archive, inputStream)
        } finally {
            if (!successful) {
                inputStream.close()
            }
        }
    }

    private val volumeSuffixRegex = Regex("""^(.*)\.(\d{3,})$""")

    /**
     * If [file] is one volume of a split archive, returns every sibling volume in order
     * (including [file] itself); otherwise returns just `listOf(file)`.
     */
    private fun findVolumes(file: Path): List<Path> {
        val fileName = file.fileName?.toString().orEmpty()
        val match = volumeSuffixRegex.matchEntire(fileName) ?: return listOf(file)
        val baseName = match.groupValues[1]
        val selectedNumber = match.groupValues[2].toLongOrNull() ?: return listOf(file)
        val parent = file.parent ?: return listOf(file)
        // Without a ".001" this is not a split archive (e.g. "report.2020").
        if (!parent.resolve("$baseName.001").exists()) {
            return listOf(file)
        }
        val volumes = mutableListOf<Path>()
        var index = 1
        while (true) {
            val suffix = index.toString().padStart(3, '0')
            val volumePath = parent.resolve("$baseName.$suffix")
            if (!volumePath.exists()) {
                break
            }
            volumes.add(volumePath)
            index++
        }
        if (selectedNumber > volumes.size) {
            val missingSuffix = (volumes.size + 1).toString().padStart(3, '0')
            throw FileNotFoundException("Missing volume: $baseName.$missingSuffix")
        }
        return volumes
    }

    /**
     * How many volumes make up the split archive [file] belongs to (1 when [file] isn't part
     * of a split archive). Used to show "共 N 卷" while extracting.
     */
    fun volumeCount(file: Path): Int = findVolumes(file).size

    /**
     * If [file] is one volume of a split archive (named "<name>.001", "<name>.002", ... by
     * WriteArchive/VolumeWriter, the same raw byte-split convention 7-Zip's `-v<size>` uses),
     * open a channel that transparently concatenates every sibling volume in order. Otherwise
     * just open [file] itself.
     */
    @Throws(IOException::class)
    private fun openVolumeAwareChannel(file: Path, volumes: List<Path>): SeekableByteChannel {
        return if (volumes.size <= 1) {
            file.newByteChannel()
        } else {
            MultiVolumeSeekableByteChannel(volumes)
        }
    }

    /**
     * A read-only [SeekableByteChannel] presenting several split-archive volume files as one
     * continuous logical stream, the same way 7-Zip transparently re-joins "name.7z.001",
     * "name.7z.002", ... when extracting.
     */
    private class MultiVolumeSeekableByteChannel(
        private val volumes: List<Path>
    ) : SeekableByteChannel {
        // Cumulative size at the start of each volume, plus a final total-size sentinel.
        private val volumeStartOffsets: LongArray
        private val totalSize: Long
        private var currentIndex = -1
        private var currentChannel: SeekableByteChannel? = null
        private var currentPosition = 0L
        // Logical position that [currentChannel] is currently at, or -1 if unknown.
        private var currentChannelPosition = -1L
        private var open = true

        init {
            val offsets = LongArray(volumes.size + 1)
            for (i in volumes.indices) {
                offsets[i + 1] = offsets[i] + volumes[i].newByteChannel().use { it.size() }
            }
            volumeStartOffsets = offsets
            totalSize = offsets.last()
        }

        private fun volumeIndexForPosition(position: Long): Int {
            // First volume whose end offset is beyond position; this also skips empty volumes.
            var low = 0
            var high = volumes.size - 1
            while (low < high) {
                val mid = (low + high) ushr 1
                if (volumeStartOffsets[mid + 1] > position) {
                    high = mid
                } else {
                    low = mid + 1
                }
            }
            return low
        }

        @Throws(IOException::class)
        private fun ensureChannelFor(position: Long): SeekableByteChannel {
            val index = volumeIndexForPosition(position)
            if (index != currentIndex || currentChannel == null) {
                val oldChannel = currentChannel
                currentChannel = null
                currentIndex = -1
                currentChannelPosition = -1L
                oldChannel?.close()
                currentChannel = volumes[index].newByteChannel()
                currentIndex = index
            }
            val channel = currentChannel!!
            if (currentChannelPosition != position) {
                channel.position(position - volumeStartOffsets[index])
                currentChannelPosition = position
            }
            return channel
        }

        @Throws(IOException::class)
        override fun read(dst: ByteBuffer): Int {
            if (!open) {
                throw IOException("Channel is closed")
            }
            if (currentPosition >= totalSize) {
                return -1
            }
            val channel = ensureChannelFor(currentPosition)
            val volumeEnd = volumeStartOffsets[currentIndex + 1]
            val remainingInVolume = volumeEnd - currentPosition
            val oldLimit = dst.limit()
            if (dst.remaining().toLong() > remainingInVolume) {
                dst.limit(dst.position() + remainingInVolume.toInt())
            }
            val read = try {
                channel.read(dst)
            } finally {
                dst.limit(oldLimit)
            }
            if (read > 0) {
                currentPosition += read
                currentChannelPosition += read
            }
            return read
        }

        override fun write(src: ByteBuffer): Int =
            throw UnsupportedOperationException("Split archive volumes are read-only")

        @Throws(IOException::class)
        override fun position(): Long = currentPosition

        @Throws(IOException::class)
        override fun position(newPosition: Long): SeekableByteChannel = apply {
            require(newPosition >= 0) { "newPosition $newPosition is negative" }
            currentPosition = newPosition
        }

        @Throws(IOException::class)
        override fun size(): Long = totalSize

        override fun truncate(size: Long): SeekableByteChannel =
            throw UnsupportedOperationException("Split archive volumes are read-only")

        override fun isOpen(): Boolean = open

        @Throws(IOException::class)
        override fun close() {
            open = false
            currentChannel?.close()
            currentChannel = null
        }
    }

    // size() may be called repeatedly for ZIP and 7Z, so make it cached to improve performance.
    private fun CacheSizeSeekableByteChannel(channel: SeekableByteChannel): SeekableByteChannel =
        if (channel is ForceableChannel) {
            CacheSizeForceableSeekableByteChannel(channel)
        } else {
            CacheSizeNonForceableSeekableByteChannel(channel)
        }

    private class CacheSizeNonForceableSeekableByteChannel(
        channel: SeekableByteChannel
    ) : DelegateNonForceableSeekableByteChannel(channel) {
        private val size: Long by lazy { super.size() }

        override fun size(): Long = size
    }

    private class CacheSizeForceableSeekableByteChannel(
        channel: SeekableByteChannel
    ) : DelegateForceableSeekableByteChannel(channel) {
        private val size: Long by lazy { super.size() }

        override fun size(): Long = size
    }

    private val archiveFileNameCharset: Charset
        get() =
            if (isRunningAsRoot) {
                try {
                    val sharedPreferences =
                        PreferenceManager.getDefaultSharedPreferences(rootContext)
                    val key = rootContext.getString(R.string.pref_key_archive_file_name_encoding)
                    val defaultValue = rootContext.getString(
                        R.string.pref_default_value_archive_file_name_encoding
                    )
                    Charset.forName(sharedPreferences.getString(key, defaultValue)!!)
                } catch (e: Exception) {
                    e.printStackTrace()
                    StandardCharsets.UTF_8
                }
            } else {
                Charset.forName(Settings.ARCHIVE_FILE_NAME_ENCODING.valueCompat)
            }

    private class ArchiveCloseable(
        private val archive: ReadArchive,
        private val closeable: Closeable
    ) : Closeable {
        override fun close() {
            @Suppress("ConvertTryFinallyToUseCall")
            try {
                archive.close()
            } finally {
                closeable.close()
            }
        }
    }

    private class CloseableInputStream(
        inputStream: InputStream,
        private val closeable: Closeable
    ) : DelegateInputStream(inputStream) {
        @Throws(IOException::class)
        override fun close() {
            super.close()

            closeable.close()
        }
    }
}
