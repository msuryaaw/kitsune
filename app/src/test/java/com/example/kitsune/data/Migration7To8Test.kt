package com.example.kitsune.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class Migration7To8Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun migration7To8_createsCategoriesTables_withZeroDefaultCategories_andPreservesExistingData() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File(tempFolder.newFolder(), "migration_7_8.db")

        val helperFactory = FrameworkSQLiteOpenHelperFactory()
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbFile.absolutePath)
            .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(7) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `comics` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `rootUriString` TEXT NOT NULL,
                            `relativePath` TEXT NOT NULL,
                            `title` TEXT NOT NULL,
                            `type` TEXT,
                            `language` TEXT,
                            `author` TEXT,
                            `isBookmarked` INTEGER NOT NULL,
                            `lastReadAt` INTEGER,
                            `coverEntryPath` TEXT,
                            `lastScannedAt` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_comics_rootUriString_relativePath` ON `comics` (`rootUriString`, `relativePath`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_comics_rootUriString_title` ON `comics` (`rootUriString`, `title`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_comics_isBookmarked` ON `comics` (`isBookmarked`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_comics_lastReadAt` ON `comics` (`lastReadAt`)")

                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `chapters` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `comicId` INTEGER NOT NULL,
                            `relativePath` TEXT NOT NULL,
                            `chapterNumber` INTEGER NOT NULL,
                            `displayName` TEXT NOT NULL,
                            `pageCount` INTEGER NOT NULL,
                            `fileSize` INTEGER,
                            `lastModifiedAt` INTEGER,
                            `isValid` INTEGER NOT NULL,
                            FOREIGN KEY(`comicId`) REFERENCES `comics`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_chapters_comicId_chapterNumber` ON `chapters` (`comicId`, `chapterNumber`)")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_chapters_comicId_relativePath` ON `chapters` (`comicId`, `relativePath`)")

                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `reading_progress` (
                            `comicId` INTEGER NOT NULL,
                            `lastReadChapterId` INTEGER,
                            `lastReadChapterNumber` INTEGER NOT NULL,
                            `chapterRelativePath` TEXT NOT NULL,
                            `pageIndex` INTEGER NOT NULL,
                            `scrollOffset` INTEGER NOT NULL,
                            `updatedAt` INTEGER NOT NULL,
                            PRIMARY KEY(`comicId`),
                            FOREIGN KEY(`comicId`) REFERENCES `comics`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_reading_progress_comicId` ON `reading_progress` (`comicId`)")

                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `app_settings` (
                            `id` INTEGER NOT NULL,
                            `gridColumns` INTEGER NOT NULL,
                            `theme` TEXT NOT NULL,
                            `readingDirection` TEXT NOT NULL,
                            `readerMode` TEXT NOT NULL,
                            `pageFit` TEXT NOT NULL,
                            `readingMode` TEXT NOT NULL DEFAULT 'ltr',
                            `keepScreenAwake` INTEGER NOT NULL DEFAULT 0,
                            PRIMARY KEY(`id`)
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `bookmarks` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `name` TEXT NOT NULL,
                            `createdAt` INTEGER NOT NULL,
                            `updatedAt` INTEGER NOT NULL,
                            `displayOrder` INTEGER NOT NULL DEFAULT 0
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `comic_bookmark_cross_ref` (
                            `bookmarkId` INTEGER NOT NULL,
                            `comicId` INTEGER NOT NULL,
                            PRIMARY KEY(`bookmarkId`, `comicId`),
                            FOREIGN KEY(`bookmarkId`) REFERENCES `bookmarks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                            FOREIGN KEY(`comicId`) REFERENCES `comics`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """.trimIndent()
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_comic_bookmark_cross_ref_bookmarkId` ON `comic_bookmark_cross_ref` (`bookmarkId`)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_comic_bookmark_cross_ref_comicId` ON `comic_bookmark_cross_ref` (`comicId`)")

                    db.execSQL("INSERT INTO comics (id, rootUriString, relativePath, title, isBookmarked, lastScannedAt) VALUES (1, 'content://root', 'Comics/One', 'One', 0, 1000)")
                    db.execSQL("INSERT INTO bookmarks (id, name, createdAt, updatedAt, displayOrder) VALUES (10, 'My Picks', 1000, 1000, 0)")
                    db.execSQL("INSERT INTO comic_bookmark_cross_ref (bookmarkId, comicId) VALUES (10, 1)")
                }

                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()

        helperFactory.create(config).writableDatabase.close()

        val db = Room.databaseBuilder(context, KitsuneDatabase::class.java, dbFile.absolutePath)
            .addMigrations(KitsuneDatabase.MIGRATION_7_8)
            .allowMainThreadQueries()
            .build()

        try {
            // Zero default categories
            val categories = db.categoryDao().getAllCategories()
            assertTrue(categories.isEmpty())

            // Existing data preserved
            val comics = db.comicDao().observeComicsByRoot("content://root").first()
            assertEquals(1, comics.size)
            assertEquals("One", comics[0].title)
            val bookmarks = db.bookmarkDao().getAllCollections()
            assertEquals(1, bookmarks.size)
            assertEquals("My Picks", bookmarks[0].name)

            // Can create category and link comic without affecting bookmarks
            val catId = db.categoryDao().insertCategory(
                com.example.kitsune.data.entity.CategoryEntity(name = "Action", displayOrder = 0)
            )
            db.categoryDao().addComicToCategory(
                com.example.kitsune.data.entity.ComicCategoryCrossRef(categoryId = catId, comicId = 1L)
            )
            val comicsInCat = db.categoryDao().observeComicsInCategory(catId, "content://root").first()
            assertEquals(1, comicsInCat.size)

            // Deleting category does not delete comic or bookmark
            db.categoryDao().deleteCategoryById(catId)
            assertEquals(1, db.comicDao().observeComicsByRoot("content://root").first().size)
            assertEquals(1, db.bookmarkDao().getAllCollections().size)
        } finally {
            db.close()
        }
    }
}
