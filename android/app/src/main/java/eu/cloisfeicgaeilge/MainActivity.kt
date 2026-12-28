package eu.cloisfeicgaeilge

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import eu.cloisfeicgaeilge.ui.MainScreen
import eu.cloisfeicgaeilge.ui.ProvideAppLanguage
import eu.cloisfeicgaeilge.ui.RadioViewModel
import eu.cloisfeicgaeilge.ui.theme.AppThemeMode
import eu.cloisfeicgaeilge.ui.theme.CloisFeicGaeilgeTheme

class MainActivity : ComponentActivity() {
    private lateinit var radioViewModel: RadioViewModel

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
            CloisFeicGaeilgeTheme(themeMode = state.themeMode) {
                ProvideAppLanguage(language = state.appLanguage) {
                    MainScreen(viewModel = radioViewModel)
                }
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
