package me.zhanghai.android.files.file

import java8.nio.file.Path
import me.zhanghai.android.files.provider.common.newInputStream
import me.zhanghai.android.files.provider.common.readFully
import java.io.IOException

private const val SNIFF_SIZE = 8192

/** Whether the start of this file looks like text, for files whose name doesn't tell the type. */
fun Path.isPlainTextContent(): Boolean {
    val buffer = ByteArray(SNIFF_SIZE)
    val size = try {
        newInputStream().use { it.readFully(buffer, 0, buffer.size) }
    } catch (e: IOException) {
        e.printStackTrace()
        return false
    }
    // Binary files contain NUL or other control characters, which text doesn't.
    return (0..<size).none {
        val byte = buffer[it].toInt() and 0xFF
        byte < 0x20 && byte != '\t'.code && byte != '\n'.code && byte != '\r'.code
            && byte != 0x0C && byte != 0x1B
    }
}
