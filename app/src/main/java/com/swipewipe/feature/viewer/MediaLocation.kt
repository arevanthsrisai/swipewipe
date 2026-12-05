package com.swipewipe.feature.viewer

import android.content.Context
import android.media.ExifInterface
import android.provider.MediaStore
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

suspend fun readMediaLocation(context: Context, item: MediaItem): Pair<Double, Double>? = withContext(Dispatchers.IO) {
    if (item.type != MediaType.PHOTO) return@withContext null
    runCatching {
        val original = MediaStore.setRequireOriginal(item.uri)
        context.contentResolver.openInputStream(original)?.use { input ->
            val coordinates = FloatArray(2)
            if (ExifInterface(input).getLatLong(coordinates)) {
                coordinates[0].toDouble() to coordinates[1].toDouble()
            } else null
        }
    }.getOrNull()
}
