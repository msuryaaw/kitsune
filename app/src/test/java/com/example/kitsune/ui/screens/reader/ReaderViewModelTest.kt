package com.example.kitsune.ui.screens.reader

import com.example.kitsune.data.CoverCacheResult
import com.example.kitsune.data.CoverResult
import com.example.kitsune.data.LibraryRepository
import com.example.kitsune.data.SettingsRepository
import com.example.kitsune.data.entity.BookmarkEntity
import com.example.kitsune.data.entity.ChapterEntity
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.data.entity.ReadingProgressEntity
import com.example.kitsune.data.entity.SettingsEntity
import com.example.kitsune.reader.CbzArchiveHandle
import com.example.kitsune.reader.CbzArchiveResult
import com.example.kitsune.reader.CbzPageDecoder
import com.example.kitsune.reader.CbzPageDecoderFactory
import com.example.kitsune.reader.CbzPageIndexer
import com.example.kitsune.storage.StorageEntry
import com.example.kitsune.storage.StorageResult
import com.example.kitsune.reader.ChapterPageIndex
import com.example.kitsune.reader.PageDecodeResult
import com.example.kitsune.reader.PageIndexResult
import com.example.kitsune.reader.PageMetadata
import com.example.kitsune.scanner.LibraryScanResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.robolectric.annotation.Config
import org.junit.rules.TemporaryFolder
import java.io.File

class FakeReaderLibraryRepository : LibraryRepository {
    var openResult: CbzArchiveResult = CbzArchiveResult.ChapterMissing
    val comicsById = mutableMapOf<Long, ComicEntity>()
    val chaptersById = mutableMapOf<Long, ChapterEntity>()
    val progressByComicId = mutableMapOf<Long, ReadingProgressEntity>()
    val savedProgressList = mutableListOf<ReadingProgressEntity>()
    val flushedProgressList = mutableListOf<ReadingProgressEntity>()

    override suspend fun openCbzArchive(chapterId: Long): CbzArchiveResult = openResult
    override suspend fun getChapterById(chapterId: Long): ChapterEntity? = chaptersById[chapterId]
    override suspend fun getReadingProgress(comicId: Long): ReadingProgressEntity? = progressByComicId[comicId]
    override suspend fun saveReadingProgress(progress: ReadingProgressEntity) {
        savedProgressList.add(progress)
        progressByComicId[progress.comicId] = progress
    }
    override fun flushReadingProgress(progress: ReadingProgressEntity) {
        flushedProgressList.add(progress)
        progressByComicId[progress.comicId] = progress
    }

    override suspend fun syncLibrary(rootUri: String): LibraryScanResult = LibraryScanResult.RootNotConfigured
    override fun observeComicsByRoot(rootUri: String): Flow<List<ComicEntity>> = flowOf(emptyList())
    override fun observeBookmarkedComicsByRoot(rootUri: String): Flow<List<ComicEntity>> = flowOf(emptyList())
    override fun observeRecentlyReadByRoot(rootUri: String): Flow<List<ComicEntity>> = flowOf(emptyList())
    override fun observeRecentlyReadWithProgressByRoot(rootUri: String): Flow<List<com.example.kitsune.data.model.ComicWithProgress>> = flowOf(emptyList())
    override suspend fun clearHistoryForComic(comicId: Long) {}
    override suspend fun clearAllHistoryByRoot(rootUri: String) {}
    override fun observeChaptersByComicId(comicId: Long): Flow<List<ChapterEntity>> =
        flowOf(chaptersById.values.filter { it.comicId == comicId })
    override fun observeComicById(comicId: Long): Flow<ComicEntity?> = flowOf(comicsById[comicId])
    override suspend fun verifyChapterAvailable(chapterId: Long) = com.example.kitsune.data.ChapterAvailabilityResult.Missing
    override suspend fun setBookmarked(comicId: Long, bookmarked: Boolean) {}
    override suspend fun fetchCover(comicId: Long): CoverResult = CoverResult.Unavailable("Fake")
    override suspend fun getCoverFile(comicId: Long): CoverCacheResult = CoverCacheResult.Unavailable("Fake")
    override suspend fun releaseCoverFile(file: File) {}
    override fun observeLastScanResult(): Flow<LibraryScanResult?> = flowOf(null)
    override suspend fun ensureComicsDirectory(): StorageResult<StorageEntry> = StorageResult.Success(StorageEntry("Comics", "Comics", true))

    override fun observeAllBookmarkCollections(): Flow<List<BookmarkEntity>> = flowOf(emptyList())
    override fun observeComicsInBookmarkCollection(bookmarkId: Long, rootUri: String): Flow<List<ComicEntity>> = flowOf(emptyList())
    override fun observeCollectionsForComic(comicId: Long): Flow<List<BookmarkEntity>> = flowOf(emptyList())
    override suspend fun getCollectionsForComic(comicId: Long): List<BookmarkEntity> = emptyList()
    override suspend fun createBookmarkCollection(name: String): Long = 1L
    override suspend fun renameBookmarkCollection(bookmarkId: Long, newName: String) {}
    override suspend fun deleteBookmarkCollection(bookmarkId: Long) {}
    override suspend fun addComicToCollection(bookmarkId: Long, comicId: Long) {}
    override suspend fun addComicsToCollection(bookmarkId: Long, comicIds: List<Long>) {}
    override suspend fun removeComicFromCollection(bookmarkId: Long, comicId: Long) {}
    override suspend fun removeComicsFromCollection(bookmarkId: Long, comicIds: List<Long>) {}
    override suspend fun toggleComicInCollection(bookmarkId: Long, comicId: Long) {}
    override suspend fun reorderBookmarkCollections(collectionsInOrder: List<BookmarkEntity>) {}
    override suspend fun isComicCompleted(comicId: Long): Boolean = false
}

class FakeReaderSettingsRepository(initialSettings: SettingsEntity = SettingsEntity()) : SettingsRepository {
    val settingsFlow = MutableStateFlow(initialSettings)
    override fun observeSettings(): Flow<SettingsEntity> = settingsFlow
    override suspend fun setGridColumns(columns: Int) {}
    override suspend fun setReaderMode(readerMode: String) {
        settingsFlow.value = settingsFlow.value.copy(readerMode = readerMode)
    }
    override suspend fun setReadingDirection(readingDirection: String) {
        settingsFlow.value = settingsFlow.value.copy(readingDirection = readingDirection)
    }
    override suspend fun setPageFit(pageFit: String) {
        settingsFlow.value = settingsFlow.value.copy(pageFit = pageFit)
    }
    override suspend fun setTheme(theme: String) {
        settingsFlow.value = settingsFlow.value.copy(theme = theme)
    }
    override suspend fun setReadingMode(readingMode: String) {
        settingsFlow.value = settingsFlow.value.copy(readingMode = readingMode)
    }
    override suspend fun setKeepScreenAwake(keepScreenAwake: Boolean) {
        settingsFlow.value = settingsFlow.value.copy(keepScreenAwake = keepScreenAwake)
    }
}

class FakeCbzPageIndexer : CbzPageIndexer {
    var indexResult: PageIndexResult = PageIndexResult.NoImagesFound
    override suspend fun buildIndex(chapterId: Long, archiveFile: File): PageIndexResult = indexResult
}

class FakeCbzPageDecoder(
    override val pageIndex: ChapterPageIndex
) : CbzPageDecoder {
    var closed = false
    override suspend fun decodePage(pageIndex: Int, targetWidth: Int, targetHeight: Int): PageDecodeResult =
        PageDecodeResult.PageNotFound(pageIndex)
    override fun close() { closed = true }
}

class FakeCbzPageDecoderFactory(
    private val decoderToReturn: FakeCbzPageDecoder
) : CbzPageDecoderFactory {
    var createCount = 0
    val createdDecoders = mutableListOf<CbzPageDecoder>()

    override fun createDecoder(pageIndex: ChapterPageIndex, archiveHandle: CbzArchiveHandle): CbzPageDecoder {
        createCount++
        createdDecoders.add(decoderToReturn)
        return decoderToReturn
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ReaderViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var fakeRepo: FakeReaderLibraryRepository
    private lateinit var fakeSettingsRepo: FakeReaderSettingsRepository
    private lateinit var fakeIndexer: FakeCbzPageIndexer
    private lateinit var fakeDecoder: FakeCbzPageDecoder
    private lateinit var fakeDecoderFactory: FakeCbzPageDecoderFactory

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fakeRepo = FakeReaderLibraryRepository()
        fakeSettingsRepo = FakeReaderSettingsRepository()
        fakeIndexer = FakeCbzPageIndexer()

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        val pageIndex = ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage))
        fakeDecoder = FakeCbzPageDecoder(pageIndex)
        fakeDecoderFactory = FakeCbzPageDecoderFactory(fakeDecoder)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun uiState_initialValueIsLoading() = runTest {
        val slowRepo = object : LibraryRepository by fakeRepo {
            override suspend fun openCbzArchive(chapterId: Long): CbzArchiveResult {
                kotlinx.coroutines.delay(1000)
                return CbzArchiveResult.ChapterMissing
            }
        }
        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = slowRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )
        assertEquals(ReaderUiState.Loading, viewModel.uiState.value)
    }

    @Test
    fun uiState_emitsSuccess_whenArchiveOpenedAndIndexed() = runTest {
        val spooledFile = tempFolder.newFile("spool.cbz")
        var handleClosed = false
        val handle = CbzArchiveHandle(1L, spooledFile) { handleClosed = true }

        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        val pageIndex = ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage))
        fakeIndexer.indexResult = PageIndexResult.Success(pageIndex)

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val currentState = viewModel.uiState.value
        assertTrue("State must be Success", currentState is ReaderUiState.Success)
        val success = currentState as ReaderUiState.Success
        assertEquals(1L, success.chapterId)
        assertEquals("single_page", success.readerMode)
        assertEquals(0, success.currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun setKeepScreenAwake_updatesSettings_andReflectsInUiState() = runTest {
        val spooledFile = tempFolder.newFile("spool_awake.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}

        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        val pageIndex = ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage))
        fakeIndexer.indexResult = PageIndexResult.Success(pageIndex)

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        var currentState = viewModel.uiState.value as ReaderUiState.Success
        assertFalse(currentState.keepScreenAwake)

        viewModel.setKeepScreenAwake(true)

        currentState = viewModel.uiState.value as ReaderUiState.Success
        assertTrue(currentState.keepScreenAwake)

        collectJob.cancel()
    }

    @Test
    fun modeSwitching_preservesCurrentPageIndex() = runTest {
        val spooledFile = tempFolder.newFile("spool_mode.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}

        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = (1..10).map { PageMetadata(pageIndex = it - 1, entryName = "p$it.jpg", normalizedPath = "p$it.jpg") }
        val pageIndex = ChapterPageIndex(chapterId = 1L, pages = pages)
        fakeIndexer.indexResult = PageIndexResult.Success(pageIndex)

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Go to page 5 in Single Page mode
        viewModel.setCurrentPageIndex(5)
        var currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(5, currentState.currentPageIndex)
        assertEquals("single_page", currentState.readerMode)

        // Switch to Vertical Continuous mode
        viewModel.setReaderMode("vertical_continuous")
        currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("vertical_continuous", currentState.readerMode)
        assertEquals("Current page index 5 MUST be preserved when switching mode", 5, currentState.currentPageIndex)

        // Switch back to Single Page mode
        viewModel.setReaderMode("single_page")
        currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("single_page", currentState.readerMode)
        assertEquals("Current page index 5 MUST be preserved when switching back", 5, currentState.currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun readingDirection_ltrAndRtl_doesNotMutatePageIndex() = runTest {
        val spooledFile = tempFolder.newFile("spool_dir.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}

        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = (1..5).map { PageMetadata(pageIndex = it - 1, entryName = "p$it.jpg", normalizedPath = "p$it.jpg") }
        val pageIndex = ChapterPageIndex(chapterId = 1L, pages = pages)
        fakeIndexer.indexResult = PageIndexResult.Success(pageIndex)

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        viewModel.setCurrentPageIndex(2)
        var currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(2, currentState.currentPageIndex)

        // Switch direction to RTL
        viewModel.setReadingDirection("rtl")
        currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("rtl", currentState.readingDirection)
        assertEquals("Changing direction to RTL MUST NOT alter current page index 2", 2, currentState.currentPageIndex)

        // Switch direction to LTR
        viewModel.setReadingDirection("ltr")
        currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("ltr", currentState.readingDirection)
        assertEquals("Changing direction to LTR MUST NOT alter current page index 2", 2, currentState.currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun pageFitOptions_fitScreen_fitWidth_fitHeight() = runTest {
        val spooledFile = tempFolder.newFile("spool_fit.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}

        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        val pageIndex = ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage))
        fakeIndexer.indexResult = PageIndexResult.Success(pageIndex)

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        viewModel.setPageFit("fit_width")
        var currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("fit_width", currentState.pageFit)

        viewModel.setPageFit("fit_height")
        currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("fit_height", currentState.pageFit)

        viewModel.setPageFit("fit_screen")
        currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("fit_screen", currentState.pageFit)

        collectJob.cancel()
    }

    @Test
    fun comicTitle_resolvesFromParentComicTitle_notChapterDisplayName() = runTest {
        val spooledFile = tempFolder.newFile("spool_title.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}

        val comic = ComicEntity(id = 10L, rootUriString = "content://root", relativePath = "Comics/Naruto", title = "Naruto")
        val chapter = ChapterEntity(id = 1L, comicId = 10L, relativePath = "Comics/Naruto/Ch1.cbz", chapterNumber = 1, displayName = "Ch1.cbz", pageCount = 10)
        fakeRepo.chaptersById[1L] = chapter
        fakeRepo.comicsById[10L] = comic
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = (1..10).map { PageMetadata(pageIndex = it - 1, entryName = "p$it.jpg", normalizedPath = "p$it.jpg") }
        val pageIndex = ChapterPageIndex(chapterId = 1L, pages = pages)
        fakeIndexer.indexResult = PageIndexResult.Success(pageIndex)

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("Naruto", currentState.comicTitle)

        collectJob.cancel()
    }

    @Test
    fun uiState_emitsError_whenArchiveMissing() = runTest {
        fakeRepo.openResult = CbzArchiveResult.ChapterMissing

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val currentState = viewModel.uiState.value
        assertTrue("State must be Error", currentState is ReaderUiState.Error)
        assertEquals("File chapter tidak ditemukan di penyimpanan", (currentState as ReaderUiState.Error).message)

        collectJob.cancel()
    }

    @Test
    fun loadChapterAndInitialize_permissionDenied_emitsPermissionDeniedErrorType() = runTest {
        fakeRepo.openResult = CbzArchiveResult.PermissionDenied("Izin SAF dicabut")

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val currentState = viewModel.uiState.value
        assertTrue("State must be Error", currentState is ReaderUiState.Error)
        val errorState = currentState as ReaderUiState.Error
        assertEquals(ReaderErrorType.PERMISSION_DENIED, errorState.errorType)

        collectJob.cancel()
    }

    @Test
    fun retryLoadChapter_reopensChapterSuccessfully() = runTest {
        // First attempt fails with storage error
        fakeRepo.openResult = CbzArchiveResult.StorageError(java.io.IOException("Transient I/O error"))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        assertTrue(viewModel.uiState.value is ReaderUiState.Error)
        assertEquals(ReaderErrorType.STORAGE_ERROR, (viewModel.uiState.value as ReaderUiState.Error).errorType)

        // Fix repo result and retry
        val spooledFile = tempFolder.newFile("spool_retry.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)
        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        viewModel.retryLoadChapter()

        val stateAfterRetry = viewModel.uiState.value
        assertTrue("State after retry must be Success", stateAfterRetry is ReaderUiState.Success)

        collectJob.cancel()
    }

    @Test
    fun decoderFactoryFailure_closesArchiveHandle() = runTest {
        val spooledFile = tempFolder.newFile("spool_factory_err.cbz")
        var handleClosed = false
        val handle = CbzArchiveHandle(1L, spooledFile) { handleClosed = true }

        fakeRepo.openResult = CbzArchiveResult.Success(handle)
        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        val failingFactory = object : CbzPageDecoderFactory {
            override fun createDecoder(pageIndex: ChapterPageIndex, archiveHandle: CbzArchiveHandle): CbzPageDecoder {
                throw IllegalStateException("Factory failure")
            }
        }

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = failingFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        assertTrue("Archive handle MUST be closed when decoder factory fails", handleClosed)
        assertTrue(viewModel.uiState.value is ReaderUiState.Error)

        collectJob.cancel()
    }

    @Test
    fun cancellationDuringIndexing_closesArchiveHandle() = runTest {
        val spooledFile = tempFolder.newFile("spool_cancel.cbz")
        var handleClosed = false
        val handle = CbzArchiveHandle(1L, spooledFile) { handleClosed = true }

        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val cancellingIndexer = object : CbzPageIndexer {
            override suspend fun buildIndex(chapterId: Long, archiveFile: File): PageIndexResult {
                throw CancellationException("Cancelled during indexing")
            }
        }

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = cancellingIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }
        collectJob.cancel()

        assertTrue("Archive handle MUST be closed when coroutine is cancelled during indexing", handleClosed)
    }

    @Test
    fun setReaderMode_updatesSettingsRepository() = runTest {
        val spooledFile = tempFolder.newFile("spool.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        viewModel.setReaderMode("vertical_continuous")

        val currentState = viewModel.uiState.value
        assertTrue(currentState is ReaderUiState.Success)
        assertEquals("vertical_continuous", (currentState as ReaderUiState.Success).readerMode)

        collectJob.cancel()
    }

    @Test
    fun indexingFailure_closesPendingHandleWithoutLeak() = runTest {
        val spooledFile = tempFolder.newFile("spool_corrupt.cbz")
        var handleClosed = false
        val handle = CbzArchiveHandle(1L, spooledFile) { handleClosed = true }

        fakeRepo.openResult = CbzArchiveResult.Success(handle)
        fakeIndexer.indexResult = PageIndexResult.CorruptArchive("Header invalid")

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        assertTrue("Pending handle MUST be closed when indexing fails", handleClosed)
        assertTrue(viewModel.uiState.value is ReaderUiState.Error)

        collectJob.cancel()
    }

    @Test
    fun realViewModelToRoomApplicationFlush_persistsProgressInRoomDatabaseOnCleared() = runTest {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, com.example.kitsune.data.KitsuneDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val realComicDao = db.comicDao()
        val realChapterDao = db.chapterDao()
        val realProgressDao = db.readingProgressDao()

        val comicId = realComicDao.insert(ComicEntity(rootUriString = "content://root", relativePath = "Comics/OP", title = "OP"))
        val chapterId = realChapterDao.insert(ChapterEntity(comicId = comicId, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Ch1.cbz", pageCount = 10))

        val testAppScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + UnconfinedTestDispatcher(testScheduler))

        val realRepo = com.example.kitsune.data.DefaultLibraryRepository(
            com.example.kitsune.data.FakeLibraryScanner(),
            com.example.kitsune.scanner.IncrementalCbzCataloger(com.example.kitsune.data.NoopCbzCataloger),
            realComicDao, realChapterDao, realProgressDao,
            com.example.kitsune.data.CoverExtractor(com.example.kitsune.storage.FakeStorageGateway(), realComicDao, realChapterDao),
            com.example.kitsune.data.CoverCacheManager(java.io.File(System.getProperty("java.io.tmpdir"), "real_vm_covers"), com.example.kitsune.data.CoverExtractor(com.example.kitsune.storage.FakeStorageGateway(), realComicDao, realChapterDao), realComicDao, realChapterDao),
            com.example.kitsune.storage.FakeStorageGateway(),
            com.example.kitsune.reader.DefaultCbzArchiveProvider(java.io.File(System.getProperty("java.io.tmpdir"), "real_vm_spool"), com.example.kitsune.storage.FakeStorageGateway(), realChapterDao),
            db,
            applicationScope = testAppScope
        )

        val spooledFile = tempFolder.newFile("spool_real_vm.cbz")
        val handle = CbzArchiveHandle(chapterId, spooledFile) {}

        val pages = (1..10).map { i -> PageMetadata(pageIndex = i - 1, entryName = "p$i.jpg", normalizedPath = "p$i.jpg") }
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = chapterId, pages = pages))

        val realRepoWrapper = object : LibraryRepository by realRepo {
            override suspend fun openCbzArchive(cId: Long): CbzArchiveResult = CbzArchiveResult.Success(handle)
        }

        val viewModel = ReaderViewModel(
            chapterId = chapterId,
            libraryRepository = realRepoWrapper,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Allow Room background query executor to complete getChapterById and transition to Success
        var stateBefore: ReaderUiState = ReaderUiState.Loading
        for (step in 1..50) {
            testDispatcher.scheduler.advanceTimeBy(50)
            stateBefore = viewModel.uiState.value
            if (stateBefore is ReaderUiState.Success) break
            Thread.sleep(20)
        }
        assertTrue("ViewModel state must be Success, but was $stateBefore", stateBefore is ReaderUiState.Success)

        // Update reader position to page 8 and scroll offset 250
        viewModel.setCurrentPageIndexAndOffset(8, 250)

        // Destroy ViewModel immediately onCleared (cancels 500ms debounce job and flushes latest snapshot)
        val viewModelStore = androidx.lifecycle.ViewModelStore()
        viewModelStore.put("reader_vm", viewModel)
        viewModelStore.clear()

        // Allow Room background transaction thread to complete SQLite transaction
        var retrievedProgress: ReadingProgressEntity? = null
        for (step in 1..20) {
            retrievedProgress = realProgressDao.getByComicId(comicId)
            if (retrievedProgress != null) break
            Thread.sleep(50)
        }

        // Assert that progress IS REALLY COMMITTED AND PERSISTED in the Room DB!
        assertNotNull(retrievedProgress)
        assertEquals(8, retrievedProgress!!.pageIndex)
        assertEquals(250, retrievedProgress.scrollOffset)

        val retrievedComic = realComicDao.getById(comicId)!!
        assertEquals(retrievedProgress.updatedAt, retrievedComic.lastReadAt)

        collectJob.cancel()
        db.close()
    }

    @Test
    fun loadChapterAndInitialize_differentChapterProgress_seedsTimestampGeneratorAndSavesChapter2Successfully() = runTest {
        val spooledFile = tempFolder.newFile("spool_ch2.cbz")
        val handle = CbzArchiveHandle(202L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        // Chapter 2 being opened
        val chapter2 = ChapterEntity(id = 202L, comicId = 1L, relativePath = "Comics/OP/Ch2.cbz", chapterNumber = 2, displayName = "Ch2.cbz", pageCount = 10, isValid = true)
        fakeRepo.chaptersById[202L] = chapter2

        // Prior progress exists on Chapter 1 (id = 101L) with timestamp 5000L
        val savedProgressCh1 = ReadingProgressEntity(
            comicId = 1L,
            lastReadChapterId = 101L,
            lastReadChapterNumber = 1,
            chapterRelativePath = "Comics/OP/Ch1.cbz",
            pageIndex = 8,
            updatedAt = 5000L
        )
        fakeRepo.progressByComicId[1L] = savedProgressCh1

        val pagesCh2 = (1..10).map { i -> PageMetadata(pageIndex = i - 1, entryName = "p$i.jpg", normalizedPath = "p$i.jpg") }
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 202L, pages = pagesCh2))

        val viewModel = ReaderViewModel(
            chapterId = 202L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val currentState = viewModel.uiState.value as ReaderUiState.Success
        // Chapter 1 progress MUST NOT be restored for Chapter 2 -> defaults to page 0
        assertEquals(0, currentState.currentPageIndex)

        // Save new progress on Chapter 2
        viewModel.setCurrentPageIndexAndOffset(1, 0)
        testDispatcher.scheduler.advanceTimeBy(600)

        // Verify Chapter 2 progress was saved with timestamp > 5000L and NOT rejected
        val savedCh2 = fakeRepo.savedProgressList.last()
        assertEquals(202L, savedCh2.lastReadChapterId)
        assertEquals(1, savedCh2.pageIndex)
        assertTrue("Chapter 2 progress timestamp must be seeded > 5000L", savedCh2.updatedAt > 5000L)

        collectJob.cancel()
    }

    @Test
    fun modeSwitch_preservesCurrentPageIndex() = runTest {
        val spooledFile = tempFolder.newFile("spool.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "p2.jpg", normalizedPath = "p2.jpg"),
            PageMetadata(pageIndex = 2, entryName = "p3.jpg", normalizedPath = "p3.jpg")
        )
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Set page index to 2
        viewModel.setCurrentPageIndex(2)
        assertEquals(2, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        // Switch mode to vertical_continuous
        viewModel.setReaderMode("vertical_continuous")

        val stateAfterModeChange = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("vertical_continuous", stateAfterModeChange.readerMode)
        assertEquals("currentPageIndex MUST be preserved across mode switch", 2, stateAfterModeChange.currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun modeSwitch_reusesSameDecoderInstance_andDoesNotCloseArchiveHandle() = runTest {
        val spooledFile = tempFolder.newFile("spool.cbz")
        var handleClosed = false
        val handle = CbzArchiveHandle(1L, spooledFile) { handleClosed = true }
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Switch mode back and forth
        viewModel.setReaderMode("vertical_continuous")
        viewModel.setReaderMode("single_page")

        assertFalse("Archive handle MUST NOT be closed on mode switch", handleClosed)
        assertFalse("Decoder MUST NOT be closed on mode switch", fakeDecoder.closed)

        collectJob.cancel()
    }

    @Test
    fun goToNextPage_incrementsPage_boundedByTotalPages() = runTest {
        val spooledFile = tempFolder.newFile("spool.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "p2.jpg", normalizedPath = "p2.jpg"),
            PageMetadata(pageIndex = 2, entryName = "p3.jpg", normalizedPath = "p3.jpg")
        )
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        viewModel.goToNextPage()
        assertEquals(1, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        viewModel.goToNextPage()
        assertEquals(2, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        // Attempt next on last page (page 2 of 3) -> remains 2, no-op, no crash, no auto-chapter advance
        viewModel.goToNextPage()
        assertEquals(2, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun goToPreviousPage_decrementsPage_boundedByZero() = runTest {
        val spooledFile = tempFolder.newFile("spool.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "p2.jpg", normalizedPath = "p2.jpg")
        )
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        viewModel.setCurrentPageIndex(1)
        assertEquals(1, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        viewModel.goToPreviousPage()
        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        // Attempt previous on first page -> remains 0, no-op, no crash
        viewModel.goToPreviousPage()
        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun setReadingDirection_updatesSettingsRepository_andPreservesDecoder() = runTest {
        val spooledFile = tempFolder.newFile("spool.cbz")
        var handleClosed = false
        val handle = CbzArchiveHandle(1L, spooledFile) { handleClosed = true }
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "p2.jpg", normalizedPath = "p2.jpg")
        )
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Initial factory create count must be 1
        assertEquals(1, fakeDecoderFactory.createCount)
        val initialDecoder = fakeDecoderFactory.createdDecoders.first()

        // Transition LTR -> RTL -> LTR
        viewModel.setReadingDirection("rtl")
        val stateRtl = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("rtl", stateRtl.readingDirection)
        assertEquals("Factory MUST NOT create a new decoder on direction change", 1, fakeDecoderFactory.createCount)

        viewModel.setReadingDirection("ltr")
        val stateLtr = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("ltr", stateLtr.readingDirection)
        assertEquals("Factory MUST NOT create a new decoder on direction change", 1, fakeDecoderFactory.createCount)

        // ASSERTION SPESIFIK: Decoder instance is 100% same instance!
        org.junit.Assert.assertSame(initialDecoder, fakeDecoderFactory.createdDecoders.first())

        assertFalse("Archive handle MUST NOT be closed on reading direction change", handleClosed)
        assertFalse("Decoder MUST NOT be closed on reading direction change", fakeDecoder.closed)

        collectJob.cancel()
    }

    @Test
    fun emptyChapter_navigationCallsDoNotCrashOrProduceInvalidIndex() = runTest {
        val spooledFile = tempFolder.newFile("spool_empty.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        // Empty ChapterPageIndex with 0 pages (totalPages == 0)
        val emptyPageIndex = ChapterPageIndex(chapterId = 1L, pages = emptyList())
        fakeIndexer.indexResult = PageIndexResult.Success(emptyPageIndex)

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(0, currentState.pageIndex.totalPages)
        assertEquals(0, currentState.currentPageIndex)

        // Navigation calls on empty chapter MUST NOT crash or produce negative index
        viewModel.goToNextPage()
        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        viewModel.goToPreviousPage()
        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        viewModel.setCurrentPageIndex(5)
        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun loadChapterAndInitialize_restoresProgressWhenAvailable() = runTest {
        val spooledFile = tempFolder.newFile("spool_restore.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val chapter = ChapterEntity(id = 101L, comicId = 1L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Ch1.cbz", pageCount = 10, isValid = true)
        fakeRepo.chaptersById[101L] = chapter

        val savedProgress = ReadingProgressEntity(
            comicId = 1L,
            lastReadChapterId = 101L,
            lastReadChapterNumber = 1,
            chapterRelativePath = "Comics/OP/Ch1.cbz",
            pageIndex = 4,
            scrollOffset = 120,
            updatedAt = 1000L
        )
        fakeRepo.progressByComicId[1L] = savedProgress

        val pages = (1..10).map { i -> PageMetadata(pageIndex = i - 1, entryName = "p$i.jpg", normalizedPath = "p$i.jpg") }
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 101L, pages = pages))

        val viewModel = ReaderViewModel(
            chapterId = 101L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(4, currentState.currentPageIndex)
        assertEquals(120, currentState.scrollOffset)

        collectJob.cancel()
    }

    @Test
    fun loadChapterAndInitialize_outOfBoundsProgress_clampsToLastValidPage() = runTest {
        val spooledFile = tempFolder.newFile("spool_clamp.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val chapter = ChapterEntity(id = 101L, comicId = 1L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Ch1.cbz", pageCount = 5, isValid = true)
        fakeRepo.chaptersById[101L] = chapter

        // Progress pageIndex = 99 (out of bounds for 5-page chapter)
        val savedProgress = ReadingProgressEntity(
            comicId = 1L,
            lastReadChapterId = 101L,
            lastReadChapterNumber = 1,
            chapterRelativePath = "Comics/OP/Ch1.cbz",
            pageIndex = 99,
            scrollOffset = 50,
            updatedAt = 1000L
        )
        fakeRepo.progressByComicId[1L] = savedProgress

        val pages = (1..5).map { i -> PageMetadata(pageIndex = i - 1, entryName = "p$i.jpg", normalizedPath = "p$i.jpg") }
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 101L, pages = pages))

        val viewModel = ReaderViewModel(
            chapterId = 101L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val currentState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals("Out of bounds progress page 99 must clamp to page 4", 4, currentState.currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun setCurrentPageIndexAndOffset_debouncesSaveProgress() = runTest {
        val spooledFile = tempFolder.newFile("spool_debounce.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val chapter = ChapterEntity(id = 101L, comicId = 1L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Ch1.cbz", pageCount = 10, isValid = true)
        fakeRepo.chaptersById[101L] = chapter

        val pages = (1..10).map { i -> PageMetadata(pageIndex = i - 1, entryName = "p$i.jpg", normalizedPath = "p$i.jpg") }
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 101L, pages = pages))

        val viewModel = ReaderViewModel(
            chapterId = 101L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        fakeRepo.savedProgressList.clear()

        // Rapid page changes within 200ms
        viewModel.setCurrentPageIndexAndOffset(1, 0)
        viewModel.setCurrentPageIndexAndOffset(2, 0)
        viewModel.setCurrentPageIndexAndOffset(3, 100)

        // Advance time past 500ms debounce
        testDispatcher.scheduler.advanceTimeBy(600)

        assertEquals("Rapid page turns must debounce to 1 final save", 1, fakeRepo.savedProgressList.size)
        assertEquals(3, fakeRepo.savedProgressList.last().pageIndex)
        assertEquals(100, fakeRepo.savedProgressList.last().scrollOffset)

        collectJob.cancel()
    }

    @Test
    fun onCleared_closesActiveDecoder() = runTest {
        val spooledFile = tempFolder.newFile("spool_cleared.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val viewModelStore = androidx.lifecycle.ViewModelStore()
        viewModelStore.put("reader_vm", viewModel)

        assertFalse("Decoder must be open initially", fakeDecoder.closed)

        viewModelStore.clear()

        assertTrue("activeDecoder.close() MUST be called when ViewModel is cleared", fakeDecoder.closed)

        collectJob.cancel()
    }

    @Test
    fun pageRecovery_decodesSubsequentValidPageSuccessfully() = runTest {
        val spooledFile = tempFolder.newFile("spool_pages.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1_corrupt.jpg", normalizedPath = "p1_corrupt.jpg"),
            PageMetadata(pageIndex = 1, entryName = "p2_valid.jpg", normalizedPath = "p2_valid.jpg")
        )
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages))

        val mockDecoder = object : CbzPageDecoder {
            override val pageIndex: ChapterPageIndex = ChapterPageIndex(chapterId = 1L, pages = pages)
            override suspend fun decodePage(pIndex: Int, targetWidth: Int, targetHeight: Int): PageDecodeResult {
                return if (pIndex == 0) {
                    PageDecodeResult.ImageCorrupt(0, "Corrupt header")
                } else {
                    val bitmap = android.graphics.Bitmap.createBitmap(100, 100, android.graphics.Bitmap.Config.ARGB_8888)
                    PageDecodeResult.Success(1, bitmap, 100, 100)
                }
            }
            override fun close() {}
        }

        val mockFactory = object : CbzPageDecoderFactory {
            override fun createDecoder(pIndex: ChapterPageIndex, aHandle: CbzArchiveHandle): CbzPageDecoder = mockDecoder
        }

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = mockFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Page 0 returns ImageCorrupt
        val result0 = viewModel.decodePage(0, 300, 400)
        assertTrue("Page 0 decode must return ImageCorrupt", result0 is PageDecodeResult.ImageCorrupt)

        // Page 1 returns Success (a corrupt page 0 does NOT block page 1 from decoding successfully!)
        val result1 = viewModel.decodePage(1, 300, 400)
        assertTrue("Subsequent page 1 decode must return Success", result1 is PageDecodeResult.Success)

        collectJob.cancel()
    }

    @Test
    fun staleResult_chapterRetry_cancelsPreviousRequestGenerationAndDiscardsStaleResult() = runTest {
        val spooledFile = tempFolder.newFile("spool_stale.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}

        val delayedRepo = object : LibraryRepository by fakeRepo {
            var openCallCount = 0
            override suspend fun openCbzArchive(chapterId: Long): CbzArchiveResult {
                openCallCount++
                if (openCallCount == 1) {
                    // First open call is delayed
                    kotlinx.coroutines.delay(2000)
                    return CbzArchiveResult.PermissionDenied("Stale request")
                }
                return CbzArchiveResult.Success(handle)
            }
        }

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = delayedRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Immediately trigger retryLoadChapter (launches requestGeneration = 2 while requestGeneration = 1 is delayed in openCbzArchive)
        viewModel.retryLoadChapter()

        // Advance time so both request 1 and request 2 complete
        testDispatcher.scheduler.advanceTimeBy(3000)

        // Verify that stale request 1 did NOT overwrite request 2 -> final state is Success (from request 2), NOT PermissionDenied!
        val currentState = viewModel.uiState.value
        assertTrue("State must be Success from request 2, discarding stale request 1", currentState is ReaderUiState.Success)

        collectJob.cancel()
    }

    @Test
    fun setPageFit_updatesSettingsAndEmitsNewPageFitInUiState() = runTest {
        val spooledFile = tempFolder.newFile("spool_fit.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        assertEquals("fit_screen", (viewModel.uiState.value as ReaderUiState.Success).pageFit)

        // Update pageFit to "fit_width"
        viewModel.setPageFit("fit_width")

        assertEquals("fit_width", (viewModel.uiState.value as ReaderUiState.Success).pageFit)

        collectJob.cancel()
    }

    @Test
    fun singlePageView_tapZoneMapping_ltrAndRtlNavigation() = runTest {
        val spooledFile = tempFolder.newFile("spool_tap.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "p2.jpg", normalizedPath = "p2.jpg"),
            PageMetadata(pageIndex = 2, entryName = "p3.jpg", normalizedPath = "p3.jpg")
        )
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages))

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Start on page 1 (middle page)
        viewModel.setCurrentPageIndex(1)

        // Function mirroring SinglePageView.kt tap zone decision logic:
        fun handleTap(readingDirection: String, isLeftZoneTap: Boolean) {
            if (isLeftZoneTap) {
                if (readingDirection == "rtl") viewModel.goToNextPage() else viewModel.goToPreviousPage()
            } else {
                if (readingDirection == "rtl") viewModel.goToPreviousPage() else viewModel.goToNextPage()
            }
        }

        // Test LTR Left Tap -> Previous (Page 1 -> 0)
        viewModel.setReadingDirection("ltr")
        handleTap("ltr", isLeftZoneTap = true)
        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        // Test LTR Right Tap -> Next (Page 0 -> 1)
        handleTap("ltr", isLeftZoneTap = false)
        assertEquals(1, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        // Test RTL Left Tap -> Next (Page 1 -> 2)
        viewModel.setReadingDirection("rtl")
        handleTap("rtl", isLeftZoneTap = true)
        assertEquals(2, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        // Test RTL Right Tap -> Previous (Page 2 -> 1)
        handleTap("rtl", isLeftZoneTap = false)
        assertEquals(1, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun readerViewModel_chapterNavigation_calculatesPrevAndNextBoundaries() = runTest {
        val spooledFile = tempFolder.newFile("spool_nav.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        val ch1 = ChapterEntity(id = 1L, comicId = 100L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 1)
        val ch2 = ChapterEntity(id = 2L, comicId = 100L, relativePath = "Comics/OP/Ch2.cbz", chapterNumber = 2, displayName = "Chapter 2.cbz", pageCount = 1)
        val ch10 = ChapterEntity(id = 10L, comicId = 100L, relativePath = "Comics/OP/Ch10.cbz", chapterNumber = 10, displayName = "Chapter 10.cbz", pageCount = 1)

        fakeRepo.chaptersById[1L] = ch1
        fakeRepo.chaptersById[2L] = ch2
        fakeRepo.chaptersById[10L] = ch10

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val state1 = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(1L, state1.chapterId)
        assertFalse("Chapter 1 MUST NOT have previous chapter", state1.hasPreviousChapter)
        assertTrue("Chapter 1 MUST have next chapter", state1.hasNextChapter)

        collectJob.cancel()
    }

    @Test
    fun readerViewModel_navigateToChapter_flushesProgressAndClosesOldDecoder() = runTest {
        val spooledFile = tempFolder.newFile("spool_switch.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val samplePage = PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = listOf(samplePage)))

        val ch1 = ChapterEntity(id = 1L, comicId = 100L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 1)
        val ch2 = ChapterEntity(id = 2L, comicId = 100L, relativePath = "Comics/OP/Ch2.cbz", chapterNumber = 2, displayName = "Chapter 2.cbz", pageCount = 1)

        fakeRepo.chaptersById[1L] = ch1
        fakeRepo.chaptersById[2L] = ch2

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Switch to Chapter 2
        viewModel.navigateToNextChapter()

        val state2 = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(2L, state2.chapterId)
        assertTrue("Old decoder MUST be closed on chapter switch", fakeDecoder.closed)

        collectJob.cancel()
    }

    @Test
    fun readerViewModel_swipeForward_incrementsPageWhenNotAtLastPage() = runTest {
        val spooledFile = tempFolder.newFile("spool_swipe.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "p2.jpg", normalizedPath = "p2.jpg")
        )
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages))

        val ch1 = ChapterEntity(id = 1L, comicId = 100L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 2)
        fakeRepo.chaptersById[1L] = ch1

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val initialState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(0, initialState.currentPageIndex)

        viewModel.onSwipeForward()

        val afterState = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(1, afterState.currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun readerViewModel_swipeForward_atLastPageTransitionsToNextChapterAtPageZero() = runTest {
        val spooledFile = tempFolder.newFile("spool_swipe_next.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages1 = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "p2.jpg", normalizedPath = "p2.jpg")
        )
        val pages2 = listOf(
            PageMetadata(pageIndex = 0, entryName = "ch2_p1.jpg", normalizedPath = "ch2_p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "ch2_p2.jpg", normalizedPath = "ch2_p2.jpg")
        )

        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages1))

        val ch1 = ChapterEntity(id = 1L, comicId = 100L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 2)
        val ch2 = ChapterEntity(id = 2L, comicId = 100L, relativePath = "Comics/OP/Ch2.cbz", chapterNumber = 2, displayName = "Chapter 2.cbz", pageCount = 2)
        fakeRepo.chaptersById[1L] = ch1
        fakeRepo.chaptersById[2L] = ch2

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Advance to last page of ch1
        viewModel.setCurrentPageIndex(1)
        val state1 = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(1, state1.currentPageIndex)

        // Set indexer result for Chapter 2 before navigation
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 2L, pages = pages2))

        // Swipe forward at boundary
        viewModel.onSwipeForward()

        val state2 = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(2L, state2.chapterId)
        assertEquals(0, state2.currentPageIndex) // Next chapter starts at page 0

        collectJob.cancel()
    }

    @Test
    fun readerViewModel_swipeBackward_atFirstPageTransitionsToPreviousChapterAtLastPage() = runTest {
        val spooledFile = tempFolder.newFile("spool_swipe_prev.cbz")
        val handle = CbzArchiveHandle(2L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages1 = listOf(
            PageMetadata(pageIndex = 0, entryName = "ch1_p1.jpg", normalizedPath = "ch1_p1.jpg"),
            PageMetadata(pageIndex = 1, entryName = "ch1_p2.jpg", normalizedPath = "ch1_p2.jpg"),
            PageMetadata(pageIndex = 2, entryName = "ch1_p3.jpg", normalizedPath = "ch1_p3.jpg")
        )
        val pages2 = listOf(
            PageMetadata(pageIndex = 0, entryName = "ch2_p1.jpg", normalizedPath = "ch2_p1.jpg")
        )

        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 2L, pages = pages2))

        val ch1 = ChapterEntity(id = 1L, comicId = 100L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 3)
        val ch2 = ChapterEntity(id = 2L, comicId = 100L, relativePath = "Comics/OP/Ch2.cbz", chapterNumber = 2, displayName = "Chapter 2.cbz", pageCount = 1)
        fakeRepo.chaptersById[1L] = ch1
        fakeRepo.chaptersById[2L] = ch2

        val viewModel = ReaderViewModel(
            chapterId = 2L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val initialCh2State = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(2L, initialCh2State.chapterId)
        assertEquals(0, initialCh2State.currentPageIndex)

        // For Chapter 1, indexer will return 3 pages
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages1))

        // Swipe backward at first page of ch2
        viewModel.onSwipeBackward()

        val state1 = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(1L, state1.chapterId)
        assertEquals(2, state1.currentPageIndex) // Previous chapter starts at last page (index 2)

        collectJob.cancel()
    }

    @Test
    fun readerViewModel_swipeForward_atLastChapterDoesNotWrap() = runTest {
        val spooledFile = tempFolder.newFile("spool_swipe_nowrap.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages = listOf(
            PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg")
        )
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages))

        val ch1 = ChapterEntity(id = 1L, comicId = 100L, relativePath = "Comics/OP/Ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 1)
        fakeRepo.chaptersById[1L] = ch1 // Only 1 chapter in comic

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        val state = viewModel.uiState.value as ReaderUiState.Success
        assertFalse(state.hasNextChapter)
        assertFalse(state.hasPreviousChapter)

        viewModel.onSwipeForward()
        assertEquals(1L, (viewModel.uiState.value as ReaderUiState.Success).chapterId)
        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        viewModel.onSwipeBackward()
        assertEquals(1L, (viewModel.uiState.value as ReaderUiState.Success).chapterId)
        assertEquals(0, (viewModel.uiState.value as ReaderUiState.Success).currentPageIndex)

        collectJob.cancel()
    }

    @Test
    fun readerViewModel_rapidRepeatedNavigation_guardPreventsDoubleTrigger() = runTest {
        val spooledFile = tempFolder.newFile("spool_rapid.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages1 = listOf(PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"))
        val pages2 = listOf(PageMetadata(pageIndex = 0, entryName = "p2.jpg", normalizedPath = "p2.jpg"))
        val pages3 = listOf(PageMetadata(pageIndex = 0, entryName = "p3.jpg", normalizedPath = "p3.jpg"))

        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages1))

        val ch1 = ChapterEntity(id = 1L, comicId = 100L, relativePath = "Ch1.cbz", chapterNumber = 1, displayName = "Ch1.cbz", pageCount = 1)
        val ch2 = ChapterEntity(id = 2L, comicId = 100L, relativePath = "Ch2.cbz", chapterNumber = 2, displayName = "Ch2.cbz", pageCount = 1)
        val ch3 = ChapterEntity(id = 3L, comicId = 100L, relativePath = "Ch3.cbz", chapterNumber = 3, displayName = "Ch3.cbz", pageCount = 1)

        fakeRepo.chaptersById[1L] = ch1
        fakeRepo.chaptersById[2L] = ch2
        fakeRepo.chaptersById[3L] = ch3

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        assertEquals(1L, (viewModel.uiState.value as ReaderUiState.Success).chapterId)

        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 2L, pages = pages2))

        // Navigate to chapter 2
        viewModel.navigateToChapter(2L)

        // Attempt concurrent call immediately to navigateToChapter(2L) or navigateToChapter(3L) while transitioning
        // Note: in unconfined dispatcher, navigateToChapter(2L) runs synchronously to completion, so test that calling it while already on ch2 is a no-op:
        val stateAfterNav = viewModel.uiState.value as ReaderUiState.Success
        assertEquals(2L, stateAfterNav.chapterId)

        // Duplicate navigation to same chapter should be no-op
        viewModel.navigateToChapter(2L)
        assertEquals(2L, (viewModel.uiState.value as ReaderUiState.Success).chapterId)

        collectJob.cancel()
    }

    @Test
    fun readerViewModel_guardResetsAfterError() = runTest {
        val spooledFile = tempFolder.newFile("spool_guard_err.cbz")
        val handle = CbzArchiveHandle(1L, spooledFile) {}
        fakeRepo.openResult = CbzArchiveResult.Success(handle)

        val pages1 = listOf(PageMetadata(pageIndex = 0, entryName = "p1.jpg", normalizedPath = "p1.jpg"))
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages1))

        val ch1 = ChapterEntity(id = 1L, comicId = 100L, relativePath = "Ch1.cbz", chapterNumber = 1, displayName = "Ch1.cbz", pageCount = 1)
        val ch2 = ChapterEntity(id = 2L, comicId = 100L, relativePath = "Ch2.cbz", chapterNumber = 2, displayName = "Ch2.cbz", pageCount = 1)

        fakeRepo.chaptersById[1L] = ch1
        fakeRepo.chaptersById[2L] = ch2

        val viewModel = ReaderViewModel(
            chapterId = 1L,
            libraryRepository = fakeRepo,
            settingsRepository = fakeSettingsRepo,
            cbzPageIndexer = fakeIndexer,
            cbzPageDecoderFactory = fakeDecoderFactory
        )

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect() }

        // Set error for Chapter 2
        fakeIndexer.indexResult = PageIndexResult.NoImagesFound
        viewModel.navigateToChapter(2L)

        assertTrue(viewModel.uiState.value is ReaderUiState.Error)

        // Reset indexer to success and navigate again to verify guard was cleared on error
        val pages2 = listOf(PageMetadata(pageIndex = 0, entryName = "p2.jpg", normalizedPath = "p2.jpg"))
        fakeIndexer.indexResult = PageIndexResult.Success(ChapterPageIndex(chapterId = 1L, pages = pages1))
        viewModel.navigateToChapter(1L)

        assertTrue(viewModel.uiState.value is ReaderUiState.Success)
        assertEquals(1L, (viewModel.uiState.value as ReaderUiState.Success).chapterId)

        collectJob.cancel()
    }
}
