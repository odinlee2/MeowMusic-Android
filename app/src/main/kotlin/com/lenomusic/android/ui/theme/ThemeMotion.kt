package com.lenomusic.android.ui.theme

import android.animation.ValueAnimator
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.*

/** Decorative motion only runs in the foreground window and respects battery saver. */
@Composable
internal fun motionAllowed(): Boolean {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        val power = context.getSystemService(PowerManager::class.java)
        fun refresh() {
            enabled = power?.isPowerSaveMode != true && ValueAnimator.areAnimatorsEnabled()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
        onPauseOrDispose {
            context.unregisterReceiver(receiver)
            enabled = false
        }
    }
    return enabled && LocalWindowInfo.current.isWindowFocused
}
