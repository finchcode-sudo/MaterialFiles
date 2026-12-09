/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.ConcurrentHashMap

data class ArchiveProgress(
    val fileName: String,
    val percent: Int,
    val finished: Boolean = false
)

/** Shares the progress of a running [ArchiveFileJob] with its progress dialog. */
object ArchiveProgressRegistry {
    private val flows = ConcurrentHashMap<Int, MutableStateFlow<ArchiveProgress>>()

    fun create(jobId: Int): MutableStateFlow<ArchiveProgress> =
        MutableStateFlow(ArchiveProgress("", 0)).also { flows[jobId] = it }

    fun get(jobId: Int): MutableStateFlow<ArchiveProgress>? = flows[jobId]

    fun remove(jobId: Int) {
        flows.remove(jobId)
    }
}
