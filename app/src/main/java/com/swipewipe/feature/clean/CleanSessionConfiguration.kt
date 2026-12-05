package com.swipewipe.feature.clean

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.swipewipe.core.model.Album
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.ReviewFilter
import com.swipewipe.core.model.ReviewOrder
import com.swipewipe.core.model.ReviewSessionConfig
import com.swipewipe.core.ui.theme.MeasurementStyle
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

private const val DEFAULT_LARGE_FILE_MB = 100L

enum class CleanSource(val label: String, val description: String) {
    ALL("All gallery", "Photos and videos from every available album"),
    PHOTOS("Photos", "Still images only"),
    VIDEOS("Videos", "Video files only"),
    SCREENSHOTS("Screenshots", "Images detected in screenshot albums and paths"),
    LARGE_FILES("Large files", "Photos and videos at or above your size threshold"),
}

data class CleanSessionOptions(
    val source: CleanSource = CleanSource.ALL,
    val albumKey: String? = null,
    val startDate: String = "",
    val endDate: String = "",
    val minimumSizeMb: String = DEFAULT_LARGE_FILE_MB.toString(),
    val unreviewedOnly: Boolean = true,
    val order: ReviewOrder = ReviewOrder.REVERSE_CHRONOLOGICAL,
) {
    fun toConfig(zoneId: ZoneId = ZoneId.systemDefault()): ReviewSessionConfig {
        val start = parseDate(startDate, "Start date")?.atStartOfDay(zoneId)?.toEpochSecond()
        val end = parseDate(endDate, "End date")?.atTime(LocalTime.MAX)?.atZone(zoneId)?.toEpochSecond()
        require(start == null || end == null || start <= end) { "Start date must be before or equal to end date" }
        val minimumBytes = if (source == CleanSource.LARGE_FILES) {
            val megabytes = minimumSizeMb.toLongOrNull()
                ?: throw IllegalArgumentException("Enter a whole-number minimum size in MB")
            require(megabytes in 1L..1_048_576L) { "Minimum size must be between 1 MB and 1 PB" }
            megabytes * 1024L * 1024L
        } else null
        val category = when (source) {
            CleanSource.SCREENSHOTS -> MediaCategory.SCREENSHOTS
            // A custom threshold is expressed by minimumSizeBytes; applying LARGE_FILES as
            // well would incorrectly force the repository's fixed 100 MB category threshold.
            CleanSource.LARGE_FILES -> MediaCategory.ALL
            else -> MediaCategory.ALL
        }
        val type = when (source) {
            CleanSource.PHOTOS, CleanSource.SCREENSHOTS -> MediaType.PHOTO
            CleanSource.VIDEOS -> MediaType.VIDEO
            else -> null
        }
        return ReviewSessionConfig(
            filter = ReviewFilter(
                category = category,
                type = type,
                bucketKey = albumKey,
                startDateSeconds = start,
                endDateSeconds = end,
                minimumSizeBytes = minimumBytes,
                unreviewedOnly = unreviewedOnly,
            ),
            order = order,
            randomSeed = System.currentTimeMillis(),
        )
    }

    companion object {
        fun fromConfig(config: ReviewSessionConfig?, zoneId: ZoneId = ZoneId.systemDefault()): CleanSessionOptions {
            config ?: return CleanSessionOptions()
            val filter = config.filter
            val source = when {
                filter.category == MediaCategory.SCREENSHOTS -> CleanSource.SCREENSHOTS
                filter.category == MediaCategory.LARGE_FILES || filter.minimumSizeBytes != null -> CleanSource.LARGE_FILES
                filter.type == MediaType.PHOTO -> CleanSource.PHOTOS
                filter.type == MediaType.VIDEO -> CleanSource.VIDEOS
                else -> CleanSource.ALL
            }
            return CleanSessionOptions(
                source = source,
                albumKey = filter.bucketKey,
                startDate = filter.startDateSeconds?.toDateString(zoneId).orEmpty(),
                endDate = filter.endDateSeconds?.toDateString(zoneId).orEmpty(),
                minimumSizeMb = ((filter.minimumSizeBytes ?: DEFAULT_LARGE_FILE_MB * 1024L * 1024L) /
                    (1024L * 1024L)).coerceAtLeast(1L).toString(),
                unreviewedOnly = filter.unreviewedOnly,
                order = config.order,
            )
        }
    }
}

@Composable
fun CleanSessionConfiguration(
    initialConfig: ReviewSessionConfig?,
    albums: List<Album>,
    starting: Boolean,
    onStart: (ReviewSessionConfig) -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
) {
    var options by remember(initialConfig) { mutableStateOf(CleanSessionOptions.fromConfig(initialConfig)) }
    var validationError by remember { mutableStateOf<String?>(null) }
    val availableAlbums = remember(albums) { albums.filterNot { it.excluded || it.protected } }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(Modifier.padding(top = 20.dp)) {
                Text("Set the review field", style = MaterialTheme.typography.headlineLarge)
                Text(
                    "Build a resumable queue from media on this device. Deletion always moves through the recoverable recycle bin.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        if (starting) {
            item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
        }
        item {
            ConfigSection(title = "SOURCE", description = "Choose one media set") {
                Column(Modifier.selectableGroup()) {
                    CleanSource.entries.forEach { source ->
                        ChoiceRow(
                            selected = options.source == source,
                            title = source.label,
                            description = source.description,
                            onClick = { options = options.copy(source = source) },
                        )
                    }
                }
            }
        }
        item {
            ConfigSection(title = "ALBUM", description = "Optionally narrow the source to one album") {
                AlbumSelector(
                    albums = availableAlbums,
                    selectedKey = options.albumKey,
                    onSelected = { options = options.copy(albumKey = it) },
                )
            }
        }
        item {
            ConfigSection(title = "DATE ADDED", description = "Inclusive local dates in YYYY-MM-DD format") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = options.startDate,
                        onValueChange = { options = options.copy(startDate = it.filter(Char::isDigitOrDash).take(10)) },
                        label = { Text("From") },
                        placeholder = { Text("2025-01-31") },
                        supportingText = { Text("Optional") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = options.endDate,
                        onValueChange = { options = options.copy(endDate = it.filter(Char::isDigitOrDash).take(10)) },
                        label = { Text("To") },
                        placeholder = { Text("2026-12-31") },
                        supportingText = { Text("Optional") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        if (options.source == CleanSource.LARGE_FILES) {
            item {
                OutlinedTextField(
                    value = options.minimumSizeMb,
                    onValueChange = { options = options.copy(minimumSizeMb = it.filter(Char::isDigit).take(7)) },
                    label = { Text("Minimum file size (MB)") },
                    supportingText = { Text("The default is 100 MB") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Unreviewed items only", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Modified files become eligible again even if previously reviewed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = options.unreviewedOnly,
                    onCheckedChange = { options = options.copy(unreviewedOnly = it) },
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                )
            }
        }
        item {
            ConfigSection(title = "ORDER", description = "The queue remains stable across process restarts") {
                Column(Modifier.selectableGroup()) {
                    ReviewOrder.entries.forEach { order ->
                        ChoiceRow(
                            selected = options.order == order,
                            title = order.cleanLabel(),
                            description = null,
                            onClick = { options = options.copy(order = order) },
                        )
                    }
                }
            }
        }
        validationError?.let { message ->
            item {
                Text(
                    message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        item {
            Column(Modifier.padding(bottom = 24.dp)) {
                Button(
                    onClick = {
                        try {
                            val config = options.toConfig()
                            validationError = null
                            onStart(config)
                        } catch (error: IllegalArgumentException) {
                            validationError = error.message ?: "Check the session filters"
                        } catch (error: DateTimeParseException) {
                            validationError = error.message ?: "Use dates in YYYY-MM-DD format"
                        }
                    },
                    enabled = !starting,
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp),
                ) { Text(if (starting) "Building queue…" else "Start cleaning") }
                if (onCancel != null) {
                    TextButton(
                        onClick = onCancel,
                        enabled = !starting,
                        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
                    ) { Text("Return to current session") }
                }
            }
        }
    }
}

@Composable
private fun ConfigSection(
    title: String,
    description: String,
    content: @Composable () -> Unit,
) {
    Column {
        Text(title, style = MeasurementStyle, color = MaterialTheme.colorScheme.primary)
        Text(
            description,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
        )
        content()
        HorizontalDivider(modifier = Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun ChoiceRow(selected: Boolean, title: String, description: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AlbumSelector(albums: List<Album>, selectedKey: String?, onSelected: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selected = albums.firstOrNull { it.key == selectedKey }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 52.dp),
        ) {
            Text(
                selected?.let { "${it.name} · ${it.itemCount} items" } ?: "All available albums",
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("All available albums") },
                leadingIcon = if (selectedKey == null) {
                    { Icon(Icons.Filled.Check, contentDescription = null) }
                } else null,
                onClick = {
                    onSelected(null)
                    expanded = false
                },
            )
            albums.forEach { album ->
                DropdownMenuItem(
                    text = { Text("${album.name} · ${album.itemCount} items") },
                    leadingIcon = if (selectedKey == album.key) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else null,
                    onClick = {
                        onSelected(album.key)
                        expanded = false
                    },
                )
            }
        }
    }
}

private fun ReviewOrder.cleanLabel(): String = when (this) {
    ReviewOrder.CHRONOLOGICAL -> "Chronological · oldest first"
    ReviewOrder.REVERSE_CHRONOLOGICAL -> "Reverse chronological · newest first"
    ReviewOrder.RANDOM -> "Random · stable seed for this session"
    ReviewOrder.LARGEST_FIRST -> "Largest files first"
}

private fun parseDate(value: String, label: String): LocalDate? {
    if (value.isBlank()) return null
    return try {
        LocalDate.parse(value)
    } catch (error: DateTimeParseException) {
        throw IllegalArgumentException("$label must be a real date in YYYY-MM-DD format", error)
    }
}

private fun Long.toDateString(zoneId: ZoneId): String =
    Instant.ofEpochSecond(this).atZone(zoneId).toLocalDate().toString()

private fun Char.isDigitOrDash(): Boolean = isDigit() || this == '-'
