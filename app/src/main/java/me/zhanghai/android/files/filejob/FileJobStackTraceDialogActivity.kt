package me.zhanghai.android.files.filejob

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.util.copyText

class FileJobStackTraceDialogActivity : AppActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val stackTrace = intent.getStringExtra(EXTRA_STACK_TRACE).orEmpty()
        MaterialAlertDialogBuilder(this)
            .setMessage(stackTrace)
            .setPositiveButton(android.R.string.copy) { _, _ ->
                (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .copyText(stackTrace, this)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { finish() }
            .show()
    }

    companion object {
        private const val EXTRA_STACK_TRACE = "stack_trace"

        // Keeps the intent well below the binder transaction limit.
        private const val MAX_LENGTH = 20000

        fun createIntent(context: Context, throwable: Throwable): Intent =
            Intent(context, FileJobStackTraceDialogActivity::class.java)
                .putExtra(EXTRA_STACK_TRACE, throwable.stackTraceToString().take(MAX_LENGTH))
    }
}
