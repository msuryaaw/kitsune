package com.example.kitsune

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.kitsune.data.CoverCacheManager
import com.example.kitsune.data.CoverCacheResult
import com.example.kitsune.data.CoverExtractor
import com.example.kitsune.data.KitsuneDatabase
import com.example.kitsune.data.LibraryRepository
import com.example.kitsune.data.dao.ChapterDao
import com.example.kitsune.data.dao.ComicDao
import com.example.kitsune.data.entity.ChapterEntity
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.data.entity.ReadingProgressEntity
import com.example.kitsune.scanner.ChapterFileNameParser
import com.example.kitsune.scanner.ChapterNaturalComparator
import com.example.kitsune.scanner.ChapterParseResult
import com.example.kitsune.scanner.DiscoveredChapter
import com.example.kitsune.storage.FakeStorageGateway
import com.example.kitsune.storage.StorageEntry
import com.example.kitsune.storage.StorageGateway
import com.example.kitsune.storage.StorageResult
import com.example.kitsune.ui.theme.ButtonSizes
import com.example.kitsune.ui.theme.CardSizes
import com.example.kitsune.ui.theme.ControlSizes
import com.example.kitsune.ui.theme.IconContainerSizes
import com.example.kitsune.ui.theme.IconSizes
import com.example.kitsune.ui.theme.Spacing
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class IntegratedPostImplementationFixesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var db: KitsuneDatabase
    private lateinit var comicDao: ComicDao
    private lateinit var chapterDao: ChapterDao
    private lateinit var fakeStorage: FakeStorageGateway
    private var openStreamCount = 0

    private val rootUri = "content://primary%3AKitsune"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, KitsuneDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        comicDao = db.comicDao()
        chapterDao = db.chapterDao()
        fakeStorage = FakeStorageGateway()
        openStreamCount = 0
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ── Issue B: Flexible Chapter Filenames & Natural Ordering ──────────────

    @Test
    fun issueB_flexibleChapterNames_parsedSortedAndCompletedCorrectly() {
        val names = listOf(
            "Vol 01 Ch 010.cbz",
            "001.cbz",
            "Vol 01 Ch 002.cbz",
            "Prologue.CBZ"
        )
        val parsed = names.mapIndexed { idx, name ->
            val res = ChapterFileNameParser.parse(name)
            assertTrue("Expected valid for $name", res is ChapterParseResult.Valid)
            val valid = res as ChapterParseResult.Valid
            val relPath = "Comics/Test/${valid.fileName}"
            DiscoveredChapter(
                fileName = valid.fileName,
                relativePath = relPath,
                chapterNumber = valid.chapterNumber,
                entry = StorageEntry(
                    name = valid.fileName,
                    relativePath = relPath,
                    isDirectory = false,
                    sizeBytes = 100L + idx
                )
            )
        }

        val sorted = parsed.sortedWith(ChapterNaturalComparator)
        assertEquals(
            listOf("001.cbz", "Prologue.CBZ", "Vol 01 Ch 002.cbz", "Vol 01 Ch 010.cbz"),
            sorted.map { it.fileName }
        )

        // Verify K-30 completion works with flexible non-"Chapter N" filenames
        val chapters = sorted.mapIndexed { index, d ->
            val display = (ChapterFileNameParser.parse(d.fileName) as ChapterParseResult.Valid).displayName
            ChapterEntity(
                id = (index + 1).toLong(),
                comicId = 1L,
                relativePath = d.relativePath,
                chapterNumber = d.chapterNumber,
                displayName = display,
                pageCount = 12
            )
        }
        assertEquals("Prologue", chapters[1].displayName)

        val progressOnSecond = ReadingProgressEntity(
            comicId = 1L,
            lastReadChapterId = chapters[1].id,
            lastReadChapterNumber = chapters[1].chapterNumber,
            chapterRelativePath = chapters[1].relativePath,
            pageIndex = 11
        )
        assertFalse(LibraryRepository.isComicCompleted(chapters, progressOnSecond))

        val progressOnLast = ReadingProgressEntity(
            comicId = 1L,
            lastReadChapterId = chapters.last().id,
            lastReadChapterNumber = chapters.last().chapterNumber,
            chapterRelativePath = chapters.last().relativePath,
            pageIndex = 11
        )
        assertTrue(LibraryRepository.isComicCompleted(chapters, progressOnLast))
    }

    // ── Issue C: Automatic cover.jpg Extraction, JPEG Encoding & Fallback ───

    @Test
    fun issueC_ensureCoverGenerated_skipsJunkFallsBackToNextChapterAndWritesValidJpeg() = runTest {
        val coversDir = tempFolder.newFolder("covers")
        val countingGateway = object : StorageGateway by fakeStorage {
            override fun openInputStream(relativePath: String): StorageResult<InputStream> {
                openStreamCount++
                return fakeStorage.openInputStream(relativePath)
            }
        }
        val extractor = CoverExtractor(countingGateway, comicDao, chapterDao)
        val cacheManager = CoverCacheManager(coversDir, extractor, comicDao, chapterDao)

        val comicId = comicDao.insert(
            ComicEntity(
                rootUriString = rootUri,
                relativePath = "Comics/Solo",
                title = "Solo",
                coverEntryPath = null
            )
        )
        // Earliest chapter has no images, second chapter has PNG image + macOS junk
        val ch1Id = chapterDao.insert(
            ChapterEntity(
                comicId = comicId,
                relativePath = "Comics/Solo/000_Intro.cbz",
                chapterNumber = 0,
                displayName = "000_Intro",
                pageCount = 0,
                fileSize = 100L,
                lastModifiedAt = 100L
            )
        )
        val ch2Id = chapterDao.insert(
            ChapterEntity(
                comicId = comicId,
                relativePath = "Comics/Solo/001_Start.cbz",
                chapterNumber = 1,
                displayName = "001_Start",
                pageCount = 1,
                fileSize = 500L,
                lastModifiedAt = 200L
            )
        )

        val ch1Zip = buildZip(mapOf("readme.txt" to "no images".toByteArray()))
        val ch2Zip = buildZip(
            mapOf(
                "__MACOSX/._001.png" to "junk".toByteArray(),
                ".DS_Store" to "junk".toByteArray(),
                "002.png" to createPngBytes(),
                "010.png" to createPngBytes()
            )
        )
        fakeStorage.addFile("Comics/Solo/000_Intro.cbz", ch1Zip)
        fakeStorage.addFile("Comics/Solo/001_Start.cbz", ch2Zip)

        val generated = cacheManager.ensureCoverGenerated(comicId)
        assertTrue("Expected Success or Hit, got $generated", generated is CoverCacheResult.Success)
        val coverFile = (generated as CoverCacheResult.Success).file
        assertEquals(File(File(coversDir, comicId.toString()), "cover.jpg").absolutePath, coverFile.absolutePath)
        assertTrue(coverFile.exists())

        val bytes = coverFile.readBytes()
        assertTrue("Generated cover.jpg must have JPEG SOI header FF D8 FF", bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte())

        val callsAfterFirstGen = openStreamCount
        // Subsequent call with unchanged fingerprint should hit cache without reopening CBZ stream
        val hit = cacheManager.ensureCoverGenerated(comicId)
        assertTrue("Second ensureCoverGenerated should be Hit, got $hit", hit is CoverCacheResult.Hit)
        assertEquals(callsAfterFirstGen, openStreamCount)

        // Mutate metadata on cover source chapter -> invalidates fingerprint & regenerates
        chapterDao.update(chapterDao.getById(ch2Id)!!.copy(lastModifiedAt = 999L))
        val regen = cacheManager.ensureCoverGenerated(comicId)
        assertTrue("Modified metadata should regenerate cover, got $regen", regen is CoverCacheResult.Success)
        assertTrue(openStreamCount > callsAfterFirstGen)
    }

    // ── Issue D, E, F: Source / Token / Contract Verification ───────────────

    @Test
    fun issueF_globalComponentSizingTokens_satisfyMinimumTouchTargetAndScale() {
        assertTrue(Spacing.minInteractiveTouchTarget >= 48.dp)
        assertTrue(Spacing.buttonMinHeight >= 48.dp)
        assertTrue(Spacing.controlMinHeight >= 48.dp)
        assertEquals(48.dp, ButtonSizes.defaultHeight)
        assertEquals(48.dp, ButtonSizes.largeHeight)
        assertEquals(40.dp, ButtonSizes.compactHeight)
        assertEquals(48.dp, ControlSizes.searchFieldHeight)
        assertEquals(48.dp, ControlSizes.touchTargetMin)
        assertEquals(16.dp, IconSizes.small)
        assertEquals(20.dp, IconSizes.medium)
        assertEquals(24.dp, IconSizes.large)
        assertEquals(28.dp, IconSizes.emphasized)
        assertEquals(36.dp, IconContainerSizes.medium)
        assertEquals(56.dp, IconContainerSizes.large)
        assertEquals(12.dp, CardSizes.standardPadding)
        assertEquals(16.dp, CardSizes.featuredPadding)
    }

    private fun createPngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(16, 24, Bitmap.Config.ARGB_8888)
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
}
