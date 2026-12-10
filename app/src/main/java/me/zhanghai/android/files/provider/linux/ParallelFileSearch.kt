/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 */

package me.zhanghai.android.files.provider.linux

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java8.nio.file.Path
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * File name search for local storage that walks the directory tree with a pool of threads instead
 * of one, and uses plain directory listings plus one lstat() per entry instead of the heavier
 * NIO attribute reads.
 */
object ParallelFileSearch {
    private const val THREAD_COUNT = 8

    @Throws(IOException::class)
    fun search(
        directory: Path,
        query: String,
        intervalMillis: Long,
        listener: (List<Path>) -> Unit
    ) {
        val fileSystem = directory.fileSystem
        val matches = ConcurrentLinkedQueue<String>()
        val pending = AtomicInteger(0)
        val done = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val pool = ThreadPoolExecutor(
            THREAD_COUNT, THREAD_COUNT, 0L, TimeUnit.MILLISECONDS, LinkedBlockingQueue()
        )

        fun finishTask() {
            if (pending.decrementAndGet() == 0) {
                done.countDown()
            }
        }

        fun flush() {
            val paths = ArrayList<Path>()
            while (true) {
                val path = matches.poll() ?: break
                paths.add(fileSystem.getPath(path))
            }
            if (paths.isNotEmpty()) {
                listener(paths)
            }
        }

        lateinit var submit: (String) -> Unit
        fun scan(directoryPath: String) {
            if (cancelled.get()) {
                return
            }
            // Null when we have no permission to list it; just skip.
            val names = File(directoryPath).list() ?: return
            for (name in names) {
                if (cancelled.get()) {
                    return
                }
                val childPath = if (directoryPath.endsWith("/")) {
                    directoryPath + name
                } else {
                    "$directoryPath/$name"
                }
                if (name.contains(query, true)) {
                    matches.add(childPath)
                }
                // lstat() so symbolic links to directories are not followed (no loops).
                val isDirectory = try {
                    OsConstants.S_ISDIR(Os.lstat(childPath).st_mode)
                } catch (e: ErrnoException) {
                    false
                }
                if (isDirectory) {
                    submit(childPath)
                }
            }
        }
        submit = { directoryPath ->
            pending.incrementAndGet()
            try {
                pool.execute {
                    try {
                        scan(directoryPath)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        finishTask()
                    }
                }
            } catch (e: RejectedExecutionException) {
                finishTask()
            }
        }

        try {
            submit(directory.toString())
            val pollMillis = minOf(intervalMillis, 200L)
            while (!done.await(pollMillis, TimeUnit.MILLISECONDS)) {
                flush()
            }
            flush()
        } catch (e: InterruptedException) {
            throw InterruptedIOException()
        } finally {
            cancelled.set(true)
            pool.shutdownNow()
        }
    }
}
