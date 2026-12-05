package com.swipewipe.feature.viewer

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.swipewipe.core.model.AppSettings
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.ui.components.ConfirmDestructiveDialog
import com.swipewipe.core.ui.theme.MeasurementStyle
import com.swipewipe.core.ui.util.formatBytes
import com.swipewipe.core.ui.util.formatDuration
import com.swipewipe.core.ui.util.formatMediaDate

private enum class ViewerDialog { RENAME, COPY, MOVE }

@UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    viewModel: ViewerViewModel,
    settings: AppSettings,
    onClose: () -> Unit,
) {
    val media by viewModel.media.collectAsState()
    val settingsState = settings
    val busy by viewModel.busy.collectAsState()
    val error by viewModel.error.collectAsState()
    val pending by viewModel.pendingConsent.collectAsState()
    val movedToBin by viewModel.movedToBin.collectAsState()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var showInfo by rememberSaveable { mutableStateOf(false) }
    var showActions by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<ViewerDialog?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var exifLocation by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    LaunchedEffect(media?.key) {
        exifLocation = media?.let { readMediaLocation(context, it) }
    }

    val consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        viewModel.completeConsent(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(pending?.intentSender) {
        pending?.let { consentLauncher.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
    }
    LaunchedEffect(error) {
        error?.let { snackbar.showSnackbar(it); viewModel.consumeError() }
    }
    LaunchedEffect(movedToBin) { if (movedToBin) onClose() }

    Scaffold(
        containerColor = Color.Black,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(media?.displayName.orEmpty(), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) } },
                actions = {
                    IconButton(onClick = { showInfo = true }) { Icon(Icons.Filled.Info, "Media information", tint = Color.White) }
                    IconButton(onClick = viewModel::toggleFavorite) {
                        Icon(if (media?.isFavorite == true) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder, "Toggle favorite", tint = Color.White)
                    }
                    IconButton(onClick = {
                        media?.let { item ->
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = item.mimeType
                                putExtra(Intent.EXTRA_STREAM, item.uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Share media"))
                        }
                    }) { Icon(Icons.Filled.Share, "Share", tint = Color.White) }
                    IconButton(onClick = { showActions = true }) { Icon(Icons.Filled.MoreVert, "More actions", tint = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black.copy(alpha = 0.72f)),
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(Color.Black)) {
            media?.let { item ->
                if (item.type == MediaType.VIDEO) {
                    Media3VideoPlayer(
                        uri = item.uri,
                        autoplay = settingsState.videoAutoplay,
                        muted = settingsState.videoMuted,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(context).data(item.uri).size(4096).crossfade(false).build(),
                        contentDescription = item.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                            .pointerInput(item.key) {
                                detectTapGestures(onDoubleTap = {
                                    if (scale > 1f) { scale = 1f; offset = Offset.Zero } else scale = 2.5f
                                })
                            }
                            .pointerInput(item.key) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(1f, 6f)
                                    offset = if (scale > 1f) offset + pan else Offset.Zero
                                }
                            }
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                        loading = { CircularProgressIndicator(Modifier.align(Alignment.Center)) },
                        error = { Text("This photo is no longer accessible", color = Color.White, modifier = Modifier.align(Alignment.Center)) },
                    )
                }
            } ?: CircularProgressIndicator(Modifier.align(Alignment.Center))
            if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }

    if (showInfo) {
        ModalBottomSheet(onDismissRequest = { showInfo = false }) {
            LazyColumn(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
                item { Text("Media information", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(bottom = 16.dp)) }
                media?.let { item ->
                    item { InfoRow("Filename", item.displayName) }
                    item { InfoRow("Resolution", item.resolutionLabel) }
                    item { InfoRow("File size", formatBytes(item.sizeBytes)) }
                    item { InfoRow("Date added", formatMediaDate(item.dateAddedSeconds)) }
                    item { InfoRow("Format", item.mimeType) }
                    item.durationMs?.let { duration -> item { InfoRow("Duration", formatDuration(duration)) } }
                    item { InfoRow("Location", exifLocation?.let { "${it.first}, ${it.second}" } ?: if (item.latitude != null && item.longitude != null) "${item.latitude}, ${item.longitude}" else "Not available") }
                    item { InfoRow("Path", item.originalPathLabel) }
                }
            }
        }
    }

    if (showActions) {
        ModalBottomSheet(onDismissRequest = { showActions = false }) {
            Column(Modifier.padding(bottom = 32.dp)) {
                Text("Media actions", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
                ActionRow(Icons.Filled.Edit, "Rename", "Keep the original file extension") { dialog = ViewerDialog.RENAME; showActions = false }
                ActionRow(Icons.Filled.ContentCopy, "Copy to folder", "Create a verified duplicate") { dialog = ViewerDialog.COPY; showActions = false }
                ActionRow(Icons.Filled.DriveFileMove, "Move to folder", "Copy first, then request original removal") { dialog = ViewerDialog.MOVE; showActions = false }
                ActionRow(Icons.Filled.Delete, "Move to Recycle Bin", "Secure a recoverable copy first") { confirmDelete = true; showActions = false }
            }
        }
    }

    dialog?.let { operation ->
        var value by rememberSaveable(operation) {
            mutableStateOf(if (operation == ViewerDialog.RENAME) media?.displayName.orEmpty() else media?.relativePath.orEmpty())
        }
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(if (operation == ViewerDialog.RENAME) "Rename media" else "Destination folder") },
            text = {
                TextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text(if (operation == ViewerDialog.RENAME) "Filename" else "Relative path") },
                )
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    when (operation) {
                        ViewerDialog.RENAME -> viewModel.rename(value)
                        ViewerDialog.COPY -> viewModel.copy(value)
                        ViewerDialog.MOVE -> viewModel.move(value)
                    }
                    dialog = null
                }) { Text("Confirm") }
            },
        )
    }

    if (confirmDelete) {
        ConfirmDestructiveDialog(
            title = "Move to Recycle Bin?",
            message = "SwipeWipe will verify a recoverable copy before asking Android to remove the original.",
            confirmLabel = "Move to bin",
            onConfirm = viewModel::moveToBin,
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MeasurementStyle, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ActionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
            Icon(icon, contentDescription = null)
            Column(Modifier.padding(start = 16.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
