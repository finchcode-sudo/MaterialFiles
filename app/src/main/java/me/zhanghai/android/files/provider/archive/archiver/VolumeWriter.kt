/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 *
 * 分卷写入器：把 libarchive 输出的单条压缩字节流按 volumeSize 切片，
 * 依次写入 archiveFile 衍生出的多卷文件（.001/.002/...）。
 */
package me.zhanghai.android.files.provider.archive.archiver

import java.io.IOException
import java.io.Closeable
import java.nio.ByteBuffer
import java8.nio.channels.SeekableByteChannel
import java8.nio.file.Path

/**
 * 打开/关闭单个卷回调。index 从 0 开始（0 == .001）。
 */
fun interface VolumeChannelProvider {
    @Throws(IOException::class)
    fun openVolume(index: Int): SeekableByteChannel
}

/**
 * 按固定大小切分写入。volumeSize <= 0 表示不分卷（单文件直写）。
 *
 * 线程约束：仅由 libarchive 的 write 回调在压缩线程内单线程调用。
 */
class VolumeWriter(
    private val provider: VolumeChannelProvider,
    private val volumeSize: Long
) : Closeable {

    private var currentChannel: SeekableByteChannel? = null
    private var currentIndex = -1
    private var bytesInCurrent = 0L
    private var totalWritten = 0L
    private var closed = false

    /** 已产出（含正在写的）卷数量，用于失败清理。 */
    val volumeCount: Int
        get() = currentIndex + 1

    @Throws(IOException::class)
    fun write(buffer: ByteBuffer) {
        if (closed) {
            // close() 之后 libarchive 可能仍回调 flush，直接丢弃，避免重开已存在的卷
            return
        }
        if (volumeSize <= 0L) {
            // 不分卷：直接写当前（唯一）通道
            val channel = ensureOpen()
            while (buffer.hasRemaining()) {
                channel.write(buffer)
            }
            totalWritten += buffer.limit().toLong()
            return
        }
        while (buffer.hasRemaining()) {
            val channel = ensureOpen()
            val remainingInVolume = volumeSize - bytesInCurrent
            if (remainingInVolume <= 0L) {
                closeCurrent()
                continue
            }
            val writable = minOf(remainingInVolume, buffer.remaining().toLong()).toInt()
            val dup = buffer.duplicate()
            dup.limit(buffer.position() + writable)
            while (dup.hasRemaining()) {
                channel.write(dup)
            }
            buffer.position(buffer.position() + writable)
            bytesInCurrent += writable
            totalWritten += writable
            if (bytesInCurrent >= volumeSize) {
                closeCurrent()
            }
        }
    }

    @Throws(IOException::class)
    private fun ensureOpen(): SeekableByteChannel {
        var channel = currentChannel
        if (channel == null) {
            currentIndex++
            channel = provider.openVolume(currentIndex)
            currentChannel = channel
            bytesInCurrent = 0L
        }
        return channel
    }

    @Throws(IOException::class)
    private fun closeCurrent() {
        val channel = currentChannel ?: return
        currentChannel = null
        channel.close()
    }

    @Throws(IOException::class)
    override fun close() {
        closed = true
        closeCurrent()
    }
}
