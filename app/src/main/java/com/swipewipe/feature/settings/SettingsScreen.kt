package com.swipewipe.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.swipewipe.core.model.AnimationSpeed
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.ui.components.CatalogTopBar
import com.swipewipe.core.ui.components.ConfirmDestructiveDialog
import com.swipewipe.core.ui.theme.MeasurementStyle
import com.swipewipe.core.ui.theme.ThemeMode

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenStorage: () -> Unit,
    onOpenAlbums: () -> Unit,
    onRequestNotifications: () -> Unit,
    onBiometricChange: (Boolean) -> Unit,
) {
    val settings by viewModel.settings.collectAsState()
    val message by viewModel.message.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var retentionDialog by rememberSaveable { mutableStateOf(false) }
    var resetDialog by rememberSaveable { mutableStateOf(false) }
    var sortMenu by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); viewModel.consumeMessage() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { CatalogTopBar("Settings") },
    ) { padding ->
        LazyColumn(Modifier.fillMaxWidth().padding(padding), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 16.dp)) {
            item {
                SettingsSection("Recycle Bin")
                ActionRow("Retention period", "${settings.retentionDays} days · applies to current and new items") { retentionDialog = true }
                ToggleRow("Automatic permanent deletion", "WorkManager expires items in the background; exact timing is not guaranteed", settings.automaticDeletion, viewModel::setAutomaticDeletion)
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
            }
            item {
                SettingsSection("Appearance")
                Text("Theme", style = MaterialTheme.typography.titleMedium)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    items(ThemeMode.entries) { mode ->
                        FilterChip(selected = settings.themeMode == mode, onClick = { viewModel.setTheme(mode) }, label = { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) })
                    }
                }
                ToggleRow("Dynamic accent", "Use Material You accents on Android 12+", settings.dynamicColor, viewModel::setDynamicColor)
                Text("Default grid · ${settings.gridColumns} columns", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                var grid by remember(settings.gridColumns) { mutableFloatStateOf(settings.gridColumns.toFloat()) }
                Slider(value = grid, onValueChange = { grid = it }, onValueChangeFinished = { viewModel.setGrid(grid.toInt()) }, valueRange = 2f..6f, steps = 3)
                Box {
                    ActionRow("Default sorting", settings.defaultSort.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }) { sortMenu = true }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        MediaSort.entries.forEach { sort ->
                            DropdownMenuItem(text = { Text(sort.name.replace('_', ' ')) }, onClick = { viewModel.setSort(sort); sortMenu = false })
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
            }
            item {
                SettingsSection("Cleaning & playback")
                Text("Swipe sensitivity · ${"%.2f".format(settings.swipeSensitivity)}×", style = MaterialTheme.typography.titleMedium)
                var sensitivity by remember(settings.swipeSensitivity) { mutableFloatStateOf(settings.swipeSensitivity) }
                Slider(value = sensitivity, onValueChange = { sensitivity = it }, onValueChangeFinished = { viewModel.setSensitivity(sensitivity) }, valueRange = 0.5f..1.75f)
                ToggleRow("Haptic feedback", "Subtle feedback at decision thresholds", settings.hapticsEnabled, viewModel::setHaptics)
                Text("Animation speed", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    items(AnimationSpeed.entries) { speed ->
                        FilterChip(selected = settings.animationSpeed == speed, onClick = { viewModel.setAnimation(speed) }, label = { Text(speed.name.lowercase().replaceFirstChar { it.uppercase() }) })
                    }
                }
                ToggleRow("Autoplay videos", "Play automatically in the viewer and review cards", settings.videoAutoplay, viewModel::setAutoplay)
                ToggleRow("Start videos muted", "Playback controls can unmute at any time", settings.videoMuted, viewModel::setMuted)
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
            }
            item {
                SettingsSection("Library & privacy")
                ActionRow("Storage management", "Distribution, largest media and cleaning history", onOpenStorage)
                ActionRow("Excluded & protected albums", "Manage folders from a long press in Albums", onOpenAlbums)
                ToggleRow("Biometric protection", "Require device authentication when opening SwipeWipe", settings.biometricProtection, onBiometricChange)
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
            }
            item {
                SettingsSection("Notifications")
                ToggleRow("Upcoming permanent deletion", "Warn before recoverable items approach expiry", settings.expirationNotifications) {
                    if (it) onRequestNotifications()
                    viewModel.setExpirationNotifications(it)
                }
                ToggleRow("Completed cleaning sessions", "Show a summary when a review session finishes", settings.sessionNotifications) {
                    if (it) onRequestNotifications()
                    viewModel.setSessionNotifications(it)
                }
                ToggleRow("Storage cleanup reminders", "Occasional local reminders; no advertising or tracking", settings.cleanupReminders) {
                    if (it) onRequestNotifications()
                    viewModel.setReminders(it)
                }
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
            }
            item {
                SettingsSection("Review history")
                ActionRow("Reset review history", "Clear kept/skipped decisions and saved sessions; preserve cleaning history") { resetDialog = true }
                Text(
                    "SwipeWipe is local-first. No account, ads, analytics upload, cloud library or external media processing. MediaStore access can be revoked at any time in Android settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
                Text("SwipeWipe 1.0.0", style = MeasurementStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    if (retentionDialog) {
        var custom by rememberSaveable { mutableStateOf(settings.retentionDays.toString()) }
        AlertDialog(
            onDismissRequest = { retentionDialog = false },
            title = { Text("Recycle Bin retention") },
            text = {
                Column {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf(1, 3, 7, 10, 15, 30, 60, 90)) { days ->
                            FilterChip(selected = settings.retentionDays == days, onClick = { custom = days.toString() }, label = { Text("$days d") })
                        }
                    }
                    TextField(value = custom, onValueChange = { custom = it.filter(Char::isDigit).take(4) }, label = { Text("Custom days") }, singleLine = true, modifier = Modifier.padding(top = 16.dp))
                }
            },
            dismissButton = { TextButton(onClick = { retentionDialog = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    custom.toIntOrNull()?.coerceIn(1, 3650)?.let(viewModel::setRetention)
                    retentionDialog = false
                }) { Text("Apply") }
            },
        )
    }

    if (resetDialog) {
        ConfirmDestructiveDialog(
            title = "Reset review history?",
            message = "Previously kept items can appear in new cleaning sessions. Saved sessions and undo history will be removed. Recycle Bin items are not changed.",
            confirmLabel = "Reset history",
            onConfirm = viewModel::resetReviewHistory,
            onDismiss = { resetDialog = false },
        )
    }
}

@Composable
private fun SettingsSection(title: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(bottom = 12.dp))
}

@Composable
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null)
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
