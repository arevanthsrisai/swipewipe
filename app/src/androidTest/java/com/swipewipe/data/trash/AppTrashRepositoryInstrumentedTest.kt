package com.swipewipe.data.trash

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.datastore.SettingsDataStore
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.TrashItem
import com.swipewipe.core.model.TrashState
import com.swipewipe.core.model.mediaKey
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppTrashRepositoryInstrumentedTest {
    private lateinit var context: Context
    private lateinit var database: SwipeWipeDatabase
    private lateinit var repository: AppTrashRepository
    private val createdUris = mutableSetOf<Uri>()
    private val stagedIds = mutableSetOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, SwipeWipeDatabase::class.java)
            .allowMainThreadQueries().build()
        repository = AppTrashRepository(context, database, SettingsDataStore(context))
    }

    @After
    fun tearDown() = runTest {
        stagedIds.forEach { id ->
            val row = database.trashDao().get(id)
            row?.restoredUri?.let { createdUris += Uri.parse(it) }
            if (row?.state == TrashState.RESTORING) runCatching { repository.finalizeRestore(id) }
            runCatching { repository.cancelStaged(id) }
            runCatching { repository.permanentlyDelete(listOf(id)) }
        }
        createdUris.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        database.close()
    }

    @Test
    fun deleteRestoreAndPurgeUseVerifiedRealMediaStoreFiles() = runTest {
        val payload = ByteArray(384 * 1024) { (it % 251).toByte() }
        val (item, original) = insertMedia(payload, "restore_cycle")
        val staged = repository.stage(item)
        stagedIds += staged.id
        val prepared = repository.secureCopy(staged.id)
        assertNull("App-owned test media should not need system consent", prepared.consentIntentSender)
        assertFalse(uriExists(original))
        val inBin = database.trashDao().get(staged.id)!!
        assertEquals(TrashState.IN_BIN, inBin.state)
        assertTrue(File(inBin.storedFilePath).isFile)
        assertEquals(payload.size.toLong(), inBin.sizeBytes)

        val restored = repository.restore(staged.id)
        createdUris += restored.restoredUri
        assertEquals(mediaKey(MediaStore.VOLUME_EXTERNAL_PRIMARY, ContentUris.parseId(restored.restoredUri)), restored.restoredMediaKey)
        assertArrayEquals(payload, context.contentResolver.openInputStream(restored.restoredUri)!!.use { it.readBytes() })
        val restoring = database.trashDao().get(staged.id)!!
        assertEquals(TrashState.RESTORING, restoring.state)
        assertEquals(restored.restoredUri.toString(), restoring.restoredUri)
        assertTrue(File(restoring.storedFilePath).isFile)

        repository.finalizeRestore(staged.id)
        assertNull(database.trashDao().get(staged.id))
        assertFalse(File(restoring.storedFilePath).exists())
        assertTrue(uriExists(restored.restoredUri))
        assertTrue(repository.binItems().isEmpty())
        stagedIds -= staged.id

        val second = repository.stage(item.copy(
            id = 999,
            key = "external_primary:999",
            uri = restored.restoredUri,
            displayName = "purge_cycle.jpg",
        ))
        stagedIds += second.id
        repository.secureCopy(second.id)
        val reclaimed = repository.permanentlyDelete(listOf(second.id))
        assertEquals(payload.size.toLong(), reclaimed.bytes)
        assertEquals(1, reclaimed.items)
        assertFalse(File(second.storedFilePath).exists())
        stagedIds -= second.id
    }

    @Test
    fun rootRestoreIsIdempotentEvenAfterBackupCleanup() = runTest {
        val payload = ByteArray(96 * 1024) { (it % 31).toByte() }
        val modifiedSeconds = 1_720_000_123L
        // A permitted DCIM fixture: the fixture insert itself must succeed on all supported
        // Android versions; only the trash row pretends the original lived at the volume root.
        val (item, _) = insertMedia(
            payload = payload,
            name = "root_restore",
            relativePath = "DCIM/SwipeWipeTest/",
            modifiedSeconds = modifiedSeconds,
            favorite = true,
        )
        val staged = repository.stage(item)
        stagedIds += staged.id
        // Inject root metadata to exercise restoration independently of the fixture's insert location.
        database.trashDao().upsert(database.trashDao().get(staged.id)!!.copy(originalRelativePath = "/"))
        assertEquals(modifiedSeconds, staged.sourceModifiedSeconds)
        assertTrue(staged.sourceIsFavorite)
        repository.secureCopy(staged.id)

        val first = repository.restore(staged.id)
        createdUris += first.restoredUri
        // Android rejects RELATIVE_PATH "/" inserts, so restoration falls back to Pictures/.
        assertEquals("Pictures/", relativePathOf(first.restoredUri))
        assertEquals(mediaKey(MediaStore.VOLUME_EXTERNAL_PRIMARY, ContentUris.parseId(first.restoredUri)), first.restoredMediaKey)
        assertFalse(first.restoredToOriginalLocation)
        val row = database.trashDao().get(staged.id)!!
        assertEquals(TrashState.RESTORING, row.state)
        assertNull(row.lastError)
        assertTrue(File(row.storedFilePath).isFile)

        // Simulate a crash after backup deletion but before the restoring row was removed.
        assertTrue(File(row.storedFilePath).delete())
        val second = repository.restore(staged.id)
        assertEquals(first, second)
        assertEquals(1, mediaItemsNamed(item.displayName))
        assertArrayEquals(payload, context.contentResolver.openInputStream(second.restoredUri)!!.use { it.readBytes() })

        repository.finalizeRestore(staged.id)
        assertNull(database.trashDao().get(staged.id))
        assertTrue(uriExists(first.restoredUri))
        stagedIds -= staged.id
    }

    @Test
    fun changedPendingOriginalIsNeverDeleted() = runTest {
        val originalPayload = ByteArray(64 * 1024) { 7 }
        val replacementPayload = ByteArray(64 * 1024) { 9 }
        val (item, original) = insertMedia(originalPayload, "changed_pending")
        val staged = stageVerifiedPending(item, originalPayload)
        writeMedia(original, replacementPayload)

        val error = runCatching { repository.secureCopy(staged.id) }.exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(error!!.message!!.contains("changed"))
        assertTrue(uriExists(original))
        assertArrayEquals(replacementPayload, context.contentResolver.openInputStream(original)!!.use { it.readBytes() })
        assertArrayEquals(originalPayload, File(staged.storedFilePath).readBytes())
        assertEquals(TrashState.PENDING_ORIGINAL_REMOVAL, database.trashDao().get(staged.id)!!.state)

        repository.cancelStaged(staged.id)
        assertTrue(uriExists(original))
        stagedIds -= staged.id
    }

    @Test
    fun approvalRetriesDeletionAndRejectedApprovalKeepsMissingOriginalBackup() = runTest {
        val payload = ByteArray(48 * 1024) { 11 }
        val (item, original) = insertMedia(payload, "approval_retry")
        val staged = stageVerifiedPending(item, payload)

        repository.completeOriginalRemoval(staged.id, true)
        assertFalse(uriExists(original))
        assertEquals(TrashState.IN_BIN, database.trashDao().get(staged.id)!!.state)
        assertTrue(File(staged.storedFilePath).isFile)
        repository.permanentlyDelete(listOf(staged.id))
        stagedIds -= staged.id

        val (missingItem, missingOriginal) = insertMedia(payload, "approval_rejected")
        val missingStaged = stageVerifiedPending(missingItem, payload)
        assertTrue(context.contentResolver.delete(missingOriginal, null, null) > 0)
        assertFalse(uriExists(missingOriginal))

        val error = runCatching { repository.completeOriginalRemoval(missingStaged.id, false) }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(File(missingStaged.storedFilePath).isFile)
        assertEquals(TrashState.PENDING_ORIGINAL_REMOVAL, database.trashDao().get(missingStaged.id)!!.state)

        val restored = repository.restore(missingStaged.id)
        createdUris += restored.restoredUri
        repository.finalizeRestore(missingStaged.id)
        assertArrayEquals(payload, context.contentResolver.openInputStream(restored.restoredUri)!!.use { it.readBytes() })
        stagedIds -= missingStaged.id
    }

    @Test
    fun restoreRejectsTraversalSegmentsButAllowsDotsInsideNames() = runTest {
        val payload = ByteArray(32 * 1024) { 5 }
        val (unsafeItem, _) = insertMedia(payload, "unsafe_path")
        val unsafe = repository.stage(unsafeItem.copy(relativePath = "DCIM/../Pictures/"))
        stagedIds += unsafe.id
        repository.secureCopy(unsafe.id)

        val error = runCatching { repository.restore(unsafe.id) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        val unsafeRow = database.trashDao().get(unsafe.id)!!
        assertEquals(TrashState.IN_BIN, unsafeRow.state)
        assertTrue(File(unsafeRow.storedFilePath).isFile)
        repository.permanentlyDelete(listOf(unsafe.id))
        stagedIds -= unsafe.id

        val (safeItem, _) = insertMedia(payload, "dotted_path", relativePath = "DCIM/SwipeWipe..Test/")
        val safe = repository.stage(safeItem)
        stagedIds += safe.id
        repository.secureCopy(safe.id)
        val restored = repository.restore(safe.id)
        createdUris += restored.restoredUri
        assertTrue(restored.restoredToOriginalLocation)
        repository.finalizeRestore(safe.id)
        stagedIds -= safe.id
    }

    @Test
    fun interruptedCopyNeverRemovesOriginal() = runTest {
        val payload = ByteArray(64 * 1024) { 7 }
        val (item, original) = insertMedia(payload, "interrupted")
        val staged = repository.stage(item)
        stagedIds += staged.id
        val part = File(staged.storedFilePath + ".part")
        part.writeBytes(ByteArray(100) { 1 })
        repository.reconcileInterruptedOperations()
        assertFalse(part.exists())
        assertTrue(uriExists(original))
        repository.cancelStaged(staged.id)
        assertTrue(uriExists(original))
        assertNull(database.trashDao().get(staged.id))
        stagedIds -= staged.id
    }

    private suspend fun stageVerifiedPending(item: MediaItem, payload: ByteArray): TrashItem {
        val staged = repository.stage(item)
        stagedIds += staged.id
        val backup = File(staged.storedFilePath)
        backup.writeBytes(payload)
        database.trashDao().upsert(database.trashDao().get(staged.id)!!.copy(
            sizeBytes = payload.size.toLong(),
            sha256 = sha256(payload),
            state = TrashState.PENDING_ORIGINAL_REMOVAL,
        ))
        return staged
    }

    private fun insertMedia(
        payload: ByteArray,
        name: String,
        relativePath: String = "DCIM/SwipeWipeTest/",
        modifiedSeconds: Long = System.currentTimeMillis() / 1000,
        favorite: Boolean = false,
    ): Pair<MediaItem, Uri> {
        val displayName = "${name}_${System.nanoTime()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values,
        )!!
        createdUris += uri
        writeMedia(uri, payload)
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        assertTrue(context.contentResolver.update(uri, values, null, null) > 0)
        val id = ContentUris.parseId(uri)
        val item = MediaItem(
            key = mediaKey(MediaStore.VOLUME_EXTERNAL_PRIMARY, id), id = id, volumeName = MediaStore.VOLUME_EXTERNAL_PRIMARY,
            uri = uri, type = MediaType.PHOTO, displayName = displayName, mimeType = "image/jpeg",
            sizeBytes = payload.size.toLong(), dateAddedSeconds = System.currentTimeMillis() / 1000,
            dateModifiedSeconds = modifiedSeconds, dateTakenMillis = null,
            width = 100, height = 100, durationMs = null, orientation = 0, bucketId = 42,
            bucketKey = "test-bucket", bucketName = "SwipeWipeTest", relativePath = relativePath,
            isFavorite = favorite, latitude = null, longitude = null, generation = 1,
        )
        return item to uri
    }

    private fun writeMedia(uri: Uri, payload: ByteArray) {
        context.contentResolver.openFileDescriptor(uri, "rwt")!!.use { descriptor ->
            FileOutputStream(descriptor.fileDescriptor).use {
                it.write(payload)
                it.flush()
                it.fd.sync()
            }
        }
    }

    private fun relativePathOf(uri: Uri): String? = context.contentResolver.query(
        uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, null,
    )?.use {
        if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
    }

    private fun mediaItemsNamed(displayName: String): Int = context.contentResolver.query(
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
        arrayOf(MediaStore.MediaColumns._ID),
        "${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
        arrayOf(displayName), null,
    )?.use { it.count } ?: 0

    private fun uriExists(uri: Uri): Boolean = context.contentResolver.query(
        uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null,
    )?.use { it.moveToFirst() } == true

    private fun sha256(payload: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(payload).joinToString("") { "%02x".format(it) }
}
