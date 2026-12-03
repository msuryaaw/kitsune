package com.example.kitsune.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.kitsune.data.entity.ChapterEntity
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.data.entity.ReadingProgressEntity
import com.example.kitsune.scanner.DefaultCbzCataloger
import com.example.kitsune.scanner.ComicFolderScanner
import com.example.kitsune.scanner.ComicsDirectoryDetector
import com.example.kitsune.scanner.DefaultChapterScanner
import com.example.kitsune.scanner.DefaultComicFolderScanner
import com.example.kitsune.scanner.DefaultComicsDirectoryDetector
import com.example.kitsune.scanner.DefaultLibraryScanner
import com.example.kitsune.scanner.IncrementalCbzCataloger
import com.example.kitsune.storage.FakeStorageGateway
import com.example.kitsune.reader.DefaultCbzArchiveProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class IntegratedUiRevisionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: KitsuneDatabase
    private lateinit var repo: DefaultLibraryRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, KitsuneDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        val storageGateway = FakeStorageGateway()
        val detector: ComicsDirectoryDetector = DefaultComicsDirectoryDetector(storageGateway)
        val folderScanner: ComicFolderScanner = DefaultComicFolderScanner(detector, storageGateway)
        val chapterScanner = DefaultChapterScanner(storageGateway)
        val cataloger = DefaultCbzCataloger(storageGateway)
        val incremental = IncrementalCbzCataloger(cataloger)
        val libraryScanner = DefaultLibraryScanner(folderScanner, chapterScanner, incremental)
        val coverExtractor = CoverExtractor(storageGateway, db.comicDao(), db.chapterDao())
        val coverCache = CoverCacheManager(tempFolder.newFolder("covers"), coverExtractor, db.comicDao(), db.chapterDao())
        val archiveProvider = DefaultCbzArchiveProvider(tempFolder.newFolder("spool"), storageGateway, db.chapterDao())

        repo = DefaultLibraryRepository(
            libraryScanner = libraryScanner,
            incrementalCataloger = incremental,
            comicDao = db.comicDao(),
            chapterDao = db.chapterDao(),
            readingProgressDao = db.readingProgressDao(),
            coverExtractor = coverExtractor,
            coverCacheManager = coverCache,
            storageGateway = storageGateway,
            cbzArchiveProvider = archiveProvider,
            database = db,
            applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun setBookmarked_doesNotAutoCreateFavoritCollection_k25() = runTest {
        val comicId = db.comicDao().insert(
            ComicEntity(rootUriString = "content://root", relativePath = "Comics/A", title = "A")
        )
        repo.setBookmarked(comicId, true)

        val collections = db.bookmarkDao().getAllCollections()
        assertTrue("Expected zero bookmark collections (no auto-created Favorit)", collections.isEmpty())
    }

    @Test
    fun dormantCategoryTables_preserveExistingComicsAndBookmarks() = runTest {
        val comicId = db.comicDao().insert(
            ComicEntity(rootUriString = "content://root", relativePath = "Comics/A", title = "A")
        )
        val colId = repo.createBookmarkCollection("Weekend")
        repo.addComicToCollection(colId, comicId)

        assertEquals(1, db.comicDao().observeComicsByRoot("content://root").first().size)
        assertEquals(1, repo.observeComicsInBookmarkCollection(colId, "content://root").first().size)
        assertTrue(db.categoryDao().getAllCategories().isEmpty())
    }

    @Test
    fun isComicCompleted_respectsNaturalOrderAndFinalPage_k30() {
        val ch2 = ChapterEntity(id = 1L, comicId = 10L, relativePath = "ch2.cbz", chapterNumber = 2, displayName = "Chapter 2.cbz", pageCount = 10, isValid = true)
        val ch10 = ChapterEntity(id = 2L, comicId = 10L, relativePath = "ch10.cbz", chapterNumber = 10, displayName = "Chapter 10.cbz", pageCount = 20, isValid = true)
        val chapters = listOf(ch10, ch2) // Intentionally unsorted

        // Finished Chapter 2 -> NOT completed because Chapter 10 exists
        assertFalse(
            LibraryRepository.isComicCompleted(
                chapters,
                ReadingProgressEntity(comicId = 10L, lastReadChapterId = ch2.id, lastReadChapterNumber = 2, chapterRelativePath = "ch2.cbz", pageIndex = 9)
            )
        )

        // On Chapter 10 page 18 (0-based) of 20 -> NOT completed
        assertFalse(
            LibraryRepository.isComicCompleted(
                chapters,
                ReadingProgressEntity(comicId = 10L, lastReadChapterId = ch10.id, lastReadChapterNumber = 10, chapterRelativePath = "ch10.cbz", pageIndex = 18)
            )
        )

        // On Chapter 10 page 19 (0-based, last page) of 20 -> COMPLETED
        assertTrue(
            LibraryRepository.isComicCompleted(
                chapters,
                ReadingProgressEntity(comicId = 10L, lastReadChapterId = ch10.id, lastReadChapterNumber = 10, chapterRelativePath = "ch10.cbz", pageIndex = 19)
            )
        )
    }
}
