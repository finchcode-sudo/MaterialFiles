/*
 * Copyright (c) 2020 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.file

import android.content.Context
import me.zhanghai.android.files.R
import me.zhanghai.android.files.util.getQuantityString

@JvmInline
value class FileSize(val value: Long) {

    /* @see android.text.format.Formatter#formatBytes(Resources, long, int) */
    val isHumanReadableInBytes: Boolean
        get() = value < 1024

    fun formatInBytes(context: Context): String =
        context.getQuantityString(R.plurals.size_in_bytes_format, value.toInt(), value)

    // Binary (1024) units, matching most file managers.
    fun formatHumanReadable(context: Context): String {
        if (value < 1024) {
            return "$value B"
        }
        val units = arrayOf("KB", "MB", "GB", "TB", "PB")
        var size = value.toDouble()
        var index = -1
        while (size >= 1024 && index < units.size - 1) {
            size /= 1024
            index++
        }
        return String.format(java.util.Locale.getDefault(), "%.2f %s", size, units[index])
    }
}

fun Long.asFileSize(): FileSize = FileSize(this)
