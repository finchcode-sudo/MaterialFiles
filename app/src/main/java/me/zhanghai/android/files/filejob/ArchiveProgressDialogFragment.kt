/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import me.zhanghai.android.files.R
import me.zhanghai.android.files.util.layoutInflater

class ArchiveProgressDialogFragment : AppCompatDialogFragment() {
    private val jobId: Int
        get() = requireArguments().getInt(ARG_JOB_ID)

    private lateinit var nameText: TextView
    private lateinit var percentText: TextView
    private lateinit var progressIndicator: LinearProgressIndicator

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val context = requireContext()
        val view = context.layoutInflater.inflate(R.layout.archive_progress_dialog, null, false)
        nameText = view.findViewById(R.id.archiveNameText)
        percentText = view.findViewById(R.id.archivePercentText)
        progressIndicator = view.findViewById(R.id.archiveProgressIndicator)
        val keepScreenOnCheck = view.findViewById<CheckBox>(R.id.archiveKeepScreenOnCheck)
        keepScreenOnCheck.setOnCheckedChangeListener { _, isChecked ->
            val window = dialog?.window ?: return@setOnCheckedChangeListener
            if (isChecked) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        val alertDialog = MaterialAlertDialogBuilder(context, theme)
            .setTitle(R.string.file_job_archive_progress_title)
            .setView(view)
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                FileJobService.cancelJob(jobId)
            }
            .setPositiveButton(R.string.file_job_archive_progress_background, null)
            .create()
            .apply { setCanceledOnTouchOutside(false) }
        val progressFlow = ArchiveProgressRegistry.get(jobId)
        if (progressFlow == null) {
            view.post { dismissAllowingStateLoss() }
        } else {
            lifecycleScope.launchWhenStarted {
                progressFlow.collect { onProgressChanged(it) }
            }
        }
        return alertDialog
    }

    private fun onProgressChanged(progress: ArchiveProgress) {
        if (progress.finished) {
            dismissAllowingStateLoss()
            return
        }
        nameText.text = if (progress.total > 0) {
            getString(
                R.string.file_job_archive_progress_batch_format, progress.done, progress.total
            )
        } else {
            progress.fileName
        }
        percentText.text =
            getString(R.string.file_job_archive_progress_percent_format, progress.percent)
        progressIndicator.setProgressCompat(progress.percent, true)
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)

        val activity = activity
        if (activity != null && !activity.isChangingConfigurations) {
            activity.finish()
        }
    }

    companion object {
        private const val ARG_JOB_ID = "jobId"

        fun newInstance(jobId: Int): ArchiveProgressDialogFragment =
            ArchiveProgressDialogFragment().apply {
                arguments = Bundle().apply { putInt(ARG_JOB_ID, jobId) }
            }
    }
}
