/*
 * Copyright (c) 2024 Operit
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java8.nio.file.Path
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.notificationManager
import me.zhanghai.android.files.filelist.FileListActivity
import me.zhanghai.android.files.util.NotificationChannelTemplate
import me.zhanghai.android.files.util.NotificationTemplate

data class SaveResult(
    val success: Boolean,
    val folder: Path? = null,
    val message: String? = null
)

val saveResultNotificationTemplate =
    NotificationTemplate(
        NotificationChannelTemplate(
            "save_result",
            R.string.notification_channel_save_result_name,
            NotificationManagerCompat.IMPORTANCE_HIGH,
            descriptionRes = R.string.notification_channel_save_result_description,
            showBadge = false
        ),
        colorRes = R.color.color_primary,
        smallIcon = R.drawable.notification_icon,
        autoCancel = true,
        onlyAlertOnce = true,
        category = NotificationCompat.CATEGORY_STATUS,
        priority = NotificationCompat.PRIORITY_HIGH
    )

private const val SAVE_RESULT_TIMEOUT_MILLIS = 6000L

/**
 * Posts a one-line "Saved    View" notification. Returns false if notifications are not allowed,
 * so that the caller can fall back to a toast.
 */
@SuppressLint("MissingPermission")
internal fun postSaveSuccessNotification(
    context: Context,
    jobId: Int,
    folder: Path
): Boolean {
    if (!notificationManager.areNotificationsEnabled()) {
        return false
    }
    val intent = FileListActivity.createViewIntent(folder).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val pendingIntent = PendingIntent.getActivity(
        context, jobId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val views = RemoteViews(context.packageName, R.layout.save_success_notification).apply {
        setOnClickPendingIntent(R.id.saveSuccessView, pendingIntent)
    }
    val notification = saveResultNotificationTemplate.createBuilder(context)
        .setContentTitle(context.getString(R.string.save_success_title))
        .setContentIntent(pendingIntent)
        .setStyle(NotificationCompat.DecoratedCustomViewStyle())
        .setCustomContentView(views)
        .setCustomBigContentView(views)
        .setCustomHeadsUpContentView(views)
        .setTimeoutAfter(SAVE_RESULT_TIMEOUT_MILLIS)
        .build()
    // The job's own id is used by its progress notification, which is cancelled when it ends.
    notificationManager.notify(jobId.inv(), notification)
    return true
}
