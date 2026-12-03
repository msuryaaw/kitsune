package com.example.kitsune.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.kitsune.data.dao.ChapterDao
import com.example.kitsune.data.dao.ComicDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Result state for cover cache queries.
 */
sealed interface CoverCacheResult {
    /**
     * File was read directly from disk cache without extracting from ZIP archive (Cache Hit).
     */
    data class Hit(val file: File) : CoverCacheResult

    /**
     * Cover was extracted from Chapter 1.cbz and newly committed to disk cache (Cache Miss).
     */
    data class Success(val file: File) : CoverCacheResult

    /**
     * Cover is unavailable (Chapter 1 missing, corrupt archive, or extraction failed).
     */
    data class Unavailable(val reason: String) : CoverCacheResult
}

/**
 * Manager responsible for private disk caching of cover images (`cacheDir/covers/`).
 *
 * Invariants & Policies:
 * 1. Storage Isolation: All cache files are stored strictly in private [cacheDir]. Zero files written to user's comic collection.
 * 2. SHA-256 Fingerprint: Cache key uses full 64-character SHA-256 hash of comic identity, Chapter 1 path, coverEntryPath, fileSize, and lastModifiedAt.
 * 3. Automatic Invalidation: If source metadata (size/timestamp) or coverEntryPath changes, the hash changes, invalidating old cache files.
 * 4. Atomic Write: Writes first to a `.tmp` file in the same directory, then renames to final cache file. Partial files are never treated as valid.
 * 5. Double-Checked Locking: Concurrent requests for the same comic ID share a ref-counted `Mutex`. Waiting calls re-check for file existence after acquiring lock.
 * 6. Ephemeral Retention Policy: Ephemeral files (missing metadata) use active reference counting (`retainCoverFile`/`releaseCoverFile`). Active ephemeral files are never deleted during render. Unreferenced files are cleaned up on release or sync.
 * 7. Thread Safety: Runs all file I/O on [Dispatchers.IO]. Rethrows [CancellationException].
 */
class CoverCacheManager(
    private val cacheDir: File,
    private val coverExtractor: CoverExtractor,
    private val comicDao: ComicDao,
    private val chapterDao: ChapterDao
) {

    private class LockRef {
        val mutex = Mutex()
        var refCount = 0
    }

    /** Reference-counted per-comic locks preventing duplicate simultaneous extraction. */
    private val lockMap = ConcurrentHashMap<Long, LockRef>()

    /** Active consumer reference counter for ephemeral cover files. */
    private val activeEphemeralRefs = ConcurrentHashMap<String, AtomicInteger>()

    init {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        } else {
            cleanupOrphanedTempAndEphemeralOnStartup()
        }
    }

    companion object {
        /**
         * Computes full 64-character hex SHA-256 hash of [input].
         */
        fun computeSha256Hex(input: String): String {
            val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }

        /**
         * Determines extension from [entryPath] / [mimeType].
         */
        fun resolveExtension(entryPath: String, mimeType: String?): String {
            return when (mimeType) {
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/jpeg" -> "jpg"
                else -> when (entryPath.substringAfterLast('.', "").lowercase()) {
                    "png" -> "png"
                    "webp" -> "webp"
                    else -> "jpg"
                }
            }
        }
    }

    /**
     * Executes block within a reference-counted mutex lock for [comicId].
     */
    private suspend fun <T> withComicLock(comicId: Long, block: suspend () -> T): T {
        val ref = synchronized(lockMap) {
            lockMap.computeIfAbsent(comicId) { LockRef() }.also { it.refCount++ }
        }
        return try {
            ref.mutex.withLock {
                block()
            }
        } finally {
            synchronized(lockMap) {
                ref.refCount--
                if (ref.refCount == 0) {
                    lockMap.remove(comicId)
                }
            }
        }
    }

    /**
     * Registers an active consumer reference for an ephemeral cover file so it is not deleted while in use.
     */
    fun retainCoverFile(file: File) {
        if (file.name.startsWith("ephemeral_cover_")) {
            activeEphemeralRefs.computeIfAbsent(file.name) { AtomicInteger(0) }.incrementAndGet()
        }
    }

    /**
     * Releases an active consumer reference for an ephemeral cover file.
     * When the last reference is released, the unreferenced ephemeral file is safely deleted immediately.
     */
    fun releaseCoverFile(file: File) {
        if (file.name.startsWith("ephemeral_cover_")) {
            val ref = activeEphemeralRefs[file.name] ?: return
            val remaining = ref.decrementAndGet()
            if (remaining <= 0) {
                activeEphemeralRefs.remove(file.name)
                try {
                    if (file.exists() && file.isFile) {
                        file.delete()
                    }
                } catch (_: Exception) {}
            }
        }
    }

    /**
     * Checks if an ephemeral file is currently active/retained by a consumer.
     */
    fun isEphemeralFileActive(file: File): Boolean {
        return (activeEphemeralRefs[file.name]?.get() ?: 0) > 0
    }

    /**
     * Read-only lookup for an already-generated `cover.jpg` in app-private storage.
     * Never opens CBZ archives, never accesses SAF, and never writes files.
     */
    fun getExistingCoverFile(comicId: Long): File? {
        val finalCoverFile = File(File(cacheDir, comicId.toString()), "cover.jpg")
        return if (finalCoverFile.isFile && finalCoverFile.length() > 3 && hasJpegSignature(finalCoverFile)) {
            finalCoverFile
        } else {
            null
        }
    }

    /**
     * Ensures `cover.jpg` is generated for [comicId] if missing or if the earliest valid chapter changed.
     */
    suspend fun ensureCoverGenerated(comicId: Long): CoverCacheResult = getCoverFile(comicId)

    /**
     * Stage A cover generation using lightweight candidate `.cbz` files (no full chapter indexing required).
     * Preserves any existing valid `cover.jpg` on disk if regeneration fails.
     */
    suspend fun ensureCoverGeneratedFromCandidates(
        comicId: Long,
        comicRelativePath: String,
        candidates: List<com.example.kitsune.scanner.DiscoveredChapter>
    ): CoverCacheResult = withContext(Dispatchers.IO) {
        if (candidates.isEmpty()) {
            return@withContext CoverCacheResult.Unavailable("No candidate CBZ files")
        }

        val earliest = candidates.first()
        val rawKey = "${comicId}_${comicRelativePath}_${earliest.relativePath}_${earliest.entry.sizeBytes ?: -1L}_${earliest.entry.lastModifiedMillis ?: -1L}"
        val fingerprintHash = computeSha256Hex(rawKey)

        val comicDir = File(cacheDir, comicId.toString())
        val finalCoverFile = File(comicDir, "cover.jpg")
        val fingerprintFile = File(comicDir, "cover.fingerprint")

        if (finalCoverFile.isFile && finalCoverFile.length() > 3 && hasJpegSignature(finalCoverFile) &&
            fingerprintFile.isFile && runCatching { fingerprintFile.readText() }.getOrNull() == fingerprintHash
        ) {
            return@withContext CoverCacheResult.Hit(finalCoverFile)
        }

        withComicLock(comicId) {
            if (finalCoverFile.isFile && finalCoverFile.length() > 3 && hasJpegSignature(finalCoverFile) &&
                fingerprintFile.isFile && runCatching { fingerprintFile.readText() }.getOrNull() == fingerprintHash
            ) {
                return@withComicLock CoverCacheResult.Hit(finalCoverFile)
            }

            var lastFailure = "No valid cover image found"
            var encodedJpeg: ByteArray? = null
            for (candidate in candidates) {
                when (val extracted = coverExtractor.extractFirstImageFromCbz(candidate.relativePath)) {
                    is CoverResult.Success -> {
                        val jpeg = encodeToJpegBytes(extracted.imageBytes)
                        if (jpeg != null) {
                            encodedJpeg = jpeg
                            break
                        } else {
                            lastFailure = "Failed to decode or encode cover image from ${candidate.fileName}"
                        }
                    }
                    is CoverResult.Unavailable -> {
                        lastFailure = extracted.reason
                    }
                }
            }

            val jpegBytes = encodedJpeg
                ?: return@withComicLock CoverCacheResult.Unavailable(lastFailure)

            if (!comicDir.exists()) comicDir.mkdirs()
            val tempFile = File(comicDir, "temp_cover_${comicId}_${System.nanoTime()}.tmp")
            try {
                FileOutputStream(tempFile).use { fos ->
                    writeBytesWithCancellationCheck(fos, jpegBytes)
                }

                if (tempFile.length() != jpegBytes.size.toLong() || !hasJpegSignature(tempFile)) {
                    if (tempFile.exists()) tempFile.delete()
                    return@withComicLock CoverCacheResult.Unavailable("Written cover temp file is invalid")
                }

                val renamed = tempFile.renameTo(finalCoverFile)
                if (!renamed) {
                    tempFile.copyTo(finalCoverFile, overwrite = true)
                    tempFile.delete()
                }

                fingerprintFile.writeText(fingerprintHash)
                clearLegacyFlatFilesForComic(comicId)
                CoverCacheResult.Success(finalCoverFile)
            } catch (ce: CancellationException) {
                if (tempFile.exists()) tempFile.delete()
                throw ce
            } catch (e: Exception) {
                if (tempFile.exists()) tempFile.delete()
                CoverCacheResult.Unavailable("Failed writing cover.jpg: ${e.localizedMessage}")
            }
        }
    }

    /**
     * Retrieves or generates `cover.jpg` for [comicId] in app-private persistent storage (`<coversDir>/<comicId>/cover.jpg`).
     */
    suspend fun getCoverFile(comicId: Long): CoverCacheResult = withContext(Dispatchers.IO) {
        try {
            val comic = comicDao.getById(comicId)
                ?: return@withContext CoverCacheResult.Unavailable("Comic with ID $comicId not found")

            val validChapters = chapterDao.getAllByComicId(comicId)
                .filter { it.isValid && it.pageCount > 0 }
                .sortedWith(
                    Comparator<com.example.kitsune.data.entity.ChapterEntity> { c1, c2 ->
                        com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.displayName, c2.displayName)
                    }.thenComparator { c1, c2 ->
                        com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.relativePath, c2.relativePath)
                    }
                )

            val earliestChapter = validChapters.firstOrNull()
                ?: run {
                    clearStaleCacheForComic(comicId, null)
                    return@withContext CoverCacheResult.Unavailable("No valid chapters available for comic")
                }

            val comicDir = File(cacheDir, comicId.toString())
            val finalCoverFile = File(comicDir, "cover.jpg")
            val fingerprintFile = File(comicDir, "cover.fingerprint")

            val fileSize = earliestChapter.fileSize
            val lastModified = earliestChapter.lastModifiedAt
            if (fileSize == null || lastModified == null) {
                return@withContext extractDirectlyWithoutPersistentCache(comicId)
            }

            val rawKey = "${comic.id}_${comic.relativePath}_${earliestChapter.relativePath}_${comic.coverEntryPath.orEmpty()}_${fileSize}_${lastModified}"
            val fingerprintHash = computeSha256Hex(rawKey)

            // Fast-path hit when cover.jpg exists and fingerprint matches
            if (finalCoverFile.isFile && finalCoverFile.length() > 3 &&
                fingerprintFile.isFile && runCatching { fingerprintFile.readText() }.getOrNull() == fingerprintHash
            ) {
                return@withContext CoverCacheResult.Hit(finalCoverFile)
            }

            withComicLock(comicId) {
                if (finalCoverFile.isFile && finalCoverFile.length() > 3 &&
                    fingerprintFile.isFile && runCatching { fingerprintFile.readText() }.getOrNull() == fingerprintHash
                ) {
                    return@withComicLock CoverCacheResult.Hit(finalCoverFile)
                }

                when (val extractResult = coverExtractor.extractCover(comicId)) {
                    is CoverResult.Unavailable -> {
                        if (finalCoverFile.isFile && finalCoverFile.length() > 3) {
                            CoverCacheResult.Hit(finalCoverFile)
                        } else {
                            CoverCacheResult.Unavailable(extractResult.reason)
                        }
                    }
                    is CoverResult.Success -> {
                        val jpegBytes = encodeToJpegBytes(extractResult.imageBytes)
                            ?: return@withComicLock if (finalCoverFile.isFile && finalCoverFile.length() > 3) {
                                CoverCacheResult.Hit(finalCoverFile)
                            } else {
                                CoverCacheResult.Unavailable("Failed to decode or encode cover image to JPEG")
                            }

                        if (!comicDir.exists()) comicDir.mkdirs()
                        val tempFile = File(comicDir, "temp_cover_${comicId}_${System.nanoTime()}.tmp")
                        try {
                            FileOutputStream(tempFile).use { fos ->
                                writeBytesWithCancellationCheck(fos, jpegBytes)
                            }

                            if (tempFile.length() != jpegBytes.size.toLong() || !hasJpegSignature(tempFile)) {
                                if (tempFile.exists()) tempFile.delete()
                                return@withComicLock CoverCacheResult.Unavailable("Written cover temp file is invalid")
                            }

                            val renamed = tempFile.renameTo(finalCoverFile)
                            if (!renamed) {
                                tempFile.copyTo(finalCoverFile, overwrite = true)
                                tempFile.delete()
                            }

                            fingerprintFile.writeText(fingerprintHash)
                            clearLegacyFlatFilesForComic(comicId)
                            CoverCacheResult.Success(finalCoverFile)
                        } catch (ce: CancellationException) {
                            if (tempFile.exists()) tempFile.delete()
                            throw ce
                        } catch (e: Exception) {
                            if (tempFile.exists()) tempFile.delete()
                            CoverCacheResult.Unavailable("Failed writing cover.jpg: ${e.localizedMessage}")
                        }
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            CoverCacheResult.Unavailable("Cache error: ${e.localizedMessage}")
        }
    }

    private fun encodeToJpegBytes(rawBytes: ByteArray): ByteArray? {
        if (isJpegBytes(rawBytes)) {
            return rawBytes
        }
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
                return null
            }

            val maxDim = 1200
            var sampleSize = 1
            while ((boundsOpts.outWidth / sampleSize) > maxDim || (boundsOpts.outHeight / sampleSize) > maxDim) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val bitmap = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return null

            try {
                val baos = ByteArrayOutputStream()
                val compressed = bitmap.compress(Bitmap.CompressFormat.JPEG, 90, baos)
                if (!compressed) return null
                val out = baos.toByteArray()
                if (isJpegBytes(out)) out else null
            } finally {
                bitmap.recycle()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isJpegBytes(bytes: ByteArray): Boolean {
        return bytes.size >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xFF &&
            (bytes[1].toInt() and 0xFF) == 0xD8 &&
            (bytes[2].toInt() and 0xFF) == 0xFF
    }

    private fun hasJpegSignature(file: File): Boolean {
        return try {
            val header = ByteArray(3)
            file.inputStream().use { it.read(header) } >= 3 && isJpegBytes(header)
        } catch (_: Exception) {
            false
        }
    }

    private fun clearLegacyFlatFilesForComic(comicId: Long) {
        val prefix = "cover_${comicId}_"
        val files = cacheDir.listFiles() ?: return
        for (file in files) {
            if (file.isFile && file.name.startsWith(prefix)) {
                try { file.delete() } catch (_: Exception) {}
            }
        }
    }

    /**
     * Writes byte array in chunks with coroutine cancellation checks.
     */
    private suspend fun writeBytesWithCancellationCheck(fos: FileOutputStream, bytes: ByteArray) {
        val chunkSize = 8192
        var offset = 0
        while (offset < bytes.size) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val toWrite = minOf(chunkSize, bytes.size - offset)
            fos.write(bytes, offset, toWrite)
            offset += toWrite
        }
        fos.flush()
    }

    /**
     * Direct extraction without persistent fingerprint caching for sources with missing metadata.
     */
    private suspend fun extractDirectlyWithoutPersistentCache(comicId: Long): CoverCacheResult {
        return when (val extractResult = coverExtractor.extractCover(comicId)) {
            is CoverResult.Unavailable -> CoverCacheResult.Unavailable(extractResult.reason)
            is CoverResult.Success -> {
                val timestamp = System.currentTimeMillis()
                val nano = System.nanoTime()
                val newEphemeralName = "ephemeral_cover_${comicId}_${timestamp}_${nano}.jpg"
                val ephemeralFile = File(cacheDir, newEphemeralName)
                val tempFile = File(cacheDir, "temp_ephemeral_${comicId}_${nano}.tmp")
                try {
                    FileOutputStream(tempFile).use { fos ->
                        writeBytesWithCancellationCheck(fos, extractResult.imageBytes)
                    }

                    if (tempFile.length() != extractResult.imageBytes.size.toLong()) {
                        if (tempFile.exists()) tempFile.delete()
                        return CoverCacheResult.Unavailable("Ephemeral write size mismatch")
                    }

                    val renamed = tempFile.renameTo(ephemeralFile)
                    if (!renamed) {
                        tempFile.copyTo(ephemeralFile, overwrite = true)
                        tempFile.delete()
                    }

                    // Register active consumer reference before returning to consumer
                    retainCoverFile(ephemeralFile)

                    // Clean up stale unreferenced ephemeral files for this comic
                    clearStaleEphemeralFilesForComic(comicId)

                    CoverCacheResult.Success(ephemeralFile)
                } catch (ce: CancellationException) {
                    if (tempFile.exists()) tempFile.delete()
                    throw ce
                } catch (e: Exception) {
                    if (tempFile.exists()) tempFile.delete()
                    CoverCacheResult.Unavailable("Ephemeral write failed: ${e.localizedMessage}")
                }
            }
        }
    }

    /**
     * Clears old cache files for [comicId] except [keepFileName].
     */
    fun clearStaleCacheForComic(comicId: Long, keepFileName: String?) {
        if (keepFileName == null) {
            val comicDir = File(cacheDir, comicId.toString())
            if (comicDir.exists()) {
                try {
                    comicDir.deleteRecursively()
                } catch (_: Exception) {}
            }
        }
        val prefix = "cover_${comicId}_"
        val files = cacheDir.listFiles() ?: return
        for (file in files) {
            if (file.isFile && file.name.startsWith(prefix) && file.name != keepFileName) {
                try {
                    file.delete()
                } catch (_: Exception) {}
            }
        }
    }

    /**
     * Safely cleans up unreferenced ephemeral files for [comicId] without deleting files used by active consumers.
     */
    fun clearStaleEphemeralFilesForComic(comicId: Long) {
        val prefix = "ephemeral_cover_${comicId}_"
        val tempPrefix = "temp_ephemeral_${comicId}_"
        val files = cacheDir.listFiles() ?: return
        for (file in files) {
            if (file.name.startsWith(tempPrefix)) {
                try { file.delete() } catch (_: Exception) {}
            } else if (file.name.startsWith(prefix)) {
                // Delete ephemeral file ONLY IF it is not actively retained by a consumer
                if (!isEphemeralFileActive(file)) {
                    try { file.delete() } catch (_: Exception) {}
                }
            }
        }
    }

    /**
     * Cleans up all orphaned `.tmp` and stale unreferenced ephemeral files left over from prior app sessions on startup.
     */
    private fun cleanupOrphanedTempAndEphemeralOnStartup() {
        val files = cacheDir.listFiles() ?: return
        for (file in files) {
            val isTemp = file.name.startsWith("temp_")
            val isEphemeral = file.name.startsWith("ephemeral_cover_")
            if (isTemp || (isEphemeral && !isEphemeralFileActive(file))) {
                try {
                    file.delete()
                } catch (_: Exception) {}
            }
        }
    }

    /**
     * Clears all cached files in private covers directory.
     */
    fun clearAllCache() {
        activeEphemeralRefs.clear()
        val files = cacheDir.listFiles() ?: return
        for (file in files) {
            try {
                file.deleteRecursively()
            } catch (_: Exception) {}
        }
    }
}
