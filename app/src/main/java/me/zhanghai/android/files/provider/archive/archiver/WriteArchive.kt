/*
 * Copyright (c) 2023 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.archive.archiver

import java8.nio.channels.SeekableByteChannel
import java8.nio.charset.StandardCharsets
import java8.nio.file.attribute.FileTime
import me.zhanghai.android.files.provider.common.PosixFileModeBit
import me.zhanghai.android.files.provider.common.PosixFileType
import me.zhanghai.android.files.provider.common.PosixGroup
import me.zhanghai.android.files.provider.common.PosixUser
import me.zhanghai.android.files.provider.common.toInt
import me.zhanghai.android.libarchive.Archive
import me.zhanghai.android.libarchive.ArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer

class WriteArchive @Throws(ArchiveException::class) constructor(
    provider: VolumeChannelProvider,
    format: Int,
    filter: Int,
    password: String?,
    splitSize: Long = 0L,
    // Index into CreateArchiveDialogFragment.compressionOptions:
    // 0 = No Compression, 1 = Fastest, 2 = Fast, 3 = Normal, 4 = Maximum, 5 = Ultra.
    compressionLevel: Int = 2
) : Closeable {
    private val archive = Archive.writeNew()
    private val volumeWriter = VolumeWriter(provider, splitSize)

    init {
        var successful = false
        try {
            Archive.writeSetBytesPerBlock(archive, DEFAULT_BUFFER_SIZE)
            Archive.writeSetBytesInLastBlock(archive, 1)
            Archive.writeSetFormat(archive, format)
            Archive.writeAddFilter(archive, filter)
            applyCompressionLevel(format, filter, compressionLevel)
            if (password != null) {
                require(format == Archive.FORMAT_ZIP)
                Archive.writeSetPassphrase(archive, password.toByteArray())
                // Nautilus uses AES-256 encryption as well, as it uses gnome-autoar where
                // autoar_compressor_step_initialize_object() sets encryption to aes256.
                Archive.writeSetFormatOption(
                    archive, null, "encryption".toByteArray(), "aes256".toByteArray()
                )
            }
            Archive.writeOpen(
                archive, volumeWriter, null,
                { _, writer, buffer -> writer.write(buffer) },
                null
            )
            successful = true
        } finally {
            if (!successful) {
                close()
            }
        }
    }

    @Throws(ArchiveException::class)
    fun writeEntry(entry: Entry) {
        Archive.writeHeader(archive, entry.entry)
    }

    /**
     * Maps the UI compression level to a libarchive filter/format option. Not every libarchive
     * build necessarily recognizes every option string below, so failures here are logged and
     * ignored rather than aborting the whole archive job.
     */
    private fun applyCompressionLevel(format: Int, filter: Int, uiLevel: Int) {
        val level = uiLevel.coerceIn(0, 5)
        try {
            if (filter != Archive.FILTER_NONE) {
                // TAR wrapped in gzip/bzip2/xz/zstd: the level belongs to the filter, not
                // to the (uncompressed) tar format itself.
                Archive.writeSetFilterOption(
                    archive, null, "compression-level".toByteArray(),
                    compressionLevelFor(level, filter).toString().toByteArray()
                )
                return
            }
            when (format) {
                Archive.FORMAT_ZIP ->
                    if (level == 0) {
                        Archive.writeSetFormatOption(
                            archive, null, "compression".toByteArray(), "store".toByteArray()
                        )
                    } else {
                        Archive.writeSetFormatOption(
                            archive, null, "compression-level".toByteArray(),
                            compressionLevelFor(level, filter).toString().toByteArray()
                        )
                    }
                Archive.FORMAT_7ZIP ->
                    if (level == 0) {
                        Archive.writeSetFormatOption(
                            archive, null, "compression".toByteArray(), "copy".toByteArray()
                        )
                    } else {
                        Archive.writeSetFormatOption(
                            archive, null, "compression-level".toByteArray(),
                            compressionLevelFor(level, filter).toString().toByteArray()
                        )
                    }
                // Plain TAR with no filter has nothing to compress.
            }
        } catch (e: ArchiveException) {
            e.printStackTrace()
        }
    }

    private fun compressionLevelFor(uiLevel: Int, filter: Int): Int {
        // zstd supports a much wider range than the other filters/formats (0-22), so give
        // "Ultra" more headroom there instead of capping it at 9 like everything else.
        val steps = if (filter == Archive.FILTER_ZSTD) {
            intArrayOf(0, 1, 3, 6, 9, 19)
        } else {
            intArrayOf(0, 1, 3, 6, 9, 9)
        }
        return steps[uiLevel]
    }

    @Throws(ArchiveException::class)
    fun newDataOutputStream(): OutputStream = DataOutputStream()

    @Throws(ArchiveException::class)
    override fun close() {
        // 必须先 writeFree：libarchive 会在此阶段 flush 尾部数据并写入中央目录，
        // 期间仍会回调 WriteCallback，因此输出通道此刻不能关。
        try {
            Archive.writeFree(archive)
        } finally {
            try {
                volumeWriter.close()
            } catch (e: IOException) {
                // 忽略关闭阶段的 IO 异常
            }
        }
    }

    inner class Entry(
        name: String,
        lastModifiedTime: FileTime?,
        lastAccessTime: FileTime?,
        creationTime: FileTime?,
        type: PosixFileType,
        size: Long,
        owner: PosixUser?,
        group: PosixGroup?,
        mode: Set<PosixFileModeBit>,
        symbolicLinkTarget: String?
    ) : Closeable {
        internal val entry = ArchiveEntry.new2(archive)

        init {
            Archive.setCharset(archive, StandardCharsets.UTF_8.name().toByteArray())
            ArchiveEntry.setPathname(entry, name.toByteArray())
            if (lastModifiedTime != null) {
                val lastModifiedTimeInstant = lastModifiedTime.toInstant()
                ArchiveEntry.setMtime(
                    entry, lastModifiedTimeInstant.epochSecond,
                    lastModifiedTimeInstant.nano.toLong()
                )
            }
            if (lastAccessTime != null) {
                val lastAccessTimeInstant = lastAccessTime.toInstant()
                ArchiveEntry.setAtime(
                    entry, lastAccessTimeInstant.epochSecond, lastAccessTimeInstant.nano.toLong()
                )
            }
            if (creationTime != null) {
                val creationTimeInstant = creationTime.toInstant()
                ArchiveEntry.setBirthtime(
                    entry, creationTimeInstant.epochSecond, creationTimeInstant.nano.toLong()
                )
            }
            ArchiveEntry.setFiletype(entry, type.mode)
            ArchiveEntry.setSize(entry, size)
            if (owner != null) {
                ArchiveEntry.setUid(entry, owner.id.toLong())
                val ownerName = owner.name
                if (ownerName != null) {
                    ArchiveEntry.setUname(entry, ownerName.toByteArray())
                }
            }
            if (group != null) {
                ArchiveEntry.setGid(entry, group.id.toLong())
                val groupName = group.name
                if (groupName != null) {
                    ArchiveEntry.setGname(entry, groupName.toByteArray())
                }
            }
            ArchiveEntry.setPerm(entry, mode.toInt())
            if (symbolicLinkTarget != null) {
                ArchiveEntry.setSymlink(entry, symbolicLinkTarget.toByteArray())
            }
        }

        override fun close() {
            ArchiveEntry.free(entry)
        }
    }

    private inner class DataOutputStream : OutputStream() {
        private val oneByteBuffer = ByteBuffer.allocateDirect(1)

        @Throws(IOException::class)
        override fun write(b: Int) {
            oneByteBuffer.clear()
            oneByteBuffer.put(b.toByte())
            Archive.writeData(archive, oneByteBuffer)
        }

        @Throws(IOException::class)
        override fun write(b: ByteArray, off: Int, len: Int) {
            val buffer = ByteBuffer.wrap(b, off, len)
            while (buffer.hasRemaining()) {
                Archive.writeData(archive, buffer)
            }
        }
    }
}
