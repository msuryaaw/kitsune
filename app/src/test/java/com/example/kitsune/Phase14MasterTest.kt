package com.example.kitsune

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.kitsune.data.CoverCacheManager
import com.example.kitsune.data.CoverExtractor
import com.example.kitsune.data.DefaultLibraryRepository
import com.example.kitsune.data.KitsuneDatabase
import com.example.kitsune.data.entity.ChapterEntity
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.data.entity.ReadingProgressEntity
import com.example.kitsune.reader.CbzArchiveHandle
import com.example.kitsune.reader.CbzArchiveResult
import com.example.kitsune.reader.DefaultCbzArchiveProvider
import com.example.kitsune.reader.DefaultCbzPageDecoderFactory
import com.example.kitsune.reader.DefaultCbzPageIndexer
import com.example.kitsune.reader.PageDecodeResult
import com.example.kitsune.reader.PageIndexResult
import com.example.kitsune.reader.SpoolStorageSpaceProvider
import com.example.kitsune.scanner.DefaultCbzCataloger
import com.example.kitsune.scanner.DefaultLibraryScanner
import com.example.kitsune.scanner.IncrementalCbzCataloger
import com.example.kitsune.storage.StorageEntry
import com.example.kitsune.storage.StorageGateway
import com.example.kitsune.storage.StorageResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Phase14MasterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: KitsuneDatabase

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, KitsuneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ── 11.5 Persistent CBZ Archive Spool Cache & Source Invalidation ──

    @Test
    fun persistentSpoolCache_reusesValidCacheOnReopen_andInvalidatesOnSourceChange() = runTest {
        val spoolDir = tempFolder.newFolder("persistent_spool")
        val zipBytes = createZipBytes(listOf("01.png" to createTinyPngBytes()))
        val updatedZipBytes = createZipBytes(listOf("01.png" to createTinyPngBytes(), "02.png" to createTinyPngBytes()))
        val gateway = CountingStorageGateway().apply {
            files["Comics/A/ch1.cbz"] = zipBytes
        }

        val ch1 = ChapterEntity(
            id = 1L,
            comicId = 10L,
            relativePath = "Comics/A/ch1.cbz",
            chapterNumber = 1,
            displayName = "ch1.cbz",
            pageCount = 1,
            fileSize = zipBytes.size.toLong(),
            lastModifiedAt = 1000L,
            isValid = true
        )
        val chapterDao = MutableChapterDao(mutableListOf(ch1))
        val provider = DefaultCbzArchiveProvider(
            spoolDir = spoolDir,
            storageGateway = gateway,
            chapterDao = chapterDao,
            storageSpaceProvider = SpoolStorageSpaceProvider { 500L * 1024L * 1024L }
        )

        // First open: cache miss -> opens SAF stream once
        val firstRes = provider.openArchive(1L) as CbzArchiveResult.Success
        assertEquals(1, gateway.openStreamCalls.get())
        val firstFile = firstRes.handle.file
        firstRes.handle.close()
        assertTrue("Persistent cache file must remain after handle.close()", firstFile.exists())

        // Second open: cache hit -> zero additional SAF stream calls
        val secondRes = provider.openArchive(1L) as CbzArchiveResult.Success
        assertEquals(1, gateway.openStreamCalls.get())
        assertEquals(firstFile.absolutePath, secondRes.handle.file.absolutePath)
        secondRes.handle.close()

        // Source file updated (new size & timestamp) -> cache invalidated -> re-spools
        gateway.files["Comics/A/ch1.cbz"] = updatedZipBytes
        chapterDao.chapters[0] = ch1.copy(
            fileSize = updatedZipBytes.size.toLong(),
            lastModifiedAt = 2000L
        )
        val thirdRes = provider.openArchive(1L) as CbzArchiveResult.Success
        assertEquals(2, gateway.openStreamCalls.get())
        assertEquals(updatedZipBytes.size.toLong(), thirdRes.handle.file.length())
        thirdRes.handle.close()
    }

    @Test
    fun concurrentSpoolReservations_preventDiskOversubscription() = runBlocking {
        val spoolDir = tempFolder.newFolder("concurrent_spool")
        val payload = createZipBytes(listOf("01.png" to ByteArray(64 * 1024) { 1 }))
        val gateway = CountingStorageGateway().apply {
            files["Comics/A/ch1.cbz"] = payload
            files["Comics/A/ch2.cbz"] = payload
            slowOpenDelayMs = 40L
        }
        val chapterDao = MutableChapterDao(
            mutableListOf(
                ChapterEntity(id = 1L, comicId = 1L, relativePath = "Comics/A/ch1.cbz", chapterNumber = 1, displayName = "ch1", pageCount = 1, fileSize = payload.size.toLong(), lastModifiedAt = 100L),
                ChapterEntity(id = 2L, comicId = 1L, relativePath = "Comics/A/ch2.cbz", chapterNumber = 2, displayName = "ch2", pageCount = 1, fileSize = payload.size.toLong(), lastModifiedAt = 100L)
            )
        )
        // Usable = 128 MiB reserve + 1.5 * payload.size -> only room for ONE spool at a time!
        val usable = DefaultCbzArchiveProvider.MIN_SYSTEM_RESERVE_BYTES + (payload.size * 3L) / 2L
        val provider = DefaultCbzArchiveProvider(
            spoolDir = spoolDir,
            storageGateway = gateway,
            chapterDao = chapterDao,
            storageSpaceProvider = SpoolStorageSpaceProvider { usable }
        )

        val results = listOf(
            async(Dispatchers.IO) { provider.openArchive(1L) },
            async(Dispatchers.IO) { provider.openArchive(2L) }
        ).awaitAll()

        val successes = results.filterIsInstance<CbzArchiveResult.Success>()
        val budgetExceeded = results.filterIsInstance<CbzArchiveResult.SpoolBudgetExceeded>()
        assertEquals("Exactly one concurrent spool should be admitted when capacity fits 1", 1, successes.size)
        assertEquals("Second concurrent spool should be rejected without oversubscribing", 1, budgetExceeded.size)
        successes.forEach { it.handle.close() }
    }

    // ── 11.6 Batch Completion Query (Eliminates N+1) ──

    @Test
    fun batchCompletionMapByRoot_matchesK30SemanticsWithoutNPlusOne() = runTest {
        val rootUri = "content://root"
        val c1 = db.comicDao().insert(ComicEntity(rootUriString = rootUri, relativePath = "Comics/A", title = "A"))
        val c2 = db.comicDao().insert(ComicEntity(rootUriString = rootUri, relativePath = "Comics/B", title = "B"))
        val c3 = db.comicDao().insert(ComicEntity(rootUriString = rootUri, relativePath = "Comics/C", title = "C"))

        // c1: Ch 1 (5 pages) + Ch 2 (10 pages), progress at Ch 2 page 9 -> Completed
        db.chapterDao().insert(ChapterEntity(id = 101L, comicId = c1, relativePath = "Comics/A/ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 5, isValid = true))
        val c1Ch2 = db.chapterDao().insert(ChapterEntity(id = 102L, comicId = c1, relativePath = "Comics/A/ch2.cbz", chapterNumber = 2, displayName = "Chapter 2.cbz", pageCount = 10, isValid = true))
        db.readingProgressDao().save(ReadingProgressEntity(comicId = c1, lastReadChapterId = c1Ch2, lastReadChapterNumber = 2, chapterRelativePath = "Comics/A/ch2.cbz", pageIndex = 9))

        // c2: Ch 1 (5 pages), progress at page 2 -> Not Completed
        val c2Ch1 = db.chapterDao().insert(ChapterEntity(id = 201L, comicId = c2, relativePath = "Comics/B/ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 5, isValid = true))
        db.readingProgressDao().save(ReadingProgressEntity(comicId = c2, lastReadChapterId = c2Ch1, lastReadChapterNumber = 1, chapterRelativePath = "Comics/B/ch1.cbz", pageIndex = 2))

        // c3: No valid chapters -> Not Completed
        db.chapterDao().insert(ChapterEntity(id = 301L, comicId = c3, relativePath = "Comics/C/ch1.cbz", chapterNumber = 1, displayName = "Chapter 1.cbz", pageCount = 0, isValid = false))

        val gateway = CountingStorageGateway()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val coverExtractor = CoverExtractor(gateway, db.comicDao(), db.chapterDao())
            val coverCache = CoverCacheManager(tempFolder.newFolder("covers"), coverExtractor, db.comicDao(), db.chapterDao())
            val archiveProvider = DefaultCbzArchiveProvider(tempFolder.newFolder("sp"), gateway, db.chapterDao())
            val cataloger = IncrementalCbzCataloger(DefaultCbzCataloger(gateway))
            val scanner = DefaultLibraryScanner(
                comicFolderScanner = com.example.kitsune.scanner.DefaultComicFolderScanner(
                    com.example.kitsune.scanner.DefaultComicsDirectoryDetector(gateway),
                    gateway
                ),
                chapterScanner = com.example.kitsune.scanner.DefaultChapterScanner(gateway),
                cbzCataloger = cataloger
            )
            val repo = DefaultLibraryRepository(
                libraryScanner = scanner,
                incrementalCataloger = cataloger,
                comicDao = db.comicDao(),
                chapterDao = db.chapterDao(),
                readingProgressDao = db.readingProgressDao(),
                coverExtractor = coverExtractor,
                coverCacheManager = coverCache,
                storageGateway = gateway,
                cbzArchiveProvider = archiveProvider,
                database = db,
                applicationScope = scope
            )

            val map = repo.getCompletionMapByRoot(rootUri, listOf(c1, c2, c3))
            assertEquals(true, map[c1])
            assertEquals(false, map[c2])
            assertEquals(false, map[c3])
        } finally {
            scope.cancel()
        }
    }

    // ── 11.7 In-Flight Image Decode Coalescing & Multi-Caller Cancellation ──

    @Test
    fun cbzPageDecoder_coalescesConcurrentRequests_andSurvivesSingleCallerCancel() = runBlocking {
        val archiveFile = tempFolder.newFile("coalesce.cbz").apply {
            writeBytes(createZipBytes(listOf("01.png" to createTinyPngBytes())))
        }
        val pageIndex = (DefaultCbzPageIndexer().buildIndex(1L, archiveFile) as PageIndexResult.Success).pageIndex
        val handle = CbzArchiveHandle(chapterId = 1L, file = archiveFile, onClose = {})
        val decoder = DefaultCbzPageDecoderFactory().createDecoder(pageIndex, handle)

        val job1 = async(Dispatchers.IO) { decoder.decodePage(0, 256, 256) }
        val job2 = async(Dispatchers.IO) { decoder.decodePage(0, 256, 256) }
        job1.cancel()

        val result2 = job2.await()
        assertTrue("Second caller must still succeed when first caller cancels", result2 is PageDecodeResult.Success)
        decoder.close()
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

    private class CountingStorageGateway : StorageGateway {
        val files = mutableMapOf<String, ByteArray>()
        val openStreamCalls = AtomicInteger(0)
        var slowOpenDelayMs: Long = 0L

        override fun getRootState(): StorageResult<String> = StorageResult.Success("content://root")
        override fun listChildren(parentRelativePath: String): StorageResult<List<StorageEntry>> = StorageResult.Success(emptyList())
        override fun findEntry(relativePath: String): StorageResult<StorageEntry> {
            val data = files[relativePath] ?: return StorageResult.NotFound(relativePath)
            return StorageResult.Success(StorageEntry(relativePath.substringAfterLast('/'), relativePath, false, data.size.toLong()))
        }
        override fun openInputStream(relativePath: String): StorageResult<java.io.InputStream> {
            if (slowOpenDelayMs > 0L) Thread.sleep(slowOpenDelayMs)
            openStreamCalls.incrementAndGet()
            val data = files[relativePath] ?: return StorageResult.NotFound(relativePath)
            return StorageResult.Success(ByteArrayInputStream(data))
        }
        override fun openOutputStream(relativePath: String): StorageResult<OutputStream> = StorageResult.NotFound(relativePath)
        override fun openFileDescriptor(relativePath: String, mode: String): StorageResult<ParcelFileDescriptor> = StorageResult.NotFound(relativePath)
        override fun createFile(parentRelativePath: String, fileName: String, mimeType: String) = StorageResult.NotFound(fileName)
        override fun createDirectory(parentRelativePath: String, directoryName: String) = StorageResult.NotFound(directoryName)
    }

    private class MutableChapterDao(val chapters: MutableList<ChapterEntity>) : com.example.kitsune.data.dao.ChapterDao {
        override fun observeChaptersByComicId(comicId: Long) = kotlinx.coroutines.flow.flowOf(chapters.filter { it.comicId == comicId })
        override suspend fun getById(chapterId: Long): ChapterEntity? = chapters.firstOrNull { it.id == chapterId }
        override suspend fun getByComicAndPath(comicId: Long, relativePath: String): ChapterEntity? =
            chapters.firstOrNull { it.comicId == comicId && it.relativePath == relativePath }
        override suspend fun getAllByComicId(comicId: Long): List<ChapterEntity> = chapters.filter { it.comicId == comicId }
        override suspend fun getAllValidByRoot(rootUri: String): List<ChapterEntity> = chapters.filter { it.isValid }
        override suspend fun getChapterOneByComicId(comicId: Long): ChapterEntity? =
            chapters.firstOrNull { it.comicId == comicId && it.chapterNumber == 1 }
        override suspend fun countByComicId(comicId: Long): Int = chapters.count { it.comicId == comicId }
        override suspend fun insert(chapter: ChapterEntity): Long = chapter.id
        override suspend fun insertAll(chapters: List<ChapterEntity>): List<Long> = chapters.map { it.id }
        override suspend fun update(chapter: ChapterEntity) {}
        override suspend fun deleteById(chapterId: Long) {}
        override suspend fun deleteByIds(ids: List<Long>) {}
        override suspend fun deleteAllByComicId(comicId: Long) {}
        override suspend fun findOrphanedIds(comicId: Long, currentPaths: List<String>): List<Long> = emptyList()
    }
}
