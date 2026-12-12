package me.zhanghai.android.files.util

import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Temporary file logger: appends to /storage/emulated/0/质感文件/debug.log. */
object DebugLog {
    private val format = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)

    @Synchronized
    fun log(message: String, throwable: Throwable? = null) {
        try {
            val file = File(Environment.getExternalStorageDirectory(), "质感文件/debug.log")
            file.parentFile?.mkdirs()
            file.appendText(
                format.format(Date()) + " [" + Thread.currentThread().name + "] " + message +
                    (throwable?.let { "\n" + android.util.Log.getStackTraceString(it) } ?: "") +
                    "\n"
            )
        } catch (ignored: Throwable) {
        }
    }
}
