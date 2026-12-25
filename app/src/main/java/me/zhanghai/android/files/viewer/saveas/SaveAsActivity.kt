/*
 * Copyright (c) 2024 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.saveas

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.util.TypedValue
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.snackbar.BaseTransientBottomBar
import com.google.android.material.snackbar.Snackbar
import java8.nio.file.Path
import java8.nio.file.Paths
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.file.MimeType
import me.zhanghai.android.files.file.asMimeTypeOrNull
import me.zhanghai.android.files.filejob.FileJobService
import me.zhanghai.android.files.filejob.SaveFileJob
import me.zhanghai.android.files.filejob.SaveResult
import me.zhanghai.android.files.filelist.FileListActivity
import me.zhanghai.android.files.util.saveAsPath
import me.zhanghai.android.files.util.saveAsPaths
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.startActivitySafe

class SaveAsActivity : AppActivity() {
    private val createFileLauncher =
        registerForActivityResult(FileListActivity.CreateFileContract(), ::onCreateFileResult)

    private val openDirectoryLauncher =
        registerForActivityResult(FileListActivity.OpenDirectoryContract(), ::onDirectoryResult)

    private var saveJob: SaveFileJob? = null

    private var isResultHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val intent = intent
        val initialPath =
            Paths.get(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path
            )
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            if (intent.saveAsPaths.isEmpty()) {
                showToast(R.string.save_as_error)
                finish()
                return
            }
            openDirectoryLauncher.launch(initialPath)
            return
        }
        val mimeType = intent.type?.asMimeTypeOrNull() ?: MimeType.ANY
        val path = intent.saveAsPath
        if (path == null) {
            showToast(R.string.save_as_error)
            finish()
            return
        }
        val title = path.fileName.toString()
        createFileLauncher.launch(Triple(mimeType, title, initialPath))
    }

    private fun onCreateFileResult(result: Path?) {
        if (result == null) {
            finish()
            return
        }
        // Stay alive (translucent) until the job is done, so that we can show "Saved / View"
        // right over whatever app the user came from.
        val job = FileJobService.save(intent.saveAsPath!!, result, this, showsResultInline = true)
        saveJob = job
        lifecycleScope.launch {
            val saveResult = job.resultFlow.filterNotNull().first()
            isResultHandled = true
            onSaveResult(saveResult)
        }
    }

    private fun onDirectoryResult(directory: Path?) {
        if (directory == null) {
            finish()
            return
        }
        // Stay alive until the job is done, because our access to the shared files ends with us.
        val job = FileJobService.copy(intent.saveAsPaths, directory, this)
        lifecycleScope.launch {
            val success = job.successFlow.filterNotNull().first()
            isResultHandled = true
            onSaveResult(SaveResult(success, directory))
        }
    }

    private fun onSaveResult(result: SaveResult) {
        val folder = result.folder
        if (!result.success || folder == null) {
            finish()
            return
        }
        val content = findViewById<View>(android.R.id.content)
        val surface = themeColor(android.R.attr.colorBackground)
        val textColor = if (MaterialColors.isColorLight(surface)) {
            Color.argb(0xDE, 0, 0, 0)
        } else {
            Color.WHITE
        }
        Snackbar.make(content, R.string.save_success_title, Snackbar.LENGTH_LONG)
            .setTextColor(textColor)
            .setActionTextColor(themeColor(android.R.attr.colorAccent))
            .setAction(R.string.save_success_view) {
                startActivitySafe(FileListActivity.createViewIntent(folder))
            }
            .addCallback(object : BaseTransientBottomBar.BaseCallback<Snackbar>() {
                override fun onDismissed(transientBottomBar: Snackbar?, event: Int) {
                    finish()
                }
            })
            .apply {
                view.background = MaterialShapeDrawable(
                    ShapeAppearanceModel.builder()
                        .setAllCornerSizes(RelativeCornerSize(0.5f))
                        .build()
                )
            }
            // The Snackbar theme tints its background, so the tint has to be set too, or it
            // would override the fill color.
            .setBackgroundTint(surface)
            .show()
    }

    private fun themeColor(attr: Int): Int {
        val value = TypedValue()
        theme.resolveAttribute(attr, value, true)
        return value.data
    }

    override fun onDestroy() {
        super.onDestroy()

        if (!isResultHandled) {
            // Leaving before the job is done: let the job report with a notification instead.
            saveJob?.showsResultInline = false
        }
    }
}
