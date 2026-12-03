package com.example.kitsune

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.state.ToggleableState
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.kitsune.core.RootFolderPreferences
import com.example.kitsune.data.CoverCacheManager
import com.example.kitsune.data.CoverCacheResult
import com.example.kitsune.data.CoverExtractor
import com.example.kitsune.data.DefaultLibraryRepository
import com.example.kitsune.data.KitsuneDatabase
import com.example.kitsune.data.LibraryRepository
import com.example.kitsune.data.SettingsRepository
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.data.entity.ReadingProgressEntity
import com.example.kitsune.data.entity.SettingsEntity
import com.example.kitsune.reader.CbzArchiveProvider
import com.example.kitsune.reader.CbzArchiveResult
import com.example.kitsune.scanner.CbzCatalogResult
import com.example.kitsune.scanner.CbzCataloger
import com.example.kitsune.scanner.CbzPageEntry
import com.example.kitsune.scanner.ComicScanIssue
import com.example.kitsune.scanner.ComicsDirectoryDetector
import com.example.kitsune.scanner.ComicsDirectoryState
import com.example.kitsune.scanner.DefaultCbzCataloger
import com.example.kitsune.scanner.DefaultChapterScanner
import com.example.kitsune.scanner.DefaultComicFolderScanner
import com.example.kitsune.scanner.DefaultComicsDirectoryDetector
import com.example.kitsune.scanner.DefaultLibraryScanner
import com.example.kitsune.scanner.IncrementalCbzCataloger
import com.example.kitsune.scanner.LibraryScanResult
import com.example.kitsune.storage.FakeStorageGateway
import com.example.kitsune.storage.MarkerEnsureResult
import com.example.kitsune.storage.StorageEntry
import com.example.kitsune.storage.StorageGateway
import com.example.kitsune.storage.StorageResult
import com.example.kitsune.ui.components.computeBookmarkMembershipDiff
import com.example.kitsune.ui.components.nextBookmarkToggleState
import com.example.kitsune.ui.screens.detail.ComicDetailViewModel
import com.example.kitsune.ui.screens.home.HomeViewModel
import com.example.kitsune.ui.screens.library.LibraryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ManualQaIntegratedImplementationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: KitsuneDatabase
    private lateinit var fakeStorage: FakeStorageGateway
    private lateinit var coversDir: File
    private val rootUri = "content://primary%3AKitsune"

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, KitsuneDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        fakeStorage = FakeStorageGateway(rootConfigured = true, permissionGranted = true)
        coversDir = tempFolder.newFolder("covers")
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        db.close()
    }

    @Test
    fun stageA_fourComics_generatesCoversAndMarkersWithoutFullCataloging_andStageBIndexesOnlyOpenedComic() = runTest {
        fakeStorage.addDirectory("Comics")
        val pngBytes = createPngBytes()
        val comicNames = listOf("Alpha", "Beta", "Gamma", "Delta")
        for (name in comicNames) {
            fakeStorage.addDirectory("Comics/$name")
            val cbz = buildZip(
                mapOf(
                    "__MACOSX/._001.png" to "junk".toByteArray(),
                    "001.png" to pngBytes,
                    "002.png" to pngBytes
                )
            )
            fakeStorage.addFile("Comics/$name/001.cbz", cbz, sizeBytes = cbz.size.toLong(), lastModifiedMillis = 1000L)
        }

        var fullCatalogerCalls = 0
        val catalogedPaths = mutableListOf<String>()
        val realCataloger = DefaultCbzCataloger(fakeStorage)
        val trackingCataloger = object : CbzCataloger {
            override fun catalogArchive(cbzRelativePath: String, fileMetadata: StorageEntry?): CbzCatalogResult {
                fullCatalogerCalls++
                catalogedPaths.add(cbzRelativePath)
                return realCataloger.catalogArchive(cbzRelativePath, fileMetadata)
            }
        }
        val incrementalCataloger = IncrementalCbzCataloger(trackingCataloger)
        val scanner = DefaultLibraryScanner(
            comicFolderScanner = DefaultComicFolderScanner(DefaultComicsDirectoryDetector(fakeStorage), fakeStorage),
            chapterScanner = DefaultChapterScanner(fakeStorage),
            cbzCataloger = incrementalCataloger
        )
        val extractor = CoverExtractor(fakeStorage, db.comicDao(), db.chapterDao())
        val cacheManager = CoverCacheManager(coversDir, extractor, db.comicDao(), db.chapterDao())
        val repo = DefaultLibraryRepository(
            libraryScanner = scanner,
            incrementalCataloger = incrementalCataloger,
            comicDao = db.comicDao(),
            chapterDao = db.chapterDao(),
            readingProgressDao = db.readingProgressDao(),
            coverExtractor = extractor,
            coverCacheManager = cacheManager,
            storageGateway = fakeStorage,
            cbzArchiveProvider = object : CbzArchiveProvider {
                override suspend fun openArchive(chapterId: Long) = CbzArchiveResult.ChapterMissing
            },
            database = db,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        // 1. Opening LibraryViewModel & HomeViewModel must NOT trigger scan or CBZ cataloging
        val rootPrefs = FakeRootPrefs(rootUri)
        val settingsRepo = FakeSettingsRepo()
        val detector = object : ComicsDirectoryDetector {
            override fun detectComicsDirectory() = ComicsDirectoryState.Ready(StorageEntry("Comics", "Comics", true), 4)
        }
        val libraryVm = LibraryViewModel(repo, rootPrefs, settingsRepo, detector, UnconfinedTestDispatcher(testScheduler))
        val homeVm = HomeViewModel(repo, rootPrefs)
        assertEquals(0, fullCatalogerCalls)
        assertNull(libraryVm.getExistingCoverFile(1L))
        assertNull(homeVm.getExistingCoverFile(1L))

        // 2. Manual Scan (Stage A)
        val scanResult = repo.syncLibrary(rootUri) as LibraryScanResult.Success
        assertEquals(4, scanResult.summary.comicsFoundCount)
        assertEquals(4, scanResult.summary.coversGeneratedCount)
        assertEquals(4, scanResult.summary.nomediaCreatedCount)
        assertEquals(4, scanResult.summary.noxmlCreatedCount)
        assertEquals(0, fullCatalogerCalls)
        assertEquals(0, db.chapterDao().getAllByComicId(1L).size)

        val comics = db.comicDao().getAllByRoot(rootUri)
        assertEquals(4, comics.size)

        // Verify 4 valid JPEG covers & markers in each comic folder (NOT in Comics/)
        assertTrue(fakeStorage.findEntry("Comics/.nomedia") is StorageResult.NotFound)
        assertTrue(fakeStorage.findEntry("Comics/.noxml") is StorageResult.NotFound)
        for (comic in comics) {
            val coverFile = repo.getExistingCoverFile(comic.id)
            assertTrue("Expected valid cover.jpg for ${comic.title}", coverFile != null && coverFile.exists())
            val bytes = coverFile!!.readBytes()
            assertTrue(bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte())
            assertTrue(fakeStorage.findEntry("${comic.relativePath}/.nomedia") is StorageResult.Success)
            assertTrue(fakeStorage.findEntry("${comic.relativePath}/.noxml") is StorageResult.Success)
        }

        // 3. Repeated Manual Scan is idempotent
        val rescan = repo.syncLibrary(rootUri) as LibraryScanResult.Success
        assertEquals(4, rescan.summary.coversUpToDateCount)
        assertEquals(0, rescan.summary.coversGeneratedCount)
        assertEquals(4, rescan.summary.nomediaAlreadyExistsCount)
        assertEquals(4, rescan.summary.noxmlAlreadyExistsCount)
        assertEquals(0, fullCatalogerCalls)

        // 4. Opening ComicDetailViewModel for Comic Alpha indexes ONLY Alpha
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val alpha = comics.first { it.title == "Alpha" }
        val detailVm = ComicDetailViewModel(alpha.id, repo)
        val detailState = kotlinx.coroutines.withTimeout(5_000) {
            detailVm.uiState.first {
                it is com.example.kitsune.ui.screens.detail.ComicDetailUiState.Success &&
                    !it.isIndexingChapters &&
                    it.chapters.isNotEmpty()
            }
        }
        assertTrue(detailState is com.example.kitsune.ui.screens.detail.ComicDetailUiState.Success)
        assertEquals(1, fullCatalogerCalls)
        assertEquals(listOf("Comics/Alpha/001.cbz"), catalogedPaths)
        assertEquals(1, db.chapterDao().getAllByComicId(alpha.id).size)
        val beta = comics.first { it.title == "Beta" }
        assertEquals(0, db.chapterDao().getAllByComicId(beta.id).size)
        // Confirm detailVm read-only cover lookup works
        assertTrue(detailVm.getExistingCoverFile(alpha.id) != null)
    }

    @Test
    fun stageA_errorIsolation_folderWithoutCbz_corruptCbz_andRenamedMarker() = runTest {
        fakeStorage.addDirectory("Comics")
        fakeStorage.addDirectory("Comics/GoodComic")
        fakeStorage.addDirectory("Comics/EmptyFolder")
        fakeStorage.addDirectory("Comics/CorruptComic")

        val pngBytes = createPngBytes()
        fakeStorage.addFile("Comics/GoodComic/01.cbz", buildZip(mapOf("p1.png" to pngBytes)), sizeBytes = 200L, lastModifiedMillis = 10L)
        fakeStorage.addFile("Comics/CorruptComic/01.cbz", "not_a_zip".toByteArray(), sizeBytes = 9L, lastModifiedMillis = 10L)

        // Simulate DocumentProvider renaming .noxml on CorruptComic
        val gatewayWithMarkerRejection = object : StorageGateway by fakeStorage {
            override fun ensureMarkerFile(parentRelativePath: String, fileName: String): MarkerEnsureResult {
                return if (parentRelativePath == "Comics/CorruptComic" && fileName == ".noxml") {
                    MarkerEnsureResult.Failed("Provider renamed '.noxml' to '.noxml.txt'")
                } else {
                    fakeStorage.ensureMarkerFile(parentRelativePath, fileName)
                }
            }
        }

        val scanner = DefaultLibraryScanner(
            comicFolderScanner = DefaultComicFolderScanner(DefaultComicsDirectoryDetector(gatewayWithMarkerRejection), gatewayWithMarkerRejection),
            chapterScanner = DefaultChapterScanner(gatewayWithMarkerRejection),
            cbzCataloger = IncrementalCbzCataloger(DefaultCbzCataloger(gatewayWithMarkerRejection))
        )
        val extractor = CoverExtractor(gatewayWithMarkerRejection, db.comicDao(), db.chapterDao())
        val cacheManager = CoverCacheManager(coversDir, extractor, db.comicDao(), db.chapterDao())
        val repo = DefaultLibraryRepository(
            libraryScanner = scanner,
            incrementalCataloger = IncrementalCbzCataloger(DefaultCbzCataloger(gatewayWithMarkerRejection)),
            comicDao = db.comicDao(),
            chapterDao = db.chapterDao(),
            readingProgressDao = db.readingProgressDao(),
            coverExtractor = extractor,
            coverCacheManager = cacheManager,
            storageGateway = gatewayWithMarkerRejection,
            cbzArchiveProvider = object : CbzArchiveProvider {
                override suspend fun openArchive(chapterId: Long) = CbzArchiveResult.ChapterMissing
            },
            database = db,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        val result = repo.syncLibrary(rootUri) as LibraryScanResult.Success
        // GoodComic + CorruptComic have candidate .cbz; EmptyFolder does NOT
        assertEquals(2, result.summary.comicsFoundCount)
        assertEquals(1, result.summary.coversGeneratedCount)
        assertEquals(1, result.summary.coversFailedCount)
        assertEquals(1, result.summary.noxmlCreatedCount)
        assertEquals(1, result.summary.noxmlFailedCount)

        // EmptyFolder must NOT be inserted as a new ComicEntity
        val dbComics = db.comicDao().getAllByRoot(rootUri)
        assertEquals(2, dbComics.size)
        assertFalse(dbComics.any { it.title == "EmptyFolder" })

        // GoodComic still got its cover & markers despite CorruptComic failures
        val goodComic = dbComics.first { it.title == "GoodComic" }
        assertTrue(repo.getExistingCoverFile(goodComic.id) != null)
        assertTrue(result.issues.any { it is ComicScanIssue.CoverGenerationError && it.comicRelativePath == "Comics/CorruptComic" })
        assertTrue(result.issues.any { it is ComicScanIssue.MarkerCreationError && it.markerName == ".noxml" })
    }

    @Test
    fun issueH_bookmarkPickerTriStateAndRepositoryMembershipDiff_preservePartialAndComics() = runTest {
        // Pure tri-state transition checks
        assertEquals(ToggleableState.On, nextBookmarkToggleState(ToggleableState.Off))
        assertEquals(ToggleableState.Off, nextBookmarkToggleState(ToggleableState.On))
        assertEquals(ToggleableState.On, nextBookmarkToggleState(ToggleableState.Indeterminate))

        val initial = mapOf(
            1L to ToggleableState.On,
            2L to ToggleableState.Indeterminate,
            3L to ToggleableState.Off
        )
        // User unchecks 1, leaves 2 untouched, checks 3
        val current = mapOf(
            1L to ToggleableState.Off,
            2L to ToggleableState.Indeterminate,
            3L to ToggleableState.On
        )
        val (addIds, removeIds) = computeBookmarkMembershipDiff(initial, current)
        assertEquals(setOf(3L), addIds)
        assertEquals(setOf(1L), removeIds)
        assertFalse(2L in addIds || 2L in removeIds)

        // Database integration test
        val scanner = DefaultLibraryScanner(
            DefaultComicFolderScanner(DefaultComicsDirectoryDetector(fakeStorage), fakeStorage),
            DefaultChapterScanner(fakeStorage),
            DefaultCbzCataloger(fakeStorage)
        )
        val extractor = CoverExtractor(fakeStorage, db.comicDao(), db.chapterDao())
        val cacheManager = CoverCacheManager(coversDir, extractor, db.comicDao(), db.chapterDao())
        val repo = DefaultLibraryRepository(
            libraryScanner = scanner,
            incrementalCataloger = IncrementalCbzCataloger(DefaultCbzCataloger(fakeStorage)),
            comicDao = db.comicDao(),
            chapterDao = db.chapterDao(),
            readingProgressDao = db.readingProgressDao(),
            coverExtractor = extractor,
            coverCacheManager = cacheManager,
            storageGateway = fakeStorage,
            cbzArchiveProvider = object : CbzArchiveProvider {
                override suspend fun openArchive(chapterId: Long) = CbzArchiveResult.ChapterMissing
            },
            database = db,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        val c1 = db.comicDao().insert(ComicEntity(rootUriString = rootUri, relativePath = "Comics/C1", title = "C1"))
        val c2 = db.comicDao().insert(ComicEntity(rootUriString = rootUri, relativePath = "Comics/C2", title = "C2"))
        val colFav = repo.createBookmarkCollection("Favorites")
        val colLn = repo.createBookmarkCollection("LN")
        val colResearch = repo.createBookmarkCollection("Research")

        repo.addComicsToCollection(colFav, listOf(c1, c2))
        repo.addComicToCollection(colLn, c1)

        val counts = repo.getBookmarkMembershipCountsForComics(listOf(c1, c2))
        assertEquals(2, counts[colFav])
        assertEquals(1, counts[colLn])
        assertNull(counts[colResearch])

        // Save diff: add Research, remove Favorites, keep LN untouched (partial)
        repo.updateBookmarkMemberships(
            comicIds = listOf(c1, c2),
            addCollectionIds = setOf(colResearch),
            removeCollectionIds = setOf(colFav)
        )

        val c1Cols = repo.observeCollectionsForComic(c1).first().map { it.id }.toSet()
        val c2Cols = repo.observeCollectionsForComic(c2).first().map { it.id }.toSet()
        assertEquals(setOf(colLn, colResearch), c1Cols)
        assertEquals(setOf(colResearch), c2Cols)
        assertEquals(2, db.comicDao().getAllByRoot(rootUri).size)
    }

    @Test
    fun stageA_existingFolderWithoutCbzPreservesUserData_andDeletedFolderOrphansOnlyTargetRoot() = runTest {
        val rootUri2 = "content://primary%3ASecondRoot"
        // Use a mutable map-backed gateway so we can remove files and then remove the folder itself
        var comicAFolderExists = true
        var comicACbzExists = true
        val pngBytes = createPngBytes()
        val cbzBytes = buildZip(mapOf("001.png" to pngBytes))

        val dynamicGateway = object : StorageGateway {
            private val backing = FakeStorageGateway(rootConfigured = true, permissionGranted = true).apply {
                addDirectory("Comics")
                addDirectory("Comics/ComicA")
                addFile("Comics/ComicA/001.cbz", cbzBytes, sizeBytes = cbzBytes.size.toLong(), lastModifiedMillis = 100L)
            }

            override fun getRootState() = backing.getRootState()
            override fun listChildren(parentRelativePath: String): StorageResult<List<StorageEntry>> {
                if (parentRelativePath == "Comics") {
                    return if (comicAFolderExists) {
                        StorageResult.Success(listOf(StorageEntry("ComicA", "Comics/ComicA", isDirectory = true)))
                    } else {
                        StorageResult.Success(emptyList())
                    }
                }
                if (parentRelativePath == "Comics/ComicA") {
                    if (!comicAFolderExists) return StorageResult.NotFound("Comics/ComicA")
                    return if (comicACbzExists) {
                        backing.listChildren("Comics/ComicA")
                    } else {
                        StorageResult.Success(emptyList())
                    }
                }
                return backing.listChildren(parentRelativePath)
            }

            override fun findEntry(relativePath: String): StorageResult<StorageEntry> {
                if (relativePath == "Comics/ComicA" && !comicAFolderExists) return StorageResult.NotFound(relativePath)
                if (relativePath == "Comics/ComicA/001.cbz" && !comicACbzExists) return StorageResult.NotFound(relativePath)
                return backing.findEntry(relativePath)
            }

            override fun openInputStream(relativePath: String) = backing.openInputStream(relativePath)
            override fun openOutputStream(relativePath: String) = backing.openOutputStream(relativePath)
            override fun openFileDescriptor(relativePath: String, mode: String) = backing.openFileDescriptor(relativePath, mode)
            override fun createDirectory(parentRelativePath: String, directoryName: String) = backing.createDirectory(parentRelativePath, directoryName)
            override fun createFile(parentRelativePath: String, fileName: String, mimeType: String) = backing.createFile(parentRelativePath, fileName, mimeType)
        }

        val scanner = DefaultLibraryScanner(
            DefaultComicFolderScanner(DefaultComicsDirectoryDetector(dynamicGateway), dynamicGateway),
            DefaultChapterScanner(dynamicGateway),
            DefaultCbzCataloger(dynamicGateway)
        )
        val extractor = CoverExtractor(dynamicGateway, db.comicDao(), db.chapterDao())
        val cacheManager = CoverCacheManager(coversDir, extractor, db.comicDao(), db.chapterDao())
        val repo = DefaultLibraryRepository(
            libraryScanner = scanner,
            incrementalCataloger = IncrementalCbzCataloger(DefaultCbzCataloger(dynamicGateway)),
            comicDao = db.comicDao(),
            chapterDao = db.chapterDao(),
            readingProgressDao = db.readingProgressDao(),
            coverExtractor = extractor,
            coverCacheManager = cacheManager,
            storageGateway = dynamicGateway,
            cbzArchiveProvider = object : CbzArchiveProvider {
                override suspend fun openArchive(chapterId: Long) = CbzArchiveResult.ChapterMissing
            },
            database = db,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler)
        )

        // Initial scan on rootUri creates ComicA + cover.jpg
        val initialScan = repo.syncLibrary(rootUri) as LibraryScanResult.Success
        assertEquals(1, initialScan.summary.comicsFoundCount)
        val comicA = db.comicDao().getAllByRoot(rootUri).first()
        val coverBefore = repo.getExistingCoverFile(comicA.id)
        assertTrue("Initial cover.jpg must exist", coverBefore != null && coverBefore.exists())

        // Seed ReadingProgress, Bookmark, Category for ComicA, plus an independent comic on rootUri2
        repo.saveReadingProgress(
            ReadingProgressEntity(
                comicId = comicA.id,
                lastReadChapterId = null,
                lastReadChapterNumber = 1,
                chapterRelativePath = "Comics/ComicA/001.cbz",
                pageIndex = 7
            )
        )
        val bookmarkId = repo.createBookmarkCollection("KeepMe")
        repo.addComicToCollection(bookmarkId, comicA.id)

        val otherRootComicId = db.comicDao().insert(
            ComicEntity(rootUriString = rootUri2, relativePath = "Comics/ComicA", title = "OtherRootComic")
        )

        // ── Scenario 1: Folder still exists, but all .cbz files are removed ──
        comicACbzExists = false
        val emptyFolderScan = repo.syncLibrary(rootUri) as LibraryScanResult.Success
        assertEquals(0, emptyFolderScan.summary.comicsFoundCount)

        // ComicA, progress, bookmark, category, and existing cover.jpg MUST all be preserved
        assertEquals(1, db.comicDao().getAllByRoot(rootUri).size)
        assertEquals(7, repo.getReadingProgress(comicA.id)?.pageIndex)
        assertEquals(listOf(bookmarkId), repo.observeCollectionsForComic(comicA.id).first().map { it.id })
        assertTrue("Existing cover.jpg must NOT be cleaned up while folder exists", coverBefore!!.exists())

        // ── Scenario 2: Folder ComicA is genuinely deleted from rootUri ──
        comicAFolderExists = false
        val deletedFolderScan = repo.syncLibrary(rootUri)
        assertTrue(deletedFolderScan is LibraryScanResult.EmptyComicsDirectory)

        // ComicA is reconciled as orphan on rootUri, cover cleaned up, while rootUri2 is untouched
        assertEquals(0, db.comicDao().getAllByRoot(rootUri).size)
        assertFalse("Orphaned cover.jpg must be cleaned up after folder deletion", coverBefore.exists())
        assertEquals(1, db.comicDao().getAllByRoot(rootUri2).size)
        assertEquals(otherRootComicId, db.comicDao().getAllByRoot(rootUri2).first().id)
    }

    private fun createPngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(12, 18, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun buildZip(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private class FakeRootPrefs(initial: String?) : RootFolderPreferences {
        private val flow = MutableStateFlow(initial)
        override fun getRootUriString(): String? = flow.value
        override fun setRootUriString(uriString: String?) { flow.value = uriString }
        override fun observeRootUriString(): Flow<String?> = flow
    }

    private class FakeSettingsRepo : SettingsRepository {
        private val flow = MutableStateFlow(SettingsEntity())
        override fun observeSettings(): Flow<SettingsEntity> = flow
        override suspend fun setGridColumns(columns: Int) {}
        override suspend fun setReaderMode(readerMode: String) {}
        override suspend fun setReadingDirection(readingDirection: String) {}
        override suspend fun setPageFit(pageFit: String) {}
        override suspend fun setTheme(theme: String) {}
        override suspend fun setReadingMode(readingMode: String) {}
        override suspend fun setKeepScreenAwake(keepScreenAwake: Boolean) {}
    }
}
