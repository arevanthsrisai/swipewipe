package com.swipewipe.feature.clean

import android.app.Activity
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.decode.VideoFrameDecoder
import com.swipewipe.core.model.AnimationSpeed
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.ReviewDecision
import com.swipewipe.core.model.ReviewProgress
import com.swipewipe.core.ui.components.EmptyState
import com.swipewipe.core.ui.components.LabeledReviewAction
import com.swipewipe.core.ui.theme.LocalReviewColors
import com.swipewipe.core.ui.theme.LocalSpacing
import com.swipewipe.core.ui.theme.MeasurementStyle
import com.swipewipe.core.ui.util.formatBytes
import com.swipewipe.core.ui.util.formatMediaDate

@Composable
fun CleanScreen(
    viewModel: CleanViewModel,
    modifier: Modifier = Modifier,
    onNavigateBack: (() -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val systemAnimationsDisabled = remember {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result -> viewModel.onConsentResult(result.resultCode == Activity.RESULT_OK) }

    val consent = state.consentRequest
    LaunchedEffect(consent?.requestId) {
        if (consent != null) {
            try {
                consentLauncher.launch(IntentSenderRequest.Builder(consent.intentSender).build())
            } catch (error: Exception) {
                viewModel.onConsentLaunchFailure(error.message ?: error.javaClass.simpleName)
            }
        }
    }

    LaunchedEffect(state.feedbackEventId) {
        if (state.feedbackEventId > 0L && state.lastCommittedDecision != null && state.settings.hapticsEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    BackHandler(enabled = state.showConfiguration && state.progress != null) {
        viewModel.dismissSessionConfiguration()
    }
    BackHandler(enabled = !state.showConfiguration && onNavigateBack != null) {
        onNavigateBack?.invoke()
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            CleanStatusBanners(state = state, viewModel = viewModel)
            Box(Modifier.weight(1f)) {
                when {
                    state.isLoading && state.progress == null -> CleanLoading()
                    state.summary != null -> CleanSummaryScreen(
                        summary = state.summary!!,
                        onNewSession = viewModel::showSessionConfiguration,
                        onDone = onNavigateBack,
                    )
                    state.showConfiguration || state.progress == null -> CleanSessionConfiguration(
                        initialConfig = state.progress?.session?.config,
                        albums = state.albums,
                        starting = state.operation == CleanOperation.STARTING,
                        onStart = viewModel::startSession,
                        onCancel = if (state.progress != null) viewModel::dismissSessionConfiguration else null,
                    )
                    else -> ActiveCleanContent(
                        state = state,
                        reduceMotion = systemAnimationsDisabled || state.settings.animationSpeed == AnimationSpeed.REDUCED,
                        onDecision = { decision ->
                            when (decision) {
                                ReviewDecision.KEEP -> viewModel.keep()
                                ReviewDecision.DELETE -> viewModel.delete()
                                ReviewDecision.FAVORITE -> viewModel.favorite()
                                ReviewDecision.SKIP -> viewModel.skip()
                            }
                        },
                        onKeep = viewModel::keep,
                        onDelete = viewModel::delete,
                        onFavorite = viewModel::favorite,
                        onSkip = viewModel::skip,
                        onUndo = viewModel::undo,
                        onConfigure = viewModel::showSessionConfiguration,
                        onSynchronize = viewModel::synchronize,
                        onFinish = viewModel::finishSession,
                    )
                }
            }
        }
    }
}

@Composable
private fun CleanLoading() {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Text(
            "Finding your review session…",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

@Composable
private fun ActiveCleanContent(
    state: CleanUiState,
    reduceMotion: Boolean,
    onDecision: (ReviewDecision) -> Unit,
    onKeep: () -> Unit,
    onDelete: () -> Unit,
    onFavorite: () -> Unit,
    onSkip: () -> Unit,
    onUndo: () -> Unit,
    onConfigure: () -> Unit,
    onSynchronize: () -> Unit,
    onFinish: () -> Unit,
) {
    val progress = state.progress ?: return
    Column(Modifier.fillMaxSize()) {
        CleanHeader(progress = progress, onConfigure = onConfigure, configureEnabled = state.canConfigure)
        when {
            progress.session.totalItems == 0 -> EmptyState(
                icon = Icons.Filled.PhotoLibrary,
                title = "Nothing to clean",
                body = "No media matches these filters. Change the source, album, dates, or unreviewed setting to start another session.",
                actionLabel = "Change filters",
                onAction = onConfigure,
            )
            state.isMissingCurrentMedia -> MissingCurrentMedia(
                onSynchronize = onSynchronize,
                onFinish = onFinish,
                busy = state.operation != null,
            )
            progress.session.currentPosition >= progress.session.totalItems -> SessionCompletionPending(
                busy = state.operation != null,
                onFinish = onFinish,
            )
            progress.current != null -> {
                ReviewCardStack(
                    progress = progress,
                    settings = state.settings,
                    reduceMotion = reduceMotion,
                    enabled = state.actionsEnabled,
                    onDecision = onDecision,
                    modifier = Modifier.weight(1f),
                )
                CleanActionBar(
                    progress = progress,
                    enabled = state.actionsEnabled,
                    onKeep = onKeep,
                    onDelete = onDelete,
                    onFavorite = onFavorite,
                    onUndo = onUndo,
                    onSkip = onSkip,
                )
            }
        }
    }
}

@Composable
private fun CleanHeader(
    progress: ReviewProgress,
    onConfigure: () -> Unit,
    configureEnabled: Boolean,
) {
    val session = progress.session
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("CLEAN", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = "${session.reviewedCount} reviewed  ·  ${progress.remaining} remaining  ·  ${formatBytes(session.markedBytes)} marked",
                    style = MeasurementStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            IconButton(
                onClick = onConfigure,
                enabled = configureEnabled,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.Filled.Settings, contentDescription = "Configure a new cleaning session")
            }
        }
        val fraction = if (session.totalItems == 0) 0f
        else (session.currentPosition.toFloat() / session.totalItems).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

@Composable
private fun ReviewCardStack(
    progress: ReviewProgress,
    settings: com.swipewipe.core.model.AppSettings,
    reduceMotion: Boolean,
    enabled: Boolean,
    onDecision: (ReviewDecision) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val current = progress.current ?: return
    val upcoming = progress.upcoming.take(3)
    LaunchedEffect(upcoming.map(MediaItem::key)) {
        upcoming.forEach { item ->
            context.imageLoader.enqueue(cleanImageRequest(context, item, 1_200))
        }
    }

    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        upcoming.asReversed().forEach { item ->
            val depth = upcoming.indexOf(item) + 1
            key(item.key) {
                UpcomingMediaCard(item = item, depth = depth, reduceMotion = reduceMotion)
            }
        }
        key(current.key) {
            CurrentMediaCard(
                item = current,
                settings = settings,
                reduceMotion = reduceMotion,
                enabled = enabled,
                onDecision = onDecision,
            )
        }
    }
}

@Composable
private fun UpcomingMediaCard(item: MediaItem, depth: Int, reduceMotion: Boolean) {
    val targetScale = 1f - depth * 0.035f
    val scale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = if (reduceMotion) snap() else spring(),
        label = "Upcoming card scale",
    )
    val context = LocalContext.current
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = -depth * 14.dp.toPx()
            }
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        SubcomposeAsyncImage(
            model = cleanImageRequest(context, item, 1_200),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            loading = { Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) },
            error = { PreviewFailure(item, compact = true) },
        )
    }
}

@Composable
private fun CurrentMediaCard(
    item: MediaItem,
    settings: com.swipewipe.core.model.AppSettings,
    reduceMotion: Boolean,
    enabled: Boolean,
    onDecision: (ReviewDecision) -> Unit,
) {
    var zoomed by remember(item.key) { mutableStateOf(false) }
    var resetZoomRequest by remember(item.key) { mutableStateOf(0) }
    val videoState = if (item.isVideo) {
        rememberCleanVideoPlayerState(
            item = item,
            active = true,
            autoplay = settings.videoAutoplay,
            muted = settings.videoMuted,
        )
    } else null

    Box(Modifier.fillMaxSize()) {
        SwipeCard(
            mediaKey = item.key,
            enabled = enabled,
            canZoom = !item.isVideo,
            sensitivity = settings.swipeSensitivity,
            animationSpeed = settings.animationSpeed,
            reduceMotion = reduceMotion,
            onDecision = onDecision,
            resetZoomRequest = resetZoomRequest,
            onZoomChanged = { zoomed = it },
            modifier = Modifier.fillMaxSize(),
        ) { scale, zoomOffset ->
            if (videoState != null) {
                CleanVideoPlayer(
                    state = videoState,
                    modifier = Modifier.fillMaxSize().semantics {
                        contentDescription = "${item.displayName}. Video. Swipe left to delete, right to keep, or up to favorite."
                    },
                )
            } else {
                ZoomableStillImage(item = item, scale = scale, zoomOffset = zoomOffset)
            }
        }
        MediaIdentityOverlay(item = item, modifier = Modifier.align(Alignment.TopCenter))
        if (videoState != null) {
            CleanVideoControls(
                state = videoState,
                item = item,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        } else if (zoomed) {
            Surface(
                color = Color.Black.copy(alpha = 0.76f),
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            ) {
                TextButton(
                    onClick = { resetZoomRequest += 1 },
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text("RESET ZOOM")
                }
            }
        }
    }
}

@Composable
private fun ZoomableStillImage(item: MediaItem, scale: Float, zoomOffset: Offset) {
    val context = LocalContext.current
    SubcomposeAsyncImage(
        model = cleanImageRequest(context, item, 2_048),
        contentDescription = "${item.displayName}. Photo. Swipe left to delete, right to keep, or up to favorite. Pinch to zoom.",
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = zoomOffset.x
                translationY = zoomOffset.y
            },
        contentScale = ContentScale.Fit,
        loading = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        },
        error = { PreviewFailure(item) },
    )
}

@Composable
private fun PreviewFailure(item: MediaItem, compact: Boolean = false) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(if (compact) 32.dp else 48.dp))
        if (!compact) {
            Text(
                "Preview unavailable",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(
                "The original file has not been changed. You can skip it or synchronize if it no longer exists.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun MediaIdentityOverlay(item: MediaItem, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                item.displayName,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${if (item.isVideo) "VIDEO" else "PHOTO"}  ·  ${formatBytes(item.sizeBytes)}  ·  ${formatMediaDate(item.dateAddedSeconds)}",
                color = Color.White,
                style = MeasurementStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.isFavorite) {
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Filled.Favorite,
                contentDescription = "Already a favorite",
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun CleanActionBar(
    progress: ReviewProgress,
    enabled: Boolean,
    onKeep: () -> Unit,
    onDelete: () -> Unit,
    onFavorite: () -> Unit,
    onUndo: () -> Unit,
    onSkip: () -> Unit,
) {
    val reviewColors = LocalReviewColors.current
    val spacing = LocalSpacing.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = spacing.md, vertical = spacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LabeledReviewAction(
                    label = "DELETE",
                    icon = Icons.Filled.Delete,
                    onClick = onDelete,
                    tint = reviewColors.delete,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                )
                LabeledReviewAction(
                    label = "FAVORITE",
                    icon = if (progress.current?.isFavorite == true) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    onClick = onFavorite,
                    tint = MaterialTheme.colorScheme.primary,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                )
                LabeledReviewAction(
                    label = "KEEP",
                    icon = Icons.Filled.Check,
                    onClick = onKeep,
                    tint = reviewColors.keep,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onUndo,
                    enabled = progress.canUndo && enabled,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null)
                    Text("UNDO")
                }
                Text(
                    "LEFT DELETE  ·  RIGHT KEEP  ·  UP FAVORITE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp),
                )
                TextButton(
                    onClick = onSkip,
                    enabled = enabled,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Text("SKIP")
                    Icon(Icons.Filled.SkipNext, contentDescription = null)
                }
            }
        }
    }
}

@Composable
private fun SessionCompletionPending(busy: Boolean, onFinish: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(48.dp))
        Text("All queue positions reviewed", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
        Text(
            if (busy) "Saving the complete session summary…" else "The summary has not been saved yet. No media action is pending.",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        if (!busy) {
            Button(onClick = onFinish, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                Text("Save session summary")
            }
        }
    }
}

@Composable
private fun MissingCurrentMedia(onSynchronize: () -> Unit, onFinish: () -> Unit, busy: Boolean) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.ErrorOutline, contentDescription = null, modifier = Modifier.size(48.dp))
        Text("This item is no longer available", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 16.dp))
        Text(
            "The session has not advanced. Synchronize MediaStore after a gallery change or restoration. You can also finish this session without discarding its summary.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        Button(onClick = onSynchronize, enabled = !busy, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
            Icon(Icons.Filled.Refresh, contentDescription = null)
            Text("Synchronize media")
        }
        OutlinedButton(
            onClick = onFinish,
            enabled = !busy,
            modifier = Modifier.padding(top = 8.dp).defaultMinSize(minHeight = 48.dp),
        ) { Text("Finish session here") }
    }
}

@Composable
private fun CleanStatusBanners(state: CleanUiState, viewModel: CleanViewModel) {
    val error = state.errorMessage
    if (error != null) {
        Surface(color = MaterialTheme.colorScheme.errorContainer) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.ErrorOutline, contentDescription = null)
                    Text(
                        error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                    if (!state.hasOutstandingOperation) {
                        IconButton(onClick = viewModel::dismissError, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "Dismiss error")
                        }
                    }
                }
                OutstandingOperationActions(state, viewModel)
            }
        }
    }
    val notice = state.noticeMessage
    if (notice != null) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Info, contentDescription = null)
                Text(
                    notice,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                IconButton(onClick = viewModel::dismissNotice, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Dismiss message")
                }
            }
        }
    }
    val operation = state.operation
    if (operation != null && operation != CleanOperation.RESUMING && operation != CleanOperation.STARTING) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(operation.label(), style = MaterialTheme.typography.labelLarge)
                if (operation != CleanOperation.WAITING_FOR_CONSENT) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                } else {
                    TextButton(
                        onClick = viewModel::retryPendingConsent,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) { Text("Open Android approval") }
                }
            }
        }
    }
}

@Composable
private fun OutstandingOperationActions(state: CleanUiState, viewModel: CleanViewModel) {
    when {
        state.pendingDeletion != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = if (state.consentRequest != null) viewModel::retryPendingConsent else viewModel::retryPendingDeletion,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text(if (state.consentRequest != null) "Open approval" else "Retry deletion") }
            TextButton(onClick = viewModel::cancelPendingDeletion, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                Text("Cancel deletion")
            }
        }
        state.pendingFavorite != null -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = if (state.consentRequest != null) viewModel::retryPendingConsent else viewModel::retryPendingFavorite,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text(if (state.consentRequest != null) "Open approval" else "Retry favorite") }
            if (state.pendingFavorite?.completion == FavoriteCompletion.RECORD_DECISION) {
                TextButton(onClick = viewModel::cancelPendingFavorite, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                    Text("Cancel")
                }
            }
        }
        state.pendingRecovery != null -> TextButton(
            onClick = viewModel::retryPendingRecovery,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        ) { Text("Retry restoration") }
        state.isMissingCurrentMedia -> TextButton(
            onClick = viewModel::synchronize,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        ) { Text("Synchronize") }
    }
}

private fun CleanOperation.label(): String = when (this) {
    CleanOperation.RESUMING -> "Resuming session"
    CleanOperation.STARTING -> "Starting session"
    CleanOperation.SECURING_COPY -> "Securing and verifying a recoverable copy before deletion…"
    CleanOperation.WAITING_FOR_CONSENT -> "Android approval is required. No review decision has been saved yet."
    CleanOperation.SAVING_DECISION -> "Saving review decision…"
    CleanOperation.CHANGING_FAVORITE -> "Updating favorite…"
    CleanOperation.UNDOING -> "Restoring previous review position…"
    CleanOperation.RESTORING -> "Restoring original media…"
    CleanOperation.SYNCHRONIZING -> "Synchronizing with MediaStore…"
    CleanOperation.COMPLETING -> "Saving session summary…"
}

private fun cleanImageRequest(context: android.content.Context, item: MediaItem, size: Int): ImageRequest =
    ImageRequest.Builder(context)
        .data(item.uri)
        .decoderFactory(VideoFrameDecoder.Factory())
        .size(size)
        .crossfade(false)
        .build()
