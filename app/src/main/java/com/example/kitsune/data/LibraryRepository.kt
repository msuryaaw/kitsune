package com.example.kitsune.data

import com.example.kitsune.data.entity.ChapterEntity
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.data.entity.ReadingProgressEntity
import com.example.kitsune.scanner.LibraryScanResult
import kotlinx.coroutines.flow.Flow

/**
 * Repository that orchestrates library scanning, database synchronization, and
 * exposes reactive data to the UI layer.
 *
 * The UI must not access DAOs or [com.example.kitsune.storage.StorageGateway] directly.
 *
 * Design constraints:
 * - Filesystem is the source of truth (K-03); Room is the index only.
 * - Comic identity is determined by `(rootUriString, relativePath)` — isolated per root (K-04).
 * - Cover comes exclusively from the first valid image in `Chapter 1.cbz` (K-07); no fallback.
 * - A failed or partial scan must NOT trigger mass deletion of existing database records.
 */
interface LibraryRepository {

    /**
     * Scans the library under [rootUri] and synchronises the results with the local database.
     *
     * On [LibraryScanResult.Success], upserts comic and chapter metadata while preserving
     * user state (bookmarks, reading progress, last-read timestamp).
     *
     * On any error result ([LibraryScanResult.Error], [LibraryScanResult.PermissionDenied],
     * [LibraryScanResult.RootNotConfigured], [LibraryScanResult.ComicsDirectoryNotFound],
     * [LibraryScanResult.EmptyComicsDirectory]) the existing database records are left intact;
     * no mass deletion is performed.
     *
     * @param rootUri URI string of the storage root to scan.
     * @return The raw [LibraryScanResult] produced by the scanner.
     */
    suspend fun syncLibrary(rootUri: String): LibraryScanResult

    /**
     * Observes all comics indexed for [rootUri], ordered by title ascending (case-insensitive).
     */
    fun observeComicsByRoot(rootUri: String): Flow<List<ComicEntity>>

    /**
     * Observes only bookmarked comics for [rootUri], ordered by title ascending.
     */
    fun observeBookmarkedComicsByRoot(rootUri: String): Flow<List<ComicEntity>>

    /**
     * Observes recently read comics for [rootUri], ordered by most-recently-read first.
     * Only comics with a non-null [ComicEntity.lastReadAt] are included.
     */
    fun observeRecentlyReadByRoot(rootUri: String): Flow<List<ComicEntity>>

    /**
     * Observes recently read comics with embedded reading progress for [rootUri].
     */
    fun observeRecentlyReadWithProgressByRoot(rootUri: String): Flow<List<com.example.kitsune.data.model.ComicWithProgress>>

    /**
     * Clears history for a single comic by setting lastReadAt to null (Option B).
     */
    suspend fun clearHistoryForComic(comicId: Long)

    /**
     * Clears history for all comics under [rootUri] by setting lastReadAt to null (Option B).
     */
    suspend fun clearAllHistoryByRoot(rootUri: String)

    /**
     * Observes all chapters for [comicId], ordered by chapter number ascending.
     */
    fun observeChaptersByComicId(comicId: Long): Flow<List<ChapterEntity>>

    /**
     * Returns the reading progress for [comicId], or null if none is recorded.
     */
    suspend fun getReadingProgress(comicId: Long): ReadingProgressEntity?

    /**
     * Retrieves a chapter by its database ID, or null if not found.
     */
    suspend fun getChapterById(chapterId: Long): ChapterEntity?

    /**
     * Persists or replaces reading progress for a comic.
     * Safe to call repeatedly; does not trigger CASCADE deletes.
     */
    suspend fun saveReadingProgress(progress: ReadingProgressEntity)

    /**
     * Immediately flushes reading progress save on application-level coroutine scope.
     */
    fun flushReadingProgress(progress: ReadingProgressEntity)

    /**
     * Toggles the bookmark state for [comicId].
     */
    suspend fun setBookmarked(comicId: Long, bookmarked: Boolean)

    // ── Bookmark Collections ──

    fun observeAllBookmarkCollections(): Flow<List<com.example.kitsune.data.entity.BookmarkEntity>>

    fun observeComicsInBookmarkCollection(bookmarkId: Long, rootUri: String): Flow<List<ComicEntity>>

    fun observeCollectionsForComic(comicId: Long): Flow<List<com.example.kitsune.data.entity.BookmarkEntity>>

    suspend fun getCollectionsForComic(comicId: Long): List<com.example.kitsune.data.entity.BookmarkEntity>

    suspend fun createBookmarkCollection(name: String): Long

    suspend fun renameBookmarkCollection(bookmarkId: Long, newName: String)

    suspend fun deleteBookmarkCollection(bookmarkId: Long)

    suspend fun addComicToCollection(bookmarkId: Long, comicId: Long)

    suspend fun addComicsToCollection(bookmarkId: Long, comicIds: List<Long>)

    suspend fun removeComicFromCollection(bookmarkId: Long, comicId: Long)

    suspend fun removeComicsFromCollection(bookmarkId: Long, comicIds: List<Long>)

    suspend fun reorderBookmarkCollections(collectionsInOrder: List<com.example.kitsune.data.entity.BookmarkEntity>)


    suspend fun toggleComicInCollection(bookmarkId: Long, comicId: Long)

    /**
     * Returns a map of `bookmarkId -> count of comics in [comicIds] that belong to that collection`.
     */
    suspend fun getBookmarkMembershipCountsForComics(comicIds: List<Long>): Map<Long, Int> = emptyMap()

    /**
     * Atomically applies multi-select bookmark membership diffs for [comicIds].
     */
    suspend fun updateBookmarkMemberships(
        comicIds: List<Long>,
        addCollectionIds: Set<Long>,
        removeCollectionIds: Set<Long>
    ) {}

    /**
     * K-30: Determines whether [comicId] is completed based on actual reading progress
     * reaching the last page of the final valid chapter in natural order.
     */
    suspend fun isComicCompleted(comicId: Long): Boolean

    /**
     * Batch-computes K-30 completion status for [comicIds] under [rootUri], eliminating N+1 queries.
     */
    suspend fun getCompletionMapByRoot(rootUri: String, comicIds: List<Long>): Map<Long, Boolean> =
        comicIds.associateWith { isComicCompleted(it) }

    companion object {
        /**
         * Pure K-30 completion check shared across screens.
         */
        fun isComicCompleted(
            chapters: List<ChapterEntity>,
            progress: ReadingProgressEntity?
        ): Boolean {
            if (progress == null) return false
            val validChapters = chapters
                .filter { it.isValid }
                .sortedWith(
                    Comparator<ChapterEntity> { c1, c2 ->
                        com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.displayName, c2.displayName)
                    }.thenComparator { c1, c2 ->
                        com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.relativePath, c2.relativePath)
                    }
                )
            val finalChapter = validChapters.lastOrNull() ?: return false
            if (finalChapter.pageCount <= 0) return false
            val matchesFinalChapter = progress.lastReadChapterId == finalChapter.id ||
                (progress.lastReadChapterId == null && progress.chapterRelativePath == finalChapter.relativePath) ||
                (progress.lastReadChapterId == null && progress.chapterRelativePath.isBlank() && progress.lastReadChapterNumber == finalChapter.chapterNumber)
            return matchesFinalChapter && progress.pageIndex >= finalChapter.pageCount - 1
        }
    }

    /**
     * Extracts the single cover image byte payload from Chapter 1.cbz for [comicId].
     */
    suspend fun fetchCover(comicId: Long): CoverResult

    /**
     * Retrieves or extracts the cached cover image file for [comicId].
     */
    suspend fun getCoverFile(comicId: Long): CoverCacheResult

    /**
     * Releases an active consumer reference for an ephemeral cover file when reading completes.
     */
    suspend fun releaseCoverFile(file: java.io.File)

    /**
     * Observes a specific comic by its ID.
     */
    fun observeComicById(comicId: Long): Flow<ComicEntity?>

    /**
     * Verifies whether a chapter file exists on disk and is accessible via storage gateway.
     */
    suspend fun verifyChapterAvailable(chapterId: Long): ChapterAvailabilityResult

    /**
     * Observes the latest scan result produced by [syncLibrary].
     */
    fun observeLastScanResult(): Flow<LibraryScanResult?>

    /**
     * Opens/spools the CBZ archive for [chapterId] into a private seekable cache handle.
     */
    suspend fun openCbzArchive(chapterId: Long): com.example.kitsune.reader.CbzArchiveResult

    /**
     * Read-only lookup for an already-generated `cover.jpg` without opening CBZ or SAF.
     */
    suspend fun getExistingCoverFile(comicId: Long): java.io.File? = null

    /**
     * Stage B lazy CBZ discovery & chapter cataloging for a single comic opened in Comic Detail.
     */
    suspend fun indexComicChapters(comicId: Long): ComicIndexingResult = ComicIndexingResult.Success(0, emptyList())

    /**
     * Ensures that the `Comics` subfolder exists inside the root directory, creating it if needed.
     */
    suspend fun ensureComicsDirectory(): com.example.kitsune.storage.StorageResult<com.example.kitsune.storage.StorageEntry>
}

/**
 * Result of Stage B lazy chapter indexing for a single comic.
 */
sealed class ComicIndexingResult {
    data class Success(
        val validChapterCount: Int,
        val issues: List<com.example.kitsune.scanner.ComicScanIssue>
    ) : ComicIndexingResult()
    object ComicNotFound : ComicIndexingResult()
    object RootNotConfigured : ComicIndexingResult()
    object ComicDirectoryNotFound : ComicIndexingResult()
    data class PermissionDenied(val message: String) : ComicIndexingResult()
    data class Error(val reason: String) : ComicIndexingResult()
}

