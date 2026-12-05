package com.swipewipe.feature.trash

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.decode.VideoFrameDecoder
import coil.request.ImageRequest
import com.swipewipe.core.model.TrashItem
import com.swipewipe.core.model.TrashState
import com.swipewipe.core.ui.components.CatalogTopBar
import com.swipewipe.core.ui.components.ConfirmDestructiveDialog
import com.swipewipe.core.ui.components.EmptyState
import com.swipewipe.core.ui.theme.MeasurementStyle
import com.swipewipe.core.ui.util.formatBytes
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

private enum class BinConfirmation { DELETE_SELECTED }

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(viewModel: TrashViewModel, modifier: Modifier = Modifier) {
    val items by viewModel.items.collectAsState()
    val selected by viewModel.selected.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val message by viewModel.message.collectAsState()
    val pending by viewModel.pendingConsent.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var confirmation by remember { mutableStateOf<BinConfirmation?>(null) }
    var detail by remember { mutableStateOf<TrashItem?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        val approved = it.resultCode == Activity.RESULT_OK
        viewModel.completeConsent(approved)
        if (approved) viewModel.finalizeApprovedBatch()
    }
    LaunchedEffect(pending?.intentSender) {
        pending?.let { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
    }
    LaunchedEffect(message) {
        message?.let { snackbar.showSnackbar(it); viewModel.consumeMessage() }
    }

    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (selected.isNotEmpty()) {
                CatalogTopBar(
                    title = "${selected.size} selected",
                    onNavigateBack = viewModel::clearSelection,
                    actions = {
                        if (selected.size < items.size) {
                            IconButton(onClick = viewModel::selectAll) {
                                Icon(Icons.Filled.SelectAll, "Select all items")
                            }
                        }
                        IconButton(onClick = viewModel::restoreSelected) { Icon(Icons.Filled.Restore, "Restore selected") }
                        IconButton(onClick = { confirmation = BinConfirmation.DELETE_SELECTED }) { Icon(Icons.Filled.DeleteForever, "Permanently delete selected") }
                    },
                )
            } else {
                CatalogTopBar(
                    title = "Recycle Bin",
                    subtitle = "${items.count { it.state == TrashState.IN_BIN || it.state == TrashState.PENDING_ORIGINAL_REMOVAL }} recoverable items · ${formatBytes(items.filter { it.state == TrashState.IN_BIN || it.state == TrashState.PENDING_ORIGINAL_REMOVAL }.sumOf { it.sizeBytes })}",
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (items.isEmpty()) {
                EmptyState(
                    Icons.Filled.RestoreFromTrash,
                    "Nothing in the bin",
                    "Media moved here stays recoverable for the retention period you choose. Permanent deletion always requires a separate action or scheduled expiry.",
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(160.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(items, key = { it.id }) { item ->
                        Column(Modifier.combinedClickable(
                            onClick = {
                                when {
                                    selected.isNotEmpty() -> viewModel.toggleSelection(item.id)
                                    item.state == TrashState.SECURING || item.state == TrashState.PENDING_ORIGINAL_REMOVAL -> viewModel.retryOriginalRemoval(item)
                                    else -> detail = item
                                }
                            },
                            onLongClick = { viewModel.toggleSelection(item.id) },
                        )) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium)) {
                                AsyncImage(
                                    model = ImageRequest.Builder(LocalContext.current)
                                        .data(item.previewUri).decoderFactory(VideoFrameDecoder.Factory()).size(600).build(),
                                    contentDescription = item.originalDisplayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (item.id in selected) {
                                    Icon(Icons.Filled.Check, "Selected", modifier = Modifier.align(Alignment.TopEnd).padding(8.dp), tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            Text(item.originalDisplayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
                            Text(expiryLabel(item), style = MeasurementStyle, color = if (item.state == TrashState.IN_BIN) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    detail?.let { item ->
        ModalBottomSheet(onDismissRequest = { detail = null }) {
            Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
                Text(item.originalDisplayName, style = MaterialTheme.typography.headlineMedium)
                Text("${formatBytes(item.sizeBytes)} · ${item.originalRelativePath}", style = MeasurementStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                Text(expiryLabel(item), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 16.dp))
                item.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 16.dp)) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { viewModel.restore(item.id); detail = null }) { Text("Restore") }
                    OutlinedButton(onClick = { viewModel.toggleSelection(item.id); confirmation = BinConfirmation.DELETE_SELECTED; detail = null }) { Text("Delete permanently") }
                }
            }
        }
    }

    when (confirmation) {
        BinConfirmation.DELETE_SELECTED -> ConfirmDestructiveDialog(
            title = "Permanently delete ${selected.size} items?",
            message = "This cannot be undone. The selected recoverable copies will be erased and their actual freed storage will be recorded.",
            confirmLabel = "Delete forever",
            onConfirm = viewModel::deleteSelected,
            onDismiss = { confirmation = null },
        )
        null -> Unit
    }
}

private fun expiryLabel(item: TrashItem): String = when (item.state) {
    TrashState.SECURING -> "Securing copy · original preserved"
    TrashState.PENDING_ORIGINAL_REMOVAL -> "Tap to continue Android approval"
    TrashState.RESTORING -> "Restore in progress"
    TrashState.PURGING -> "Permanent deletion in progress"
    TrashState.IN_BIN -> item.expiresAtMillis?.let { expiry ->
        val days = ceil((expiry - System.currentTimeMillis()).coerceAtLeast(0L) / TimeUnit.DAYS.toMillis(1).toDouble()).toInt()
        if (days <= 0) "Scheduled for deletion" else "$days days left · ${formatBytes(item.sizeBytes)}"
    } ?: "Automatic deletion off · ${formatBytes(item.sizeBytes)}"
}
