package com.swipewipe.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.swipewipe.core.ui.theme.LocalReviewColors

enum class ReviewMark { KEEP, DELETE, FAVORITE }

@Composable
fun ReviewStamp(mark: ReviewMark, modifier: Modifier = Modifier) {
    val review = LocalReviewColors.current
    val (label, icon, color, onColor) = when (mark) {
        ReviewMark.KEEP -> StampValues("KEEP", Icons.Filled.Check, review.keep, review.onKeep)
        ReviewMark.DELETE -> StampValues("DELETE", Icons.Filled.Close, review.delete, review.onDelete)
        ReviewMark.FAVORITE -> StampValues("FAVORITE", Icons.Filled.Favorite, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
    }
    Surface(modifier = modifier, color = color, shape = MaterialTheme.shapes.small) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = onColor)
            Text(label, color = onColor, style = MaterialTheme.typography.labelLarge)
        }
    }
}

private data class StampValues(
    val label: String,
    val icon: ImageVector,
    val color: Color,
    val onColor: Color,
)

@Composable
fun LabeledReviewAction(
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(56.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                .semantics { contentDescription = label },
        ) {
            Icon(icon, contentDescription = null, tint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.defaultMinSize(minHeight = 20.dp))
    }
}
