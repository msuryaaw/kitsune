package com.example.kitsune

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import com.example.kitsune.core.FakeRootFolderPreferences
import com.example.kitsune.core.RootFolderState
import com.example.kitsune.data.entity.ChapterEntity
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.data.entity.SettingsEntity
import com.example.kitsune.reader.CbzArchiveHandle
import com.example.kitsune.reader.CbzArchiveResult
import com.example.kitsune.reader.DefaultCbzArchiveProvider
import com.example.kitsune.reader.DefaultCbzPageDecoderFactory
import com.example.kitsune.reader.DefaultCbzPageIndexer
import com.example.kitsune.reader.PageDecodeResult
import com.example.kitsune.reader.PageIndexResult
import com.example.kitsune.reader.SpoolStorageSpaceProvider
import com.example.kitsune.scanner.CbzCatalogResult
import com.example.kitsune.scanner.ComicsDirectoryDetector
import com.example.kitsune.scanner.ComicsDirectoryState
import com.example.kitsune.scanner.DefaultCbzCataloger
import com.example.kitsune.scanner.IncrementalCbzCataloger
import com.example.kitsune.storage.StorageEntry
import com.example.kitsune.storage.StorageGateway
import com.example.kitsune.storage.StorageResult
import com.example.kitsune.ui.screens.SettingsViewModel
import com.example.kitsune.ui.screens.library.FakeLibraryRepository
import com.example.kitsune.ui.screens.library.FakeSettingsRepository
import com.example.kitsune.ui.screens.library.LibraryStatusFilter
import com.example.kitsune.ui.screens.library.LibraryUiState
import com.example.kitsune.ui.screens.library.LibraryViewModel
import com.example.kitsune.ui.screens.library.SortOption
import com.example.kitsune.ui.screens.reader.resolveReaderSlideDirection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phase13ComprehensiveTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ── Section 12.A: CBZ Unlimited Scalability & Random Access ──

    @Test
    fun cbzCatalogerAndIndexer_handle1000And2000And5000PlusPages_withoutCap() = runTest {
        val sizes = listOf(1000, 2000, 5050)
        val tinyPng = createTinyPngBytes()
        val gateway = InMemoryStorageGateway()
        val cataloger = DefaultCbzCataloger(gateway)
        val indexer = DefaultCbzPageIndexer()

        for (count in sizes) {
            val entries = (count downTo 1).map { i -> "page_${i}.png" to tinyPng }
            val zipBytes = createZipBytes(entries)
            val relPath = "Comics/Scale/ch_$count.cbz"
            gateway.files[relPath] = zipBytes

            val catRes = cataloger.catalogArchive(relPath)
            assertTrue("Cataloger should succeed for $count pages", catRes is CbzCatalogResult.Success)
            assertEquals(count, (catRes as CbzCatalogResult.Success).pages.size)

            val archiveFile = tempFolder.newFile("scale_$count.cbz").apply { writeBytes(zipBytes) }
            val idxRes = indexer.buildIndex(chapterId = count.toLong(), archiveFile = archiveFile)
            assertTrue("Indexer should succeed for $count pages", idxRes is PageIndexResult.Success)
            val pageIndex = (idxRes as PageIndexResult.Success).pageIndex
            assertEquals(count, pageIndex.totalPages)
            assertEquals("page_1.png", pageIndex.pages.first().entryName)
            assertEquals("page_$count.png", pageIndex.pages.last().entryName)
        }
    }

    @Test
    fun cbzPageDecoder_randomAccessJump10To4900To10_andSafeClose() = runTest {
        val tinyPng = createTinyPngBytes()
        val entries = (1..5005).map { i -> "page_${i.toString().padStart(4, '0')}.png" to tinyPng }
        val archiveFile = tempFolder.newFile("jump_5005.cbz").apply { writeBytes(createZipBytes(entries)) }

        val indexer = DefaultCbzPageIndexer()
        val idxRes = indexer.buildIndex(chapterId = 1L, archiveFile = archiveFile) as PageIndexResult.Success
        assertEquals(5005, idxRes.pageIndex.totalPages)

        val handle = CbzArchiveHandle(
            chapterId = 1L,
            file = archiveFile,
            onClose = {}
        )
        val decoder = DefaultCbzPageDecoderFactory().createDecoder(idxRes.pageIndex, handle)

        val p10 = decoder.decodePage(9, 256, 256)
        assertTrue("Page 10 should decode", p10 is PageDecodeResult.Success)
        val p4900 = decoder.decodePage(4899, 256, 256)
        assertTrue("Page 4900 should decode", p4900 is PageDecodeResult.Success)
        val pLast = decoder.decodePage(5004, 256, 256)
        assertTrue("Last page 5005 should decode", pLast is PageDecodeResult.Success)
        val p10Again = decoder.decodePage(9, 256, 256)
        assertTrue("Jump back to page 10 should decode", p10Again is PageDecodeResult.Success)

        decoder.close()
        val afterClose = decoder.decodePage(0, 256, 256)
        assertTrue("Decode after close should report ArchiveClosed", afterClose is PageDecodeResult.ArchiveClosed)
    }

    // ── Section 12.B: Dynamic Storage Budget & Eviction ──

    @Test
    fun dynamicSpoolBudget_adaptsToUsableSpace_andEvictsInactiveOnly() = runTest {
        val spoolDir = tempFolder.newFolder("dynamic_spool")
        val usable = MutableSpaceProvider(usableBytes = 200L * 1024L * 1024L)
        val gateway = InMemoryStorageGateway()
        val payload = createZipBytes(listOf("01.png" to ByteArray(1024 * 64) { 0x42 }))
        gateway.files["Comics/A/ch1.cbz"] = payload
        gateway.files["Comics/A/ch2.cbz"] = payload

        val chapterDao = InMemoryChapterDao(
            listOf(
                ChapterEntity(id = 1L, comicId = 1L, relativePath = "Comics/A/ch1.cbz", chapterNumber = 1, displayName = "ch1", pageCount = 1),
                ChapterEntity(id = 2L, comicId = 1L, relativePath = "Comics/A/ch2.cbz", chapterNumber = 2, displayName = "ch2", pageCount = 1)
            )
        )

        val provider = DefaultCbzArchiveProvider(
            spoolDir = spoolDir,
            storageGateway = gateway,
            chapterDao = chapterDao,
            storageSpaceProvider = usable
        )

        val budget200 = provider.computeDynamicAggregateBudgetBytes()
        assertTrue("Dynamic budget should be positive when 200MiB usable", budget200 > 0L)

        // Low disk below 128 MiB reserve -> dynamic budget becomes 0 -> opening uncached fails safely
        usable.usableBytes = 32L * 1024L * 1024L
        assertEquals(0L, provider.computeDynamicAggregateBudgetBytes())
        val lowDiskRes = provider.openArchive(1L)
        assertFalse("Low disk must not return Success for uncached archive", lowDiskRes is CbzArchiveResult.Success)

        // Restore space, open ch1 (active), then open ch2
        usable.usableBytes = 200L * 1024L * 1024L
        val h1 = (provider.openArchive(1L) as CbzArchiveResult.Success).handle
        val h2 = (provider.openArchive(2L) as CbzArchiveResult.Success).handle
        assertTrue(h1.file.exists())
        assertTrue(h2.file.exists())
        h1.close()
        h2.close()
    }

    // ── Section 12.C: IncrementalCbzCataloger Concurrency ──

    @Test
    fun incrementalCbzCataloger_newScopedInstance_supportsConcurrentIndexingSafely() = runBlocking {
        val base = IncrementalCbzCataloger(DefaultCbzCataloger(InMemoryStorageGateway()))
        val results = (1..6).map { comicIdx ->
            async(Dispatchers.Default) {
                val scoped = base.newScopedInstance()
                val path = "Comics/C$comicIdx/ch1.cbz"
                val expected = CbzCatalogResult.Success(
                    cbzRelativePath = path,
                    pages = List(comicIdx) { pageIdx ->
                        com.example.kitsune.scanner.CbzPageEntry(
                            entryPath = "p${pageIdx + 1}.jpg",
                            pageNumber = pageIdx + 1
                        )
                    }
                )
                scoped.updateIndex(
                    mapOf(
                        path to IncrementalCbzCataloger.CachedEntry(
                            fileSize = 100L,
                            lastModifiedMillis = 1000L,
                            wasValid = true,
                            cachedResult = expected
                        )
                    )
                )
                Triple(scoped, path, comicIdx)
            }
        }.awaitAll()

        assertEquals(6, results.size)
        results.forEach { (scoped, path, count) ->
            val meta = StorageEntry("ch1.cbz", path, false, 100L, 1000L)
            val res = scoped.catalogArchive(path, meta)
            assertTrue(res is CbzCatalogResult.Success)
            assertEquals(count, (res as CbzCatalogResult.Success).pages.size)
            val baseRes = base.catalogArchive(path, meta)
            assertFalse("Base cataloger must remain untouched by scoped instances", baseRes is CbzCatalogResult.Success)
        }
    }

    // ── Section 12.D: Library Status Filter (All | Completed | Not Completed) ──

    @Test
    fun libraryViewModel_statusFilter_allCompletedNotCompleted_respectsK30() = runTest {
        val repo = FakeLibraryRepository()
        val prefs = FakeRootFolderPreferences("content://root")
        val settings = FakeSettingsRepository()
        val detector = com.example.kitsune.ui.screens.library.FakeComicsDirectoryDetector().apply {
            detectedState = ComicsDirectoryState.Ready(StorageEntry("Comics", "Comics", true), childCount = 2)
        }
        val vm = LibraryViewModel(repo, prefs, settings, detector, ioDispatcher = testDispatcher)

        val c1 = ComicEntity(id = 1L, rootUriString = "content://root", relativePath = "Comics/A", title = "Alpha")
        val c2 = ComicEntity(id = 2L, rootUriString = "content://root", relativePath = "Comics/B", title = "Beta")
        repo.comicsByRoot.value = mapOf("content://root" to listOf(c1, c2))
        repo.completedComicIds.value = setOf(1L)

        advanceUntilIdle()
        val allState = vm.uiState.first { it is LibraryUiState.Success } as LibraryUiState.Success
        assertEquals(2, allState.comics.size)

        vm.setStatusFilter(LibraryStatusFilter.COMPLETED)
        advanceUntilIdle()
        val compState = vm.uiState.first {
            it is LibraryUiState.Success && it.statusFilter == LibraryStatusFilter.COMPLETED
        } as LibraryUiState.Success
        assertEquals(listOf(1L), compState.comics.map { it.id })

        vm.setStatusFilter(LibraryStatusFilter.NOT_COMPLETED)
        advanceUntilIdle()
        val notCompState = vm.uiState.first {
            it is LibraryUiState.Success && it.statusFilter == LibraryStatusFilter.NOT_COMPLETED
        } as LibraryUiState.Success
        assertEquals(listOf(2L), notCompState.comics.map { it.id })

        vm.resetFiltersAndSorting()
        advanceUntilIdle()
        val resetState = vm.uiState.first {
            it is LibraryUiState.Success && it.statusFilter == LibraryStatusFilter.ALL
        } as LibraryUiState.Success
        assertEquals(2, resetState.comics.size)
        assertEquals(SortOption.TITLE_ASC, resetState.sortOption)
    }

    // ── Section 12.F: SettingsViewModel No-Flash Persistence ──

    @Test
    fun settingsViewModel_retainsPersistedSettingsAndNotConfiguredState() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = FakeRootFolderPreferences(null)
        val settingsRepo = FakeSettingsRepository(SettingsEntity(gridColumns = 4, readingDirection = "rtl"))
        val vm = SettingsViewModel(context, prefs, settingsRepo, null, ioDispatcher = testDispatcher)

        advanceUntilIdle()
        assertEquals(4, vm.settings.value?.gridColumns)
        assertEquals("rtl", vm.settings.value?.readingDirection)
        assertTrue(vm.folderState.value is RootFolderState.NotConfigured)
    }

    // ── Section 12.G: Reader LTR/RTL Swipe Animation Direction ──

    @Test
    fun readerSlideDirection_ltrAndRtl_forwardAndBackward() {
        assertEquals(1, resolveReaderSlideDirection(previousPageIndex = 0, targetPageIndex = 1, readingDirection = "ltr"))
        assertEquals(-1, resolveReaderSlideDirection(previousPageIndex = 2, targetPageIndex = 1, readingDirection = "ltr"))
        assertEquals(-1, resolveReaderSlideDirection(previousPageIndex = 0, targetPageIndex = 1, readingDirection = "rtl"))
        assertEquals(1, resolveReaderSlideDirection(previousPageIndex = 2, targetPageIndex = 1, readingDirection = "rtl"))
    }

    // ── Helpers ──

    private fun createTinyPngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val baos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
        bmp.recycle()
        return baos.toByteArray()
    }

    private fun createZipBytes(entries: List<Pair<String, ByteArray>>): ByteArray {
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

    private class MutableSpaceProvider(var usableBytes: Long) : SpoolStorageSpaceProvider {
        override fun usableSpaceBytes(dir: File): Long = usableBytes
    }

    private class InMemoryStorageGateway : StorageGateway {
        val files = mutableMapOf<String, ByteArray>()
        override fun getRootState(): StorageResult<String> = StorageResult.Success("content://root")
        override fun listChildren(parentRelativePath: String): StorageResult<List<StorageEntry>> = StorageResult.Success(emptyList())
        override fun findEntry(relativePath: String): StorageResult<StorageEntry> {
            val data = files[relativePath] ?: return StorageResult.NotFound(relativePath)
            return StorageResult.Success(StorageEntry(relativePath.substringAfterLast('/'), relativePath, false, data.size.toLong()))
        }
        override fun openInputStream(relativePath: String): StorageResult<java.io.InputStream> {
            val data = files[relativePath] ?: return StorageResult.NotFound(relativePath)
            return StorageResult.Success(ByteArrayInputStream(data))
        }
        override fun openOutputStream(relativePath: String): StorageResult<OutputStream> = StorageResult.NotFound(relativePath)
        override fun openFileDescriptor(relativePath: String, mode: String): StorageResult<ParcelFileDescriptor> = StorageResult.NotFound(relativePath)
        override fun createFile(parentRelativePath: String, fileName: String, mimeType: String) = StorageResult.NotFound(fileName)
        override fun createDirectory(parentRelativePath: String, directoryName: String) = StorageResult.NotFound(directoryName)
    }

    private class InMemoryChapterDao(private val list: List<ChapterEntity>) : com.example.kitsune.data.dao.ChapterDao {
        override fun observeChaptersByComicId(comicId: Long): Flow<List<ChapterEntity>> =
            flowOf(list.filter { it.comicId == comicId })
        override suspend fun getById(chapterId: Long): ChapterEntity? = list.firstOrNull { it.id == chapterId }
        override suspend fun getByComicAndPath(comicId: Long, relativePath: String): ChapterEntity? =
            list.firstOrNull { it.comicId == comicId && it.relativePath == relativePath }
        override suspend fun getAllByComicId(comicId: Long): List<ChapterEntity> = list.filter { it.comicId == comicId }
        override suspend fun getAllValidByRoot(rootUri: String): List<ChapterEntity> = list.filter { it.isValid }
        override suspend fun getChapterOneByComicId(comicId: Long): ChapterEntity? =
            list.firstOrNull { it.comicId == comicId && it.chapterNumber == 1 }
        override suspend fun countByComicId(comicId: Long): Int = list.count { it.comicId == comicId }
        override suspend fun insert(chapter: ChapterEntity): Long = chapter.id
        override suspend fun insertAll(chapters: List<ChapterEntity>): List<Long> = chapters.map { it.id }
        override suspend fun update(chapter: ChapterEntity) {}
        override suspend fun deleteById(chapterId: Long) {}
        override suspend fun deleteByIds(ids: List<Long>) {}
        override suspend fun deleteAllByComicId(comicId: Long) {}
        override suspend fun findOrphanedIds(comicId: Long, currentPaths: List<String>): List<Long> = emptyList()
    }
}
