package com.swipewipe.feature.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.ui.components.CatalogTopBar
import com.swipewipe.core.ui.components.SectionHeader
import com.swipewipe.core.ui.theme.MeasurementStyle
import com.swipewipe.core.ui.util.formatBytes
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

@Composable
fun StorageScreen(
    viewModel: StorageViewModel,
    onBack: () -> Unit,
    onClean: (MediaCategory) -> Unit,
) {
    val snapshot by viewModel.storage.collectAsState()
    Scaffold(topBar = { CatalogTopBar("Storage", onNavigateBack = onBack) }) { padding ->
        snapshot?.let { data ->
            LazyColumn(
                modifier = Modifier.fillMaxWidth().padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 16.dp),
            ) {
                item {
                    Text("${formatBytes(data.availableDeviceBytes)} available", style = MaterialTheme.typography.displaySmall)
                    Text("of ${formatBytes(data.totalDeviceBytes)} device storage", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val used = (1f - data.availableDeviceBytes.toFloat() / data.totalDeviceBytes.coerceAtLeast(1L)).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { used }, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
                }
                item {
                    MeasurementRow("Photos", data.photoBytes)
                    MeasurementRow("Videos", data.videoBytes)
                    MeasurementRow("Recycle Bin", data.recycleBinBytes)
                    MeasurementRow("Marked for recovery", data.markedForRecoveryBytes)
                    MeasurementRow("Actually reclaimed", data.reclaimedAllTimeBytes, emphasized = true)
                }
                item {
                    SectionHeader("Start cleaning")
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(onClick = { onClean(MediaCategory.LARGE_FILES) }) { Text("Large files") }
                        Button(onClick = { onClean(MediaCategory.SCREENSHOTS) }) { Text("Screenshots") }
                    }
                }
                item { SectionHeader("Storage by album") }
                items(data.albumDistribution, key = { it.bucketKey }) { album ->
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(album.name, style = MaterialTheme.typography.titleMedium)
                            Text(formatBytes(album.bytes), style = MeasurementStyle)
                        }
                        val fraction = album.bytes.toFloat() / (data.photoBytes + data.videoBytes).coerceAtLeast(1L)
                        Box(Modifier.fillMaxWidth().padding(top = 6.dp).height(3.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(3.dp).background(MaterialTheme.colorScheme.primary))
                        }
                    }
                }
                item { SectionHeader("Largest media") }
                items(data.largestMedia, key = { it.key }) { media ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text(media.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text(media.bucketName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(formatBytes(media.sizeBytes), style = MeasurementStyle)
                    }
                }
                item { SectionHeader("Cleaning history") }
                if (data.history.isEmpty()) {
                    item { Text("Completed review sessions will appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else {
                    items(data.history, key = { it.id }) { entry ->
                        Column(Modifier.padding(vertical = 10.dp)) {
                            Text(DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.completedAtMillis)), style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${entry.reviewed} reviewed · ${entry.deleted} binned · ${formatBytes(entry.reclaimedBytes)} reclaimed · ${TimeUnit.MILLISECONDS.toMinutes(entry.elapsedMillis)} min",
                                style = MeasurementStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        } ?: Box(Modifier.fillMaxWidth().padding(padding)) { Text("Reading storage…", modifier = Modifier.padding(24.dp)) }
    }
}

@Composable
private fun MeasurementRow(label: String, bytes: Long, emphasized: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
        Text(formatBytes(bytes), style = MeasurementStyle, color = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}
