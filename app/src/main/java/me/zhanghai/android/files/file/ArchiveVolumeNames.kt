/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 */

package me.zhanghai.android.files.file

// Matches the numbered volumes of a split archive, such as "name.7z.001" or "name.zip.002".
private val archiveVolumeRegex = Regex("""^(.+\.[^./]+)\.(\d{3,})$""")

/**
 * Returns the name without the volume number if this is the name of a numbered volume of a
 * split archive (e.g. "name.7z" for "name.7z.001"), or `null` otherwise.
 */
fun String.archiveVolumeInnerName(): String? =
    archiveVolumeRegex.matchEntire(this)?.groupValues?.get(1)
