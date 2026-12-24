/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class ArchiveProgress(
    val fileName: String,
    val percent: Int,
    val finished: Boolean = false,
    // Only set for a batch: how many of its archives are done.
    val done: Int = 0,
    val total: Int = 0
)

/** Several separate archives created at once, which share a single progress dialog. */
class ArchiveBatch(private val total: Int) {
    // Negative so that it never collides with a job ID.
    val id = nextId.getAndDecrement()
    val jobIds = CopyOnWriteArrayList<Int>()
    private val dialogShown = AtomicBoolean()
    private var done = 0
    private val flow = ArchiveProgressRegistry.createBatch(this).apply {
        value = ArchiveProgress("", 0, total = total)
    }

    /** Returns true only for the first call. */
    fun claimDialog(): Boolean = dialogShown.compareAndSet(false, true)

    @Synchronized
    fun onJobFinished() {
        ++done
        flow.value = flow.value.copy(
            percent = done * 100 / total, done = done, finished = done >= total
        )
        if (done >= total) {
            ArchiveProgressRegistry.remove(id)
        }
    }

    @Synchronized
    fun cancel() {
        flow.value = flow.value.copy(finished = true)
        ArchiveProgressRegistry.remove(id)
    }

    companion object {
        private val nextId = AtomicInteger(-1)
    }
}

/** Shares the progress of a running [ArchiveFileJob] with its progress dialog. */
object ArchiveProgressRegistry {
    private val flows = ConcurrentHashMap<Int, MutableStateFlow<ArchiveProgress>>()

    private val batches = ConcurrentHashMap<Int, ArchiveBatch>()

    fun createBatch(batch: ArchiveBatch): MutableStateFlow<ArchiveProgress> {
        batches[batch.id] = batch
        return create(batch.id)
    }

    fun getBatch(id: Int): ArchiveBatch? = batches[id]

    fun create(jobId: Int): MutableStateFlow<ArchiveProgress> =
        MutableStateFlow(ArchiveProgress("", 0)).also { flows[jobId] = it }

    fun get(jobId: Int): MutableStateFlow<ArchiveProgress>? = flows[jobId]

    fun remove(jobId: Int) {
        flows.remove(jobId)
        batches.remove(jobId)
    }
}
