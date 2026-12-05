package com.swipewipe.feature.clean

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.swipewipe.core.model.ReviewSummary
import com.swipewipe.core.ui.theme.MeasurementStyle
import com.swipewipe.core.ui.util.formatBytes
import java.util.concurrent.TimeUnit

@Composable
fun CleanSummaryScreen(
    summary: ReviewSummary,
    onNewSession: () -> Unit,
    modifier: Modifier = Modifier,
    onDone: (() -> Unit)? = null,
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        item {
            Column(Modifier.padding(top = 32.dp, bottom = 24.dp)) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                )
                Text("Review complete", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.padding(top = 12.dp))
                Text(
                    "Deleted items remain recoverable in the recycle bin. Marked storage is an estimate; actual reclaimed storage increases only after permanent deletion.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        item { SummaryRow("Reviewed decisions", summary.reviewed.toString()) }
        item { SummaryRow("Kept photos", summary.keptPhotos.toString()) }
        item { SummaryRow("Kept videos", summary.keptVideos.toString()) }
        item { SummaryRow("Deleted photos", summary.deletedPhotos.toString()) }
        item { SummaryRow("Deleted videos", summary.deletedVideos.toString()) }
        item { SummaryRow("Favorites added", summary.favoritesAdded.toString()) }
        item { SummaryRow("Marked for recovery", formatBytes(summary.markedBytes)) }
        item { SummaryRow("Actually reclaimed", formatBytes(summary.actualReclaimedBytes)) }
        item { SummaryRow("Elapsed time", formatElapsed(summary.elapsedMillis)) }
        item {
            Column(Modifier.padding(vertical = 20.dp)) {
                Text("SESSION ID", style = MeasurementStyle, color = MaterialTheme.colorScheme.primary)
                Text(
                    summary.sessionId,
                    style = MeasurementStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        item {
            Column(Modifier.padding(bottom = 24.dp)) {
                Button(
                    onClick = onNewSession,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp),
                ) { Text("Start another session") }
                if (onDone != null) {
                    OutlinedButton(
                        onClick = onDone,
                        modifier = Modifier.padding(top = 8.dp).fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                    ) { Text("Done") }
                }
            }
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(value, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp))
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

internal fun formatElapsed(elapsedMillis: Long): String {
    val safe = elapsedMillis.coerceAtLeast(0L)
    val hours = TimeUnit.MILLISECONDS.toHours(safe)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(safe) % 60L
    val seconds = TimeUnit.MILLISECONDS.toSeconds(safe) % 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m ${seconds}s"
        minutes > 0L -> "${minutes}m ${seconds}s"
        else -> "${seconds}s"
    }
}
