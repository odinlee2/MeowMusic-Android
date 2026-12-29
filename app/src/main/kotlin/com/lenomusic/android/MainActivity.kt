package com.lenomusic.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lenomusic.android.ui.screens.LenoMusicRoot
import com.lenomusic.android.ui.state.AppViewModel
import com.lenomusic.android.ui.theme.LenoMusicTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LenoMusicTheme {
                val vm: AppViewModel = viewModel()
                LenoMusicRoot(viewModel = vm)
            }
        }
    }
}
