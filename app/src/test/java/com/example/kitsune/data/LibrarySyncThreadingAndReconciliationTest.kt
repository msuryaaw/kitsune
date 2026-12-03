package com.example.kitsune.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.kitsune.data.entity.ChapterEntity
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.data.entity.ReadingProgressEntity
import com.example.kitsune.reader.DefaultCbzArchiveProvider
import com.example.kitsune.scanner.CbzCatalogResult
import com.example.kitsune.scanner.CbzPageEntry
import com.example.kitsune.scanner.ComicsDirectoryDetector
import com.example.kitsune.scanner.ComicsDirectoryState
import com.example.kitsune.scanner.DefaultCbzCataloger
import com.example.kitsune.scanner.DefaultChapterScanner
import com.example.kitsune.scanner.DefaultComicFolderScanner
import com.example.kitsune.scanner.DefaultComicsDirectoryDetector
import com.example.kitsune.scanner.DiscoveredChapter
import com.example.kitsune.scanner.DiscoveredComicFolder
import com.example.kitsune.scanner.IncrementalCbzCataloger
import com.example.kitsune.scanner.LibraryScanResult
import com.example.kitsune.scanner.LibraryScanner
import com.example.kitsune.scanner.ScanSummary
import com.example.kitsune.scanner.ScannedChapter
import com.example.kitsune.scanner.ScannedComic
import com.example.kitsune.storage.FakeStorageGateway
import com.example.kitsune.storage.StorageEntry
import com.example.kitsune.core.RootFolderPreferences
import com.example.kitsune.ui.screens.library.FakeLibraryRepository
import com.example.kitsune.ui.screens.library.FakeSettingsRepository
import com.example.kitsune.ui.screens.library.LibraryUiState
import com.example.kitsune.ui.screens.library.LibraryViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LibrarySyncThreadingAndReconciliationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: KitsuneDatabase
    private lateinit var coverCacheDir: File
    private lateinit var storageGateway: FakeStorageGateway
    private lateinit var fakeScanner: MutableFakeLibraryScanner
    private lateinit var repo: DefaultLibraryRepository
    private val rootUri = "content://primary%3AKitsune"

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kitsune-test-io-thread")
    }
    private val testIoDispatcher = ioExecutor.asCoroutineDispatcher()

    private class MutableFakeLibraryScanner : LibraryScanner {
        var nextResult: LibraryScanResult = LibraryScanResult.EmptyComicsDirectory
        var lastThreadName: String? = null
        var onScan: (() -> Unit)? = null

        override fun scanLibrary(): LibraryScanResult {
            lastThreadName = Thread.currentThread().name
            onScan?.invoke()
            return nextResult
        }
    }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, KitsuneDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        storageGateway = FakeStorageGateway()
        coverCacheDir = tempFolder.newFolder("covers")
        fakeScanner = MutableFakeLibraryScanner()
        val incremental = IncrementalCbzCataloger(DefaultCbzCataloger(storageGateway))
        val coverExtractor = CoverExtractor(storageGateway, db.comicDao(), db.chapterDao())
        val coverCache = CoverCacheManager(coverCacheDir, coverExtractor, db.comicDao(), db.chapterDao())
        val archiveProvider = DefaultCbzArchiveProvider(tempFolder.newFolder("spool"), storageGateway, db.chapterDao())

        repo = DefaultLibraryRepository(
            libraryScanner = fakeScanner,
            incrementalCataloger = incremental,
            comicDao = db.comicDao(),
            chapterDao = db.chapterDao(),
            readingProgressDao = db.readingProgressDao(),
            coverExtractor = coverExtractor,
            coverCacheManager = coverCache,
            storageGateway = storageGateway,
            cbzArchiveProvider = archiveProvider,
            database = db,
            applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            ioDispatcher = testIoDispatcher
        )
    }

    @After
    fun tearDown() {
        db.close()
        ioExecutor.shutdownNow()
    }

    private fun buildScannedComic(index: Int): ScannedComic {
        val path = "Comics/Comic $index"
        val entry = StorageEntry("Comic $index", path, isDirectory = true)
        val chPath = "$path/Chapter 1.cbz"
        val chEntry = StorageEntry("Chapter 1.cbz", chPath, isDirectory = false, sizeBytes = 1024L, lastModifiedMillis = 1000L)
        val discoveredCh = DiscoveredChapter("Chapter 1.cbz", chPath, 1, chEntry)
        val catalog = CbzCatalogResult.Success(chPath, listOf(CbzPageEntry("001.jpg", 1)))
        return ScannedComic(
            folder = DiscoveredComicFolder("Comic $index", path, "Comic $index", entry),
            chapters = listOf(ScannedChapter(discoveredCh, catalog)),
            rejectedFiles = emptyList(),
            issues = emptyList()
        )
    }

    private suspend fun seedEightComicsWithStateAndCoverCache(): List<Long> {
        val colId = repo.createBookmarkCollection("Reading List")
        val ids = mutableListOf<Long>()
        for (i in 1..8) {
            val path = "Comics/Comic $i"
            val comicId = db.comicDao().insert(
                ComicEntity(rootUriString = rootUri, relativePath = path, title = "Comic $i", coverEntryPath = "001.jpg")
            )
            val chId = db.chapterDao().insert(
                ChapterEntity(
                    comicId = comicId,
                    relativePath = "$path/Chapter 1.cbz",
                    chapterNumber = 1,
                    displayName = "Chapter 1.cbz",
                    pageCount = 10,
                    fileSize = 1024L,
                    lastModifiedAt = 1000L,
                    isValid = true
                )
            )
            db.readingProgressDao().save(
                ReadingProgressEntity(
                    comicId = comicId,
                    lastReadChapterId = chId,
                    lastReadChapterNumber = 1,
                    chapterRelativePath = "$path/Chapter 1.cbz",
                    pageIndex = i
                )
            )
            repo.addComicToCollection(colId, comicId)
            File(coverCacheDir, "cover_${comicId}_hash123.jpg").writeText("cover-$i")
            ids.add(comicId)
        }
        return ids
    }

    @Test
    fun syncLibrary_and_ensureComicsDirectory_executeBlockingIoOnIoDispatcher() = runTest {
        fakeScanner.nextResult = LibraryScanResult.EmptyComicsDirectory
        repo.ensureComicsDirectory()
        repo.syncLibrary(rootUri)

        assertTrue(
            "Expected IO thread, got ${fakeScanner.lastThreadName}",
            fakeScanner.lastThreadName?.startsWith("kitsune-test-io-thread") == true
        )
    }

    @Test
    fun syncLibrary_reconciles4Of8DeletedFolders_preservesRemainingState_andCleansOrphanCovers() = runTest {
        val allIds = seedEightComicsWithStateAndCoverCache()
        assertEquals(8, db.comicDao().getAllByRoot(rootUri).size)

        // Scan finds only comics 1..4 (5..8 deleted from filesystem)
        val survivingScanned = (1..4).map { buildScannedComic(it) }
        fakeScanner.nextResult = LibraryScanResult.Success(
            comics = survivingScanned,
            issues = emptyList(),
            summary = ScanSummary(
                totalComicFoldersDiscovered = 4,
                validComicsCount = 4,
                totalChaptersDiscovered = 4,
                totalValidChaptersCount = 4,
                totalCorruptArchivesCount = 0,
                totalEmptyArchivesCount = 0,
                totalRejectedFilesCount = 0,
                comicsMissingFirstChapterCount = 0
            )
        )

        val result = repo.syncLibrary(rootUri)
        assertTrue(result is LibraryScanResult.Success)

        val remaining = db.comicDao().getAllByRoot(rootUri)
        assertEquals(4, remaining.size)
        assertEquals(setOf("Comic 1", "Comic 2", "Comic 3", "Comic 4"), remaining.map { it.title }.toSet())

        // Remaining 4 comics preserve chapters, reading progress, bookmark memberships, and cover cache
        for (i in 0..3) {
            val id = allIds[i]
            assertEquals(1, db.chapterDao().getAllByComicId(id).size)
            val progress = db.readingProgressDao().getByComicId(id)
            assertNotNull(progress)
            assertEquals(i + 1, progress?.pageIndex)
            assertEquals(1, repo.getCollectionsForComic(id).size)
            assertTrue(File(coverCacheDir, "cover_${id}_hash123.jpg").exists())
        }

        // Deleted 4 comics have cover cache cleaned up
        for (i in 4..7) {
            val id = allIds[i]
            assertFalse(File(coverCacheDir, "cover_${id}_hash123.jpg").exists())
        }
    }

    @Test
    fun syncLibrary_validEmptyScan_reconcilesAll8ComicsInRoot_andCleansCoverCache() = runTest {
        val allIds = seedEightComicsWithStateAndCoverCache()
        assertEquals(8, db.comicDao().getAllByRoot(rootUri).size)

        fakeScanner.nextResult = LibraryScanResult.EmptyComicsDirectory
        val result = repo.syncLibrary(rootUri)
        assertTrue(result is LibraryScanResult.EmptyComicsDirectory)

        assertEquals(0, db.comicDao().getAllByRoot(rootUri).size)
        for (id in allIds) {
            assertEquals(0, db.chapterDao().getAllByComicId(id).size)
            assertFalse(File(coverCacheDir, "cover_${id}_hash123.jpg").exists())
        }
    }

    @Test
    fun syncLibrary_validEmptyScan_onOneRoot_doesNotTouchOtherRootComicsOrCoverCaches() = runTest {
        val root1Ids = seedEightComicsWithStateAndCoverCache()
        val otherRoot = "content://secondary%3AOtherKitsune"
        val otherComicId = db.comicDao().insert(
            ComicEntity(rootUriString = otherRoot, relativePath = "Comics/Other", title = "Other Comic", coverEntryPath = "001.jpg")
        )
        val otherCoverFile = File(coverCacheDir, "cover_${otherComicId}_hash123.jpg").apply {
            writeText("other-cover")
        }

        // Empty scan on rootUri only
        fakeScanner.nextResult = LibraryScanResult.EmptyComicsDirectory
        repo.syncLibrary(rootUri)

        // rootUri comics and caches removed
        assertEquals(0, db.comicDao().getAllByRoot(rootUri).size)
        for (id in root1Ids) {
            assertFalse(File(coverCacheDir, "cover_${id}_hash123.jpg").exists())
        }

        // otherRoot comic and its cover cache remain intact
        val otherComics = db.comicDao().getAllByRoot(otherRoot)
        assertEquals(1, otherComics.size)
        assertEquals("Other Comic", otherComics[0].title)
        assertTrue(otherCoverFile.exists())
    }

    @Test
    fun syncLibrary_failureStates_and_cancellation_doNotDeleteExistingComics() = runTest {
        seedEightComicsWithStateAndCoverCache()

        val failureResults = listOf(
            LibraryScanResult.PermissionDenied("Revoked"),
            LibraryScanResult.RootNotConfigured,
            LibraryScanResult.ComicsDirectoryNotFound,
            LibraryScanResult.Error(RuntimeException("SAF query failed"))
        )

        for (failure in failureResults) {
            fakeScanner.nextResult = failure
            repo.syncLibrary(rootUri)
            assertEquals(8, db.comicDao().getAllByRoot(rootUri).size)
        }

        // Cancellation during scan does not delete comics
        fakeScanner.onScan = { throw CancellationException("Cancelled") }
        var caughtCancel = false
        try {
            repo.syncLibrary(rootUri)
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)
        assertEquals(8, db.comicDao().getAllByRoot(rootUri).size)
    }

    @Test
    fun libraryViewModel_keepsExistingGridVisibleDuringRefresh_andRunsDetectorOnIoDispatcher() = runTest {
        val mainDispatcher = UnconfinedTestDispatcher(testScheduler)
        Dispatchers.setMain(mainDispatcher)
        try {
            val rootPrefs = object : RootFolderPreferences {
                val flow = MutableStateFlow<String?>(rootUri)
                override fun getRootUriString(): String? = flow.value
                override fun setRootUriString(uriString: String?) { flow.value = uriString }
                override fun observeRootUriString(): Flow<String?> = flow
            }
            val settingsRepo = FakeSettingsRepository()
            var detectorThreadName: String? = null
            val detectorDone = CompletableDeferred<Unit>()
            val detector = object : ComicsDirectoryDetector {
                override fun detectComicsDirectory(): ComicsDirectoryState {
                    detectorThreadName = Thread.currentThread().name
                    detectorDone.complete(Unit)
                    return ComicsDirectoryState.Empty(StorageEntry("Comics", "Comics", true))
                }
            }

            val existingComics = (1..8).map {
                ComicEntity(id = it.toLong(), rootUriString = rootUri, relativePath = "Comics/C$it", title = "Comic $it")
            }
            val baseRepo = FakeLibraryRepository()
            baseRepo.comicsByRoot.value = mapOf(rootUri to existingComics)
            var syncCalls = 0
            val fakeRepo = object : LibraryRepository by baseRepo {
                override suspend fun syncLibrary(rootUri: String): LibraryScanResult {
                    syncCalls++
                    return LibraryScanResult.EmptyComicsDirectory
                }
            }

            val vm = LibraryViewModel(fakeRepo, rootPrefs, settingsRepo, detector, testIoDispatcher)
            val collectJob = launch(mainDispatcher) { vm.uiState.collect() }

            // LibraryViewModel does NOT trigger auto-scan and displays existing 8 comics immediately
            val initialState = vm.uiState.value as LibraryUiState.Success
            assertEquals(8, initialState.comics.size)
            assertEquals(0, syncCalls)
            assertFalse(initialState.isRefreshing)

            // Reactive DB update from external Settings Scan -> 4 comics visible
            baseRepo.comicsByRoot.value = mapOf(rootUri to existingComics.take(4))
            val completedState = vm.uiState.value as LibraryUiState.Success
            assertEquals(4, completedState.comics.size)
            assertFalse(completedState.isRefreshing)

            // Verify detector runs on IO dispatcher when DB is empty
            baseRepo.comicsByRoot.value = emptyMap()
            detectorDone.await()
            assertTrue(
                "Expected IO thread, got $detectorThreadName",
                detectorThreadName?.startsWith("kitsune-test-io-thread") == true
            )

            collectJob.cancel()
        } finally {
            Dispatchers.resetMain()
        }
    }
}
