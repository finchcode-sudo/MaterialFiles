/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.fragment.app.commit
import me.zhanghai.android.files.app.AppActivity
import me.zhanghai.android.files.util.createIntent

class ArchiveProgressDialogActivity : AppActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Calls ensureSubDecor().
        findViewById<View>(android.R.id.content)
        val jobId = intent.getIntExtra(EXTRA_JOB_ID, 0)
        if (ArchiveProgressRegistry.get(jobId) == null) {
            // The job has already finished.
            finish()
            return
        }
        if (savedInstanceState == null) {
            supportFragmentManager.commit {
                add(
                    ArchiveProgressDialogFragment.newInstance(jobId),
                    ArchiveProgressDialogFragment::class.java.name
                )
            }
        }
    }

    companion object {
        private const val EXTRA_JOB_ID = "jobId"

        fun createIntent(jobId: Int): Intent =
            ArchiveProgressDialogActivity::class.createIntent().putExtra(EXTRA_JOB_ID, jobId)
    }
}
