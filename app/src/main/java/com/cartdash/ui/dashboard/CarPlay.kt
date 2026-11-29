package com.cartdash.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.cartdash.core.AppLauncher
import com.cartdash.core.LaunchableApp
import com.cartdash.ui.theme.Dash

/** Top-bar CarPlay button. Opens the configured CarPlay app, or asks which app to use. */
@Composable
fun CarPlayButton(packageName: String, label: String, onChoose: (LaunchableApp) -> Unit) {
    val c = Dash.colors
    val context = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(c.surfaceHigh)
            .border(1.dp, c.outline, RoundedCornerShape(50))
            .clickable {
                if (!(packageName.isNotBlank() && AppLauncher.launch(context, packageName))) picking = true
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.PhoneIphone, null, tint = c.text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Text("CarPlay", color = c.text, style = MaterialTheme.typography.labelLarge)
    }
    if (picking) {
        CarPlayPickerDialog(current = packageName, onDismiss = { picking = false }, onPick = { app ->
            picking = false
            onChoose(app)
            AppLauncher.launch(context, app.packageName)
        })
    }
}

/** Lets the user choose which installed app provides CarPlay (dongle companion app). */
@Composable
fun CarPlayPickerDialog(current: String, onDismiss: () -> Unit, onPick: (LaunchableApp) -> Unit) {
    val c = Dash.colors
    val context = LocalContext.current
    val apps = remember { AppLauncher.list(context) }
    var showAll by remember { mutableStateOf(false) }
    val likely = apps.filter { it.likelyCarPlay }
    val shown = if (showAll || likely.isEmpty()) apps else likely

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose your CarPlay app") },
        text = {
            Column {
                Text(
                    if (likely.isEmpty())
                        "No CarPlay app found. CarPlay on this screen needs a USB CarPlay dongle for Android head units and its companion app " +
                            "(for example Carlinkit's AutoKit). Install that app, then pick it here. All installed apps are listed below."
                    else "Pick the app that came with your CarPlay dongle. Press Home to come back to CartDash.",
                    color = c.textDim, style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.padding(4.dp))
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(shown, key = { it.packageName }) { app ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (app.packageName == current) c.accent.copy(alpha = 0.18f) else c.surfaceHigh.copy(alpha = 0f))
                                .clickable { onPick(app) }.padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Text(app.label + if (app.likelyCarPlay) "  · CarPlay" else "", color = c.text, style = MaterialTheme.typography.titleMedium)
                            Text(app.packageName, color = c.textDim, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (likely.isNotEmpty()) TextButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show CarPlay apps" else "Show all apps") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
