package com.swipewipe.data.analysis

import android.content.Context
import com.swipewipe.core.database.SwipeWipeDatabase
import com.swipewipe.core.database.toDomain
import com.swipewipe.core.database.toEntity
import com.swipewipe.core.model.AnalysisProgress
import com.swipewipe.core.model.DuplicateGroup
import com.swipewipe.core.model.MediaAnalysis
import com.swipewipe.core.model.MediaCategory
import com.swipewipe.core.model.MediaItem
import com.swipewipe.core.model.MediaQuery
import com.swipewipe.core.model.MediaType
import com.swipewipe.core.model.SmartCategory
import com.swipewipe.domain.repository.AnalysisRepository
import com.swipewipe.domain.repository.MediaRepository
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class LocalAnalysisRepository(
    private val context: Context,
    private val database: SwipeWipeDatabase,
    private val mediaRepository: MediaRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AnalysisRepository {
    private val analysisDao = database.analysisDao()
    private val analysisMutex = Mutex()
    private val _progress = MutableStateFlow(AnalysisProgress())
    override val progress = _progress.asStateFlow()

    override fun observeGroups(category: SmartCategory): Flow<List<DuplicateGroup>> =
        analysisDao.observeAll().debounce(350).mapLatest { buildGroups(category) }.flowOn(ioDispatcher)

    override suspend fun analyzeLibrary() = withContext(ioDispatcher) {
        analysisMutex.withLock {
            val items = mediaRepository.media(MediaQuery(sort = com.swipewipe.core.model.MediaSort.DATE_OLDEST))
            val existing = analysisDao.all().associateBy { it.mediaKey }
            val sameSizeCandidates = items.filter { it.sizeBytes > 0 }.groupBy { it.sizeBytes }.filterValues { it.size > 1 }.flatMap { it.value }.mapTo(HashSet()) { it.key }
            _progress.value = AnalysisProgress(running = true, total = items.size)
            val batch = mutableListOf<MediaAnalysis>()
            try {
                items.forEachIndexed { index, item ->
                    val previous = existing[item.key]
                    val fresh = previous?.sourceModifiedSeconds == item.dateModifiedSeconds
                    val needsExact = item.key in sameSizeCandidates
                    if (fresh && (!needsExact || previous?.exactSha256 != null) && (item.type == MediaType.VIDEO || previous?.perceptualHash != null)) {
                        _progress.value = _progress.value.copy(analyzed = index + 1)
                        return@forEachIndexed
                    }
                    var exact = previous?.exactSha256
                    if (needsExact && (!fresh || exact == null)) exact = sha256(item)
                    var analyzed = previous?.toDomain()
                    if (item.type == MediaType.PHOTO && (!fresh || analyzed?.perceptualHash == null)) {
                        val result = ImageAnalysis.analyze(context, item.uri, item.width.toLong() * item.height)
                        analyzed = MediaAnalysis(
                            mediaKey = item.key,
                            exactSha256 = exact,
                            perceptualHash = result.perceptualHash,
                            averageHash = result.averageHash,
                            blurScore = result.blurScore,
                            qualityScore = result.qualityScore,
                            burstGroup = previous?.burstGroup,
                            analyzedAtMillis = System.currentTimeMillis(),
                            sourceModifiedSeconds = item.dateModifiedSeconds,
                        )
                    } else {
                        analyzed = (analyzed ?: MediaAnalysis(
                            mediaKey = item.key, exactSha256 = null, perceptualHash = null,
                            averageHash = null, blurScore = null, qualityScore = null,
                            burstGroup = null, analyzedAtMillis = 0, sourceModifiedSeconds = item.dateModifiedSeconds,
                        )).copy(exactSha256 = exact, analyzedAtMillis = System.currentTimeMillis())
                    }
                    batch += analyzed
                    if (batch.size >= 40) {
                        analysisDao.upsert(batch.map { it.toEntity() })
                        batch.clear()
                    }
                    _progress.value = _progress.value.copy(analyzed = index + 1)
                }
                if (batch.isNotEmpty()) analysisDao.upsert(batch.map { it.toEntity() })
                applyBurstGroups(items)
                _progress.value = _progress.value.copy(running = false, analyzed = items.size, error = null)
            } catch (cancelled: CancellationException) {
                _progress.value = _progress.value.copy(running = false)
                throw cancelled
            } catch (error: Exception) {
                if (batch.isNotEmpty()) analysisDao.upsert(batch.map { it.toEntity() })
                _progress.value = _progress.value.copy(running = false, error = error.message ?: "Analysis failed")
            }
        }
    }

    private suspend fun applyBurstGroups(items: List<MediaItem>) {
        val analyses = analysisDao.all().associate { it.mediaKey to it.toDomain() }.toMutableMap()
        val updates = mutableListOf<MediaAnalysis>()
        items.filter { it.type == MediaType.PHOTO }
            .groupBy { it.bucketKey to burstBase(it.displayName) }
            .filterKeys { it.second.length >= 3 }
            .forEach { (groupKey, photos) ->
                var cluster = mutableListOf<MediaItem>()
                fun commitCluster() {
                    if (cluster.size < 2) return
                    val id = "${groupKey.first}:${cluster.first().key}:burst"
                    cluster.forEach { photo ->
                        analyses[photo.key]?.let { current ->
                            if (current.burstGroup != id) {
                                val updated = current.copy(burstGroup = id)
                                analyses[photo.key] = updated
                                updates += updated
                            }
                        }
                    }
                }
                photos.sortedBy { it.dateTakenMillis ?: it.dateAddedSeconds * 1000 }.forEach { photo ->
                    val time = photo.dateTakenMillis ?: photo.dateAddedSeconds * 1000
                    val previousTime = cluster.lastOrNull()?.let { it.dateTakenMillis ?: it.dateAddedSeconds * 1000 }
                    if (previousTime != null && time - previousTime > 3_000) {
                        commitCluster()
                        cluster = mutableListOf()
                    }
                    cluster += photo
                }
                commitCluster()
            }
        if (updates.isNotEmpty()) updates.chunked(100).forEach { analysisDao.upsert(it.map(MediaAnalysis::toEntity)) }
    }

    private suspend fun buildGroups(category: SmartCategory): List<DuplicateGroup> {
        val items = mediaRepository.media(MediaQuery())
        val analyses = analysisDao.all().associate { it.mediaKey to it.toDomain() }
        if (category == SmartCategory.UNREVIEWED) {
            return singletons(mediaRepository.media(MediaQuery(category = MediaCategory.UNREVIEWED, includeReviewed = false)), category)
        }
        return when (category) {
            SmartCategory.EXACT_DUPLICATES -> analyses.values.filter { !it.exactSha256.isNullOrBlank() }
                .groupBy { it.exactSha256!! }.values.filter { it.size > 1 }
                .mapNotNull { group -> recommendedGroup("exact:${group.first().exactSha256}", category, group.mapNotNull { analysesItem -> items.find { it.key == analysesItem.mediaKey } }, analyses) }
            SmartCategory.VISUALLY_SIMILAR -> similarGroups(items, analyses)
            SmartCategory.BURSTS -> analyses.values.filter { !it.burstGroup.isNullOrBlank() }.groupBy { it.burstGroup!! }
                .values.filter { it.size > 1 }.mapNotNull { group ->
                    recommendedGroup("burst:${group.first().burstGroup}", category, group.mapNotNull { entry -> items.find { it.key == entry.mediaKey } }, analyses)
                }
            SmartCategory.BLURRY -> singletons(items.filter { (analyses[it.key]?.blurScore ?: Double.MAX_VALUE) < 45.0 }, category)
            SmartCategory.SCREENSHOTS -> singletons(items.filter { it.isScreenshot() }, category)
            SmartCategory.LARGE_VIDEOS -> singletons(items.filter { it.type == MediaType.VIDEO && it.sizeBytes >= 100L * 1024L * 1024L }, category)
            SmartCategory.OLD_DOWNLOADS -> singletons(items.filter { it.isDownload() && it.ageMillis() > TimeUnit.DAYS.toMillis(90) }, category)
            SmartCategory.OLD_SCREEN_RECORDINGS -> singletons(items.filter { it.isScreenRecording() && it.ageMillis() > TimeUnit.DAYS.toMillis(30) }, category)
            SmartCategory.LOW_QUALITY -> singletons(items.filter {
                val quality = analyses[it.key]?.qualityScore ?: 1.0
                it.type == MediaType.PHOTO && (quality < 0.35 || it.width.toLong() * it.height < 300_000)
            }, category)
            SmartCategory.UNREVIEWED -> emptyList()
            SmartCategory.POTENTIALLY_UNNECESSARY -> {
                val duplicateItems = (buildGroups(SmartCategory.EXACT_DUPLICATES) + buildGroups(SmartCategory.VISUALLY_SIMILAR))
                    .flatMap { group -> group.items.filter { it.key != group.recommendedKeepKey } }
                val other = items.filter {
                    (analyses[it.key]?.blurScore ?: Double.MAX_VALUE) < 35.0 ||
                        (analyses[it.key]?.qualityScore ?: 1.0) < 0.25 ||
                        (it.isDownload() && it.ageMillis() > TimeUnit.DAYS.toMillis(180))
                }
                singletons((duplicateItems + other).distinctBy { it.key }, category)
            }
        }
    }

    private fun similarGroups(items: List<MediaItem>, analyses: Map<String, MediaAnalysis>): List<DuplicateGroup> {
        val photos = items.filter { it.type == MediaType.PHOTO && analyses[it.key]?.perceptualHash != null }
        val union = UnionFind(photos.size)
        val bands = HashMap<Long, MutableList<Int>>()
        photos.forEachIndexed { index, item ->
            val hash = analyses.getValue(item.key).perceptualHash!!
            for (band in 0 until 8) {
                val key = (band.toLong() shl 8) or ((hash ushr (band * 8)) and 0xff)
                bands[key].orEmpty().forEach { otherIndex ->
                    val other = photos[otherIndex]
                    val distance = ImageAnalysis.hammingDistance(hash, analyses.getValue(other.key).perceptualHash!!)
                    val closeInTime = abs((item.dateTakenMillis ?: item.dateAddedSeconds * 1000) - (other.dateTakenMillis ?: other.dateAddedSeconds * 1000)) <= TimeUnit.MINUTES.toMillis(15)
                    if (distance <= 2 || (distance <= 6 && item.bucketKey == other.bucketKey && closeInTime)) union.join(index, otherIndex)
                }
                bands.getOrPut(key) { mutableListOf() }.add(index)
            }
        }
        return photos.indices.groupBy { union.find(it) }.values.filter { it.size > 1 }.map { group ->
            val groupItems = group.map { photos[it] }
            recommendedGroup("similar:${groupItems.minOf { it.key }}", SmartCategory.VISUALLY_SIMILAR, groupItems, analyses)!!
        }
    }

    private fun recommendedGroup(
        id: String,
        category: SmartCategory,
        items: List<MediaItem>,
        analyses: Map<String, MediaAnalysis>,
    ): DuplicateGroup? {
        if (items.size < 2) return null
        val best = items.maxWithOrNull(compareByDescending<MediaItem> { analyses[it.key]?.qualityScore ?: 0.0 }
            .thenByDescending { it.width.toLong() * it.height }
            .thenByDescending { analyses[it.key]?.blurScore ?: 0.0 }
            .thenByDescending { it.dateTakenMillis != null }) ?: return null
        return DuplicateGroup(id, category, items, best.key, items.sumOf { it.sizeBytes } - best.sizeBytes)
    }

    private fun singletons(items: List<MediaItem>, category: SmartCategory): List<DuplicateGroup> = items.map {
        DuplicateGroup("${category.name}:${it.key}", category, listOf(it), it.key, it.sizeBytes)
    }

    private fun sha256(item: MediaItem): String {
        val digest = MessageDigest.getInstance("SHA-256")
        context.contentResolver.openInputStream(item.uri)?.buffered()?.use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        } ?: throw IllegalArgumentException("Media is not accessible")
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun burstBase(name: String): String = name.substringBeforeLast('.').replace(Regex("[-_ ]?\\d+$"), "").lowercase()
    private fun MediaItem.isScreenshot() = "$relativePath/$displayName".lowercase().contains("screenshot")
    private fun MediaItem.isDownload() = relativePath.lowercase().let { it.startsWith("download/") || it.startsWith("downloads/") }
    private fun MediaItem.isScreenRecording() = "$relativePath/$displayName".lowercase().replace("_", "").contains("screenrecord")
    private fun MediaItem.ageMillis(): Long = System.currentTimeMillis() - (dateTakenMillis ?: dateAddedSeconds * 1000)
}

private class UnionFind(size: Int) {
    private val parent = IntArray(size) { it }
    fun find(value: Int): Int {
        var root = value
        while (parent[root] != root) root = parent[root]
        var current = value
        while (current != root) {
            val next = parent[current]
            parent[current] = root
            current = next
        }
        return root
    }
    fun join(left: Int, right: Int) {
        val a = find(left)
        val b = find(right)
        if (a != b) parent[b] = a
    }
}
