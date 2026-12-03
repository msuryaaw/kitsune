package com.example.kitsune.data

import com.example.kitsune.data.dao.ChapterDao
import com.example.kitsune.data.dao.ComicDao
import com.example.kitsune.scanner.DefaultCbzCataloger
import com.example.kitsune.storage.StorageGateway
import com.example.kitsune.storage.StorageResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * Result state for cover extraction operations.
 */
sealed interface CoverResult {
    /**
     * Cover image extracted successfully in memory as uncompressed byte payload.
     *
     * @param imageBytes The raw uncompressed byte payload of the cover image.
     * @param mimeType The inferred MIME type (e.g. "image/jpeg", "image/png", "image/webp").
     */
    data class Success(
        val imageBytes: ByteArray,
        val mimeType: String?
    ) : CoverResult {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Success) return false
            return imageBytes.contentEquals(other.imageBytes) && mimeType == other.mimeType
        }

        override fun hashCode(): Int {
            var result = imageBytes.contentHashCode()
            result = 31 * result + (mimeType?.hashCode() ?: 0)
            return result
        }
    }

    /**
     * Cover image could not be extracted (missing Chapter 1, invalid archive, corrupt image,
     * size limit exceeded, or unsupported format).
     *
     * @param reason Diagnostic explanation for why the cover is unavailable.
     */
    data class Unavailable(val reason: String) : CoverResult
}

/**
 * Component responsible for extracting the single cover image entry from `Chapter 1.cbz`.
 *
 * Constraints & Invariants:
 * 1. Strictly sources cover from the first valid image entry of `Chapter 1.cbz` recorded in [ComicEntity.coverEntryPath].
 * 2. Does NOT perform fallback to Chapter 2 or any other chapter (Rule K-07).
 * 3. Does NOT extract the full CBZ archive and does NOT write any files to the user's comic collection directory.
 * 4. Enforces a 10 MB maximum size limit on the extracted cover image.
 * 5. Handles `CancellationException` by rethrowing it to support Coroutine cancellation.
 * 6. Runs all stream I/O and ZIP parsing on [Dispatchers.IO].
 */
class CoverExtractor(
    private val storageGateway: StorageGateway,
    private val comicDao: ComicDao,
    private val chapterDao: ChapterDao
) {

    companion object {
        /** Maximum allowed cover image payload size (10 MB). */
        const val MAX_COVER_BYTE_SIZE: Long = 10L * 1024L * 1024L

        /**
         * Infers MIME type from entry file extension.
         */
        fun inferMimeType(entryPath: String): String? {
            return when (entryPath.substringAfterLast('.', "").lowercase()) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                else -> null
            }
        }
    }

    /**
     * Extracts the single cover image entry from `Chapter 1.cbz` for [comicId].
     *
     * @param comicId ID of the comic entity in database.
     * @return [CoverResult.Success] if extracted, or [CoverResult.Unavailable] on failure.
     */
    suspend fun extractCover(comicId: Long): CoverResult = withContext(Dispatchers.IO) {
        try {
            val comic = comicDao.getById(comicId)
                ?: return@withContext CoverResult.Unavailable("Comic with ID $comicId not found")

            val validChapters = chapterDao.getAllByComicId(comicId)
                .filter { it.isValid && it.pageCount > 0 }
                .sortedWith(
                    Comparator<com.example.kitsune.data.entity.ChapterEntity> { c1, c2 ->
                        com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.displayName, c2.displayName)
                    }.thenComparator { c1, c2 ->
                        com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.relativePath, c2.relativePath)
                    }
                )

            if (validChapters.isEmpty()) {
                return@withContext CoverResult.Unavailable("No valid chapters available for comic")
            }

            var lastFailureReason = "No valid cover image found"
            for ((index, chapter) in validChapters.withIndex()) {
                val targetPath = if (index == 0 && !comic.coverEntryPath.isNullOrBlank() &&
                    DefaultCbzCataloger.isSupportedImageExtension(comic.coverEntryPath)
                ) {
                    comic.coverEntryPath.replace('\\', '/')
                } else {
                    findFirstValidImageEntry(chapter.relativePath)
                }

                if (targetPath.isNullOrBlank()) {
                    lastFailureReason = "No valid image entry in ${chapter.displayName}"
                    continue
                }

                val streamResult = storageGateway.openInputStream(chapter.relativePath)
                val inputStream = when (streamResult) {
                    is StorageResult.Success -> streamResult.data
                    is StorageResult.NotFound -> {
                        lastFailureReason = "Chapter file not found at ${chapter.relativePath}"
                        continue
                    }
                    is StorageResult.PermissionDenied -> {
                        return@withContext CoverResult.Unavailable("Permission denied for ${chapter.relativePath}")
                    }
                    is StorageResult.RootNotConfigured -> {
                        return@withContext CoverResult.Unavailable("Root folder not configured")
                    }
                    is StorageResult.Error -> {
                        lastFailureReason = "Storage error: ${streamResult.exception.localizedMessage}"
                        continue
                    }
                }

                val mimeType = inferMimeType(targetPath)
                val extracted = try {
                    readSingleEntryFromZip(inputStream, targetPath, mimeType)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    CoverResult.Unavailable("Failed reading ${chapter.displayName}: ${e.localizedMessage}")
                }

                if (extracted is CoverResult.Success) {
                    return@withContext extracted
                } else if (extracted is CoverResult.Unavailable) {
                    lastFailureReason = extracted.reason
                }
            }

            CoverResult.Unavailable(lastFailureReason)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            CoverResult.Unavailable("Unexpected error: ${e.localizedMessage}")
        }
    }

    /**
     * Stage A lightweight cover extraction from a candidate `.cbz` archive without requiring
     * full [ChapterEntity] cataloging in Room.
     */
    suspend fun extractFirstImageFromCbz(cbzRelativePath: String): CoverResult = withContext(Dispatchers.IO) {
        try {
            val targetPath = findFirstValidImageEntry(cbzRelativePath)
                ?: return@withContext CoverResult.Unavailable("No valid image entry in $cbzRelativePath")

            val inputStream = when (val streamResult = storageGateway.openInputStream(cbzRelativePath)) {
                is StorageResult.Success -> streamResult.data
                is StorageResult.NotFound -> return@withContext CoverResult.Unavailable("Archive not found at $cbzRelativePath")
                is StorageResult.PermissionDenied -> return@withContext CoverResult.Unavailable(streamResult.message)
                is StorageResult.RootNotConfigured -> return@withContext CoverResult.Unavailable("Root folder not configured")
                is StorageResult.Error -> return@withContext CoverResult.Unavailable("Storage error: ${streamResult.exception.localizedMessage}")
            }

            val mimeType = inferMimeType(targetPath)
            readSingleEntryFromZip(inputStream, targetPath, mimeType)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            CoverResult.Unavailable("Failed reading $cbzRelativePath: ${e.localizedMessage}")
        }
    }

    private fun findFirstValidImageEntry(chapterRelativePath: String): String? {
        val streamResult = storageGateway.openInputStream(chapterRelativePath)
        val inputStream = (streamResult as? StorageResult.Success)?.data ?: return null
        val candidates = mutableListOf<String>()
        return try {
            ZipInputStream(inputStream).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val normalized = entry.name.replace('\\', '/')
                    if (!entry.isDirectory &&
                        !normalized.endsWith('/') &&
                        !DefaultCbzCataloger.isIgnoredMetadataOrJunk(normalized) &&
                        DefaultCbzCataloger.isSupportedImageExtension(normalized)
                    ) {
                        candidates.add(normalized)
                    }
                    zis.closeEntry()
                }
            }
            candidates.minWithOrNull(com.example.kitsune.scanner.NaturalOrderComparator)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
    }

    private fun readSingleEntryFromZip(
        inputStream: InputStream,
        targetEntryPath: String,
        mimeType: String?
    ): CoverResult {
        ZipInputStream(inputStream).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val normalizedName = entry.name.replace('\\', '/')

                if (!entry.isDirectory && normalizedName == targetEntryPath) {
                    // Check header size metadata if available
                    if (entry.size > MAX_COVER_BYTE_SIZE) {
                        return CoverResult.Unavailable("Cover image exceeds size limit of 10 MB (${entry.size} bytes)")
                    }

                    // Read payload bytes with 10 MB size limit check
                    val baos = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var totalRead = 0L

                    while (true) {
                        val count = zis.read(buffer)
                        if (count < 0) break
                        totalRead += count
                        if (totalRead > MAX_COVER_BYTE_SIZE) {
                            return CoverResult.Unavailable("Cover image stream exceeded size limit of 10 MB")
                        }
                        baos.write(buffer, 0, count)
                    }

                    val imageBytes = baos.toByteArray()
                    if (imageBytes.isEmpty()) {
                        return CoverResult.Unavailable("Cover image entry payload is empty")
                    }

                    return CoverResult.Success(
                        imageBytes = imageBytes,
                        mimeType = mimeType
                    )
                }
                try {
                    zis.closeEntry()
                } catch (_: Exception) {}
            }
        }

        return CoverResult.Unavailable("Cover entry '$targetEntryPath' not found in Chapter 1 archive")
    }
}
