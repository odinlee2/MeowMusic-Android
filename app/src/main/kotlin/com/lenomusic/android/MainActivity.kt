package com.lenomusic.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lenomusic.android.ui.screens.LenoMusicRoot
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.android.ui.theme.LenoMusicTheme

class MainActivity : ComponentActivity() {
    private val appViewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by appViewModel.settings.collectAsStateWithLifecycle()
            LenoMusicTheme(style = settings.style) {
                LenoMusicRoot(
                    viewModel = appViewModel,
                    settings = settings,
                    onRequestPublicStorageAccess = { openPublicStorageSettings(this) }
                )
            }
        }
    }

    private var returningFromBackground = false

    override fun onStop() {
        returningFromBackground = !isChangingConfigurations
        (application as LenoMusicApp).playbackController.checkpoint()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        appViewModel.onStoragePermissionResume(returningFromBackground)
        returningFromBackground = false
    }

    companion object {
        fun openPublicStorageSettings(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val appSpecific = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val opened = runCatching { context.startActivity(appSpecific); true }.getOrDefault(false)
                if (!opened) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            } else {
                runCatching {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }
}
