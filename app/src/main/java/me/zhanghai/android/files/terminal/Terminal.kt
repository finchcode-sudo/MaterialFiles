/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.terminal

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.app.packageManager
import me.zhanghai.android.files.util.copyText
import me.zhanghai.android.files.util.showToast
import me.zhanghai.android.files.util.startActivitySafe

object Terminal {
    private const val TERMUX_PACKAGE = "com.termux"
    const val TERMUX_PERMISSION = "com.termux.permission.RUN_COMMAND"

    fun open(path: String, context: Context) {
        if (isTermuxInstalled()) {
            openInTermux(path, context)
        } else {
            openInTerminalEmulator(path, context)
        }
    }

    fun isTermuxInstalled(): Boolean =
        try {
            packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    // Needs "allow-external-apps=true" in Termux's termux.properties and the RUN_COMMAND
    // permission granted to this app.
    private fun openInTermux(path: String, context: Context) {
        val intent = Intent("com.termux.RUN_COMMAND")
            .setComponent(ComponentName(TERMUX_PACKAGE, "com.termux.app.RunCommandService"))
            .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-l"))
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", path)
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
            // 0: switch to the new session and open the Termux activity.
            .putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        try {
            context.startForegroundService(intent)
        } catch (e: SecurityException) {
            context.showToast(R.string.terminal_termux_denied)
        } catch (e: IllegalStateException) {
            context.showToast(R.string.activity_not_found)
        }
        // Backup in case Termux ignores RUN_COMMAND (allow-external-apps off): bring Termux up
        // and leave a ready "cd" command on the clipboard, which also gives visible feedback.
        clipboardManager.copyText("cd '" + path.replace("'", "'\\''") + "'", context)
        packageManager.getLaunchIntentForPackage(TERMUX_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { context.startActivitySafe(it) }
    }

    private fun openInTerminalEmulator(path: String, context: Context) {
        val componentName =
            packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("*/*"), 0)
                .firstOrNull { it.activityInfo.name.endsWith(".TermHere") }?.activityInfo
                ?.let { ComponentName(it.packageName, it.name) }
                ?: ComponentName("jackpal.androidterm", "jackpal.androidterm.TermHere")
        val intent = Intent()
            .setComponent(componentName)
            .setAction(Intent.ACTION_SEND)
            .putExtra(Intent.EXTRA_STREAM, Uri.parse(path))
        context.startActivitySafe(intent)
    }
}
