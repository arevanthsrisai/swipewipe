package com.swipewipe.feature.albums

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.swipewipe.core.model.Album
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.ui.components.CatalogTopBar
import com.swipewipe.core.ui.components.EmptyState
import com.swipewipe.core.ui.components.SectionHeader
import com.swipewipe.core.ui.theme.MeasurementStyle
import com.swipewipe.core.ui.util.formatBytes

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun AlbumsScreen(
    viewModel: AlbumsViewModel,
    onOpenAlbum: (Album) -> Unit,
    onOpenCategory: (MediaCategory) -> Unit,
    modifier: Modifier = Modifier,
) {
    val albums by viewModel.albums.collectAsState()
    var managing by remember { mutableStateOf<Album?>(null) }
    val collections = listOf(
        Triple("Favorites", MediaCategory.FAVORITES, Icons.Filled.Favorite),
        Triple("Recently added", MediaCategory.RECENT, Icons.Filled.History),
        Triple("Camera", MediaCategory.CAMERA, Icons.Filled.CameraAlt),
        Triple("Screenshots", MediaCategory.SCREENSHOTS, Icons.Filled.Screenshot),
        Triple("Downloads", MediaCategory.DOWNLOADS, Icons.Filled.Download),
    )
    Scaffold(topBar = { CatalogTopBar("Albums") }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 8.dp),
            ) {
                items(collections) { (label, category, icon) ->
                    FilterChip(
                        selected = false,
                        onClick = { onOpenCategory(category) },
                        label = { Text(label) },
                        leadingIcon = { Icon(icon, contentDescription = null) },
                    )
                }
            }
            if (albums.isEmpty()) {
                EmptyState(Icons.Filled.Folder, "No folders yet", "Albums appear after your device media has been indexed.")
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(160.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(albums, key = { it.key }) { album ->
                        Column(
                            modifier = Modifier.combinedClickable(
                                onClick = { onOpenAlbum(album) },
                                onLongClick = { managing = album },
                            ),
                        ) {
                            Box(Modifier.fillMaxWidth().aspectRatio(1.2f).background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.medium)) {
                                if (album.coverUri != null) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(LocalContext.current)
                                            .data(album.coverUri)
                                            .decoderFactory(VideoFrameDecoder.Factory())
                                            .size(600).build(),
                                        contentDescription = "${album.name} album cover",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else Icon(Icons.Filled.Folder, contentDescription = null, modifier = Modifier.align(Alignment.Center))
                                if (album.protected) {
                                    Icon(
                                        Icons.Filled.Lock,
                                        contentDescription = "Protected album",
                                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            Text(album.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
                            Text(
                                "${album.itemCount} items · ${formatBytes(album.totalBytes)}${if (album.excluded) " · Excluded" else ""}",
                                style = MeasurementStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
    managing?.let { album ->
        ModalBottomSheet(onDismissRequest = { managing = null }) {
            Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
                SectionHeader(album.name)
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Protect album", style = MaterialTheme.typography.titleMedium)
                        Text("Prevent cleaning and recycle-bin actions", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = album.protected, onCheckedChange = {
                        viewModel.setProtected(album, it)
                        managing = null
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Exclude from gallery", style = MaterialTheme.typography.titleMedium)
                        Text("Hide this folder without deleting any media", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = album.excluded, onCheckedChange = {
                        viewModel.setExcluded(album, it)
                        managing = null
                    })
                }
            }
        }
    }
}
