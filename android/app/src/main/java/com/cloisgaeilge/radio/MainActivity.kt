package com.cloisgaeilge.radio

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModelProvider
import com.cloisgaeilge.radio.player.RadioPlaybackBridge
import com.cloisgaeilge.radio.ui.MainScreen
import com.cloisgaeilge.radio.ui.RadioViewModel
import com.cloisgaeilge.radio.ui.theme.AppThemeMode
import com.cloisgaeilge.radio.ui.theme.CloisGaeilgeTheme

class MainActivity : ComponentActivity() {
    private lateinit var radioViewModel: RadioViewModel
    private var hasPromptedNotificationPermission = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            RadioPlaybackBridge.refreshNotificationIfActive()
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (hasPromptedNotificationPermission) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            hasPromptedNotificationPermission = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        radioViewModel = ViewModelProvider(this)[RadioViewModel::class.java]
        setContent {
            val state by radioViewModel.uiState.collectAsState()
            val isDark = when (state.themeMode) {
                AppThemeMode.DARK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
            }
            LaunchedEffect(isDark) {
                val barStyle = if (isDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                enableEdgeToEdge(
                    statusBarStyle = barStyle,
                    navigationBarStyle = barStyle,
                )
            }
            CloisGaeilgeTheme(themeMode = state.themeMode) {
                MainScreen(
                    viewModel = radioViewModel,
                    onPlaybackStarted = ::requestNotificationPermissionIfNeeded,
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        radioViewModel.onAppForegrounded()
    }

    override fun onResume() {
        super.onResume()
        radioViewModel.onAppResumed()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            radioViewModel.onAppBackgrounded(immediate = isFinishing)
        }
    }
}
