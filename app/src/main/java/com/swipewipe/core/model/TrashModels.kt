package com.swipewipe.core.model

import android.content.IntentSender
import android.net.Uri

/** States are durable so every interruption has a safe, explicit recovery path. */
enum class TrashState {
    SECURING,
    PENDING_ORIGINAL_REMOVAL,
    IN_BIN,
    RESTORING,
    PURGING,
}

data class TrashItem(
    val id: String,
    val mediaKey: String,
    val sessionId: String?,
    val originalUri: Uri,
    val originalVolume: String,
    val originalMediaId: Long,
    val originalDisplayName: String,
    val originalRelativePath: String,
    val storedFilePath: String,
    val mimeType: String,
    val type: MediaType,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long?,
    val dateTakenMillis: Long?,
    val sourceModifiedSeconds: Long = 0L,
    val sourceIsFavorite: Boolean = false,
    val deletedAtMillis: Long,
    val expiresAtMillis: Long?,
    val sha256: String,
    val state: TrashState,
    val restoredUri: Uri?,
    val lastError: String?,
) {
    val previewUri: Uri get() = Uri.parse("file://$storedFilePath")
}

data class PendingConsent(
    val intentSender: IntentSender,
    val trashId: String? = null,
    val trashIds: List<String>? = null,
)

sealed interface TrashPreparation {
    val trashId: String

    data class Ready(
        override val trashId: String,
        val consentIntentSender: IntentSender?,
    ) : TrashPreparation
}

sealed interface MediaOperationResult {
    data object Success : MediaOperationResult
    data class NeedsConsent(val intentSender: IntentSender) : MediaOperationResult
    data class Failure(val message: String, val cause: Throwable? = null) : MediaOperationResult
}

data class RestoreResult(
    val trashId: String,
    val restoredUri: Uri,
    val restoredMediaKey: String,
    val restoredToOriginalLocation: Boolean,
)

data class ReclaimedStorage(
    val bytes: Long,
    val items: Int,
)
