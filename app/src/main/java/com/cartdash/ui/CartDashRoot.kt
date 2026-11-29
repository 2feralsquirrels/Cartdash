package com.cartdash.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cartdash.AppContainer
import com.cartdash.settings.ThemeMode
import com.cartdash.ui.dashboard.DashboardScreen
import com.cartdash.ui.settings.SettingsScreen
import com.cartdash.ui.theme.CartDashTheme
import com.cartdash.ui.theme.Dash
import kotlinx.coroutines.delay
import java.util.Calendar

@Composable
fun CartDashRoot(container: AppContainer) {
    val settings by container.store.settings.collectAsStateWithLifecycle()

    // Auto theme re-evaluates once a minute.
    var hour by remember { mutableStateOf(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) }
    LaunchedEffect(Unit) {
        while (true) {
            hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            delay(60_000)
        }
    }
    val night = when (settings.themeMode) {
        ThemeMode.NIGHT -> true
        ThemeMode.DAY -> false
        ThemeMode.AUTO -> hour < 7 || hour >= 19
    }

    CartDashTheme(night = night, animations = settings.animations) {
        var showSettings by rememberSaveable { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        LaunchedEffect(Unit) {
            container.lighting.messages.collect { snackbar.showSnackbar(it) }
        }

        // In kiosk mode Back never leaves the dashboard; from Settings it returns to the dashboard.
        BackHandler(enabled = showSettings || settings.kioskMode) { showSettings = false }

        Box(Modifier.fillMaxSize().background(Dash.colors.background)) {
            AnimatedContent(
                targetState = showSettings,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "screen",
            ) { inSettings ->
                if (inSettings) SettingsScreen(container, onClose = { showSettings = false })
                else DashboardScreen(container, onOpenSettings = { showSettings = true })
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp))
        }
    }
}
