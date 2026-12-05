package com.swipewipe.feature.gallery

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaSort
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.ui.components.CatalogTopBar
import com.swipewipe.core.ui.components.ConfirmDestructiveDialog
import com.swipewipe.core.ui.components.DateFolio
import com.swipewipe.core.ui.components.EmptyState
import com.swipewipe.core.ui.components.LoadingContactSheet
import com.swipewipe.core.ui.components.MediaThumbnail
import com.swipewipe.core.ui.components.SectionHeader
import com.swipewipe.core.ui.theme.LocalSpacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    viewModel: GalleryViewModel,
    onOpenViewer: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    title: String = "Gallery",
) {
    val query by viewModel.query.collectAsState()
    val columns by viewModel.gridColumns.collectAsState()
    val group by viewModel.timelineGroup.collectAsState()
    val selected by viewModel.selectedItems.collectAsState()
    val pendingConsents by viewModel.pendingConsents.collectAsState()
    val error by viewModel.error.collectAsState()
    val sync by viewModel.syncState.collectAsState()
    val media = viewModel.media.collectAsLazyPagingItems()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var showSort by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var pinchZoom by remember { mutableFloatStateOf(1f) }

    val consentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        viewModel.completeConsent(result.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(pendingConsents.firstOrNull()?.intentSender) {
        pendingConsents.firstOrNull()?.let { pending ->
            consentLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
        }
    }
    LaunchedEffect(error) {
        error?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeError()
        }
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
                        IconButton(onClick = viewModel::selectAll) {
                            Icon(Icons.Filled.SelectAll, contentDescription = "Select all media")
                        }
                        IconButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                type = "*/*"
                                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(selected.values.map { it.uri }))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, "Share media"))
                        }) { Icon(Icons.Filled.Share, contentDescription = "Share selected") }
                        IconButton(onClick = viewModel::favoriteSelected) { Icon(Icons.Filled.Favorite, contentDescription = "Favorite selected") }
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, contentDescription = "Move selected to recycle bin") }
                    },
                )
            } else {
                CatalogTopBar(
                    title = title,
                    subtitle = when {
                        sync.running -> "Indexing ${sync.indexedItems} items"
                        sync.indexedItems > 0 -> "${sync.indexedItems} items on this device"
                        else -> null
                    },
                    actions = {
                        IconButton(onClick = {
                            searchVisible = !searchVisible
                            if (!searchVisible) viewModel.setSearch("")
                        }) { Icon(if (searchVisible) Icons.Filled.Close else Icons.Filled.Search, contentDescription = if (searchVisible) "Close search" else "Search") }
                        IconButton(onClick = { showSort = true }) { Icon(Icons.Filled.Sort, contentDescription = "Sort and layout") }
                    },
                )
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (sync.running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (searchVisible) {
                TextField(
                    value = query.search,
                    onValueChange = viewModel::setSearch,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    placeholder = { Text("Search filenames") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                )
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 8.dp),
            ) {
                val filters = listOf(
                    Triple("All", MediaCategory.ALL, null),
                    Triple("Photos", MediaCategory.ALL, MediaType.PHOTO),
                    Triple("Videos", MediaCategory.ALL, MediaType.VIDEO),
                    Triple("Screenshots", MediaCategory.SCREENSHOTS, null),
                    Triple("Favorites", MediaCategory.FAVORITES, null),
                    Triple("Recent", MediaCategory.RECENT, null),
                    Triple("Large files", MediaCategory.LARGE_FILES, null),
                )
                items(filters) { (label, category, type) ->
                    FilterChip(
                        selected = query.category == category && query.type == type,
                        onClick = {
                            viewModel.setCategory(category)
                            viewModel.setType(type)
                        },
                        label = { Text(label) },
                    )
                }
            }
            Box(Modifier.fillMaxSize()) {
                when {
                    media.loadState.refresh is LoadState.Loading && media.itemCount == 0 ->
                        LoadingContactSheet(columns = columns)
                    media.loadState.refresh is LoadState.Error && media.itemCount == 0 -> EmptyState(
                        icon = Icons.Filled.PhotoLibrary,
                        title = "Gallery unavailable",
                        body = (media.loadState.refresh as LoadState.Error).error.message ?: "Media could not be read.",
                        actionLabel = "Retry",
                        onAction = media::refresh,
                    )
                    media.itemCount == 0 && media.loadState.refresh is LoadState.NotLoading -> EmptyState(
                        icon = Icons.Filled.PhotoLibrary,
                        title = if (query.search.isBlank()) "No media here" else "No matching media",
                        body = if (query.search.isBlank()) "New photos and videos will appear after Android grants access and indexing completes." else "Try another filename or clear a filter.",
                    )
                    else -> LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize().pointerInput(columns) {
                            detectTransformGestures { _, _, zoom, _ ->
                                if (zoom != 1f) {
                                    pinchZoom *= zoom
                                    when {
                                        pinchZoom > 1.35f -> {
                                            viewModel.setGridColumns(columns - 1)
                                            pinchZoom = 1f
                                        }
                                        pinchZoom < 0.74f -> {
                                            viewModel.setGridColumns(columns + 1)
                                            pinchZoom = 1f
                                        }
                                    }
                                }
                            }
                        },
                        contentPadding = PaddingValues(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(
                            count = media.itemCount,
                            key = media.itemKey { row ->
                                when (row) {
                                    is GalleryRow.Header -> "header:${row.id}"
                                    is GalleryRow.Entry -> "media:${row.item.key}"
                                }
                            },
                            contentType = { index -> media[index]?.let { if (it is GalleryRow.Header) "header" else "media" } },
                            span = { index -> if (media[index] is GalleryRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                        ) { index ->
                            when (val row = media[index]) {
                                is GalleryRow.Header -> DateFolio(row.title)
                                is GalleryRow.Entry -> MediaThumbnail(
                                    item = row.item,
                                    selected = selected.containsKey(row.item.key),
                                    onClick = {
                                        if (selected.isNotEmpty()) viewModel.toggleSelection(row.item) else onOpenViewer(row.item)
                                    },
                                    onLongClick = { viewModel.toggleSelection(row.item) },
                                )
                                null -> Unit
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSort) {
        ModalBottomSheet(onDismissRequest = { showSort = false }) {
            Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
                SectionHeader("Sort media")
                val sorts = listOf(
                    MediaSort.DATE_NEWEST to "Newest first",
                    MediaSort.DATE_OLDEST to "Oldest first",
                    MediaSort.NAME_ASCENDING to "Name A–Z",
                    MediaSort.NAME_DESCENDING to "Name Z–A",
                    MediaSort.SIZE_LARGEST to "Largest first",
                    MediaSort.SIZE_SMALLEST to "Smallest first",
                    MediaSort.DURATION_LONGEST to "Longest videos",
                    MediaSort.MEDIA_TYPE to "Media type",
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(sorts) { (sort, label) ->
                        FilterChip(selected = query.sort == sort, onClick = { viewModel.setSort(sort) }, label = { Text(label) })
                    }
                }
                SectionHeader("Timeline")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(TimelineGroup.entries) { option ->
                        FilterChip(selected = group == option, onClick = { viewModel.setTimelineGroup(option) }, label = { Text(option.name.lowercase().replaceFirstChar { it.uppercase() }) })
                    }
                }
                SectionHeader("Grid density", trailing = { Text("$columns columns", style = MaterialTheme.typography.labelLarge) })
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items((2..6).toList()) { count ->
                        FilterChip(selected = columns == count, onClick = { viewModel.setGridColumns(count) }, label = { Text("$count") }, leadingIcon = { Icon(Icons.Filled.GridView, contentDescription = null) })
                    }
                }
                TextButton(onClick = { showSort = false }, modifier = Modifier.padding(top = 16.dp)) { Text("Done") }
            }
        }
    }

    if (confirmDelete) {
        ConfirmDestructiveDialog(
            title = "Move ${selected.size} items to Recycle Bin?",
            message = "Each item is copied and verified before Android removes the original. Nothing is permanently deleted by this action.",
            confirmLabel = "Move to bin",
            onConfirm = viewModel::deleteSelected,
            onDismiss = { confirmDelete = false },
        )
    }
}
