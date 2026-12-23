/*
 * Copyright (c) 2024 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.ui

import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener

class DrawerLayoutOnBackPressedCallback(
    private val drawerLayout: DrawerLayout,
    private val dispatcher: OnBackPressedDispatcher,
    private val gravity: Int = GravityCompat.START
) : OnBackPressedCallback(drawerLayout.isDrawerVisibleAndUnlocked(gravity)) {
    init {
        drawerLayout.addDrawerListener(
            object : SimpleDrawerListener() {
                override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                    update()
                }

                override fun onDrawerOpened(drawerView: View) {
                    update()
                }

                override fun onDrawerClosed(drawerView: View) {
                    update()
                    // Makes DrawerLayout re-evaluate its own system back callback as well.
                    drawerLayout.post {
                        if (drawerLayout.getDrawerLockMode(gravity) ==
                            DrawerLayout.LOCK_MODE_UNLOCKED) {
                            drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, gravity)
                        }
                    }
                }

                override fun onDrawerStateChanged(newState: Int) {
                    update()
                }
            }
        )
    }

    private fun update() {
        isEnabled = drawerLayout.isDrawerVisibleAndUnlocked(gravity)
    }

    override fun handleOnBackPressed() {
        if (drawerLayout.isDrawerVisibleAndUnlocked(gravity)) {
            drawerLayout.closeDrawer(gravity)
        } else {
            // The drawer is already closed, so pass the back press on.
            isEnabled = false
            dispatcher.onBackPressed()
        }
    }
}

private fun DrawerLayout.isDrawerVisibleAndUnlocked(gravity: Int): Boolean =
    isDrawerVisible(gravity) && getDrawerLockMode(gravity) == DrawerLayout.LOCK_MODE_UNLOCKED
