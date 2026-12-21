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
import me.zhanghai.android.files.app.clipboardManager
import me.zhanghai.android.files.app.packageManager
import me.zhanghai.android.files.util.copyText
import me.zhanghai.android.files.util.startActivitySafe

object Terminal {
    private const val TERMUX_PACKAGE = "com.termux"

    fun open(path: String, context: Context) {
        if (isTermuxInstalled()) {
            openInTermux(path, context)
        } else {
            openInTerminalEmulator(path, context)
        }
    }

    private fun isTermuxInstalled(): Boolean =
        try {
            packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    // Termux's RUN_COMMAND needs a permission that some systems never show, so instead copy a
    // ready "cd" command to the clipboard (this also shows a "copied" toast) and open Termux.
    private fun openInTermux(path: String, context: Context) {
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
