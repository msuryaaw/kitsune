package com.example.kitsune.core

import android.content.Context
import androidx.room.Room
import com.example.kitsune.data.CoverCacheManager
import com.example.kitsune.data.CoverExtractor
import com.example.kitsune.data.DefaultLibraryRepository
import com.example.kitsune.data.DefaultSettingsRepository
import com.example.kitsune.data.KitsuneDatabase
import com.example.kitsune.data.LibraryRepository
import com.example.kitsune.data.SettingsRepository
import com.example.kitsune.scanner.CbzCataloger
import com.example.kitsune.scanner.ChapterScanner
import com.example.kitsune.scanner.ComicFolderScanner
import com.example.kitsune.scanner.ComicsDirectoryDetector
import com.example.kitsune.scanner.DefaultCbzCataloger
import com.example.kitsune.scanner.DefaultChapterScanner
import com.example.kitsune.scanner.DefaultComicFolderScanner
import com.example.kitsune.scanner.DefaultComicsDirectoryDetector
import com.example.kitsune.scanner.DefaultLibraryScanner
import com.example.kitsune.scanner.IncrementalCbzCataloger
import com.example.kitsune.scanner.LibraryScanner
import com.example.kitsune.storage.SafStorageGateway
import com.example.kitsune.storage.StorageGateway
import java.io.File

/**
 * Dependency container contract for Kitsune application.
 * Provides application-level dependencies via constructor injection / manual DI.
 */
interface AppContainer {
    val rootFolderPreferences: RootFolderPreferences
    val storageGateway: StorageGateway
    val comicsDirectoryDetector: ComicsDirectoryDetector
    val comicFolderScanner: ComicFolderScanner
    val chapterScanner: ChapterScanner
    val cbzCataloger: CbzCataloger
    val incrementalCbzCataloger: IncrementalCbzCataloger
    val libraryScanner: LibraryScanner
    val database: KitsuneDatabase
    val coverExtractor: CoverExtractor
    val coverCacheManager: CoverCacheManager
    val cbzArchiveProvider: com.example.kitsune.reader.CbzArchiveProvider
    val cbzPageIndexer: com.example.kitsune.reader.CbzPageIndexer
    val cbzPageDecoderFactory: com.example.kitsune.reader.CbzPageDecoderFactory
    val applicationScope: kotlinx.coroutines.CoroutineScope
    val libraryRepository: LibraryRepository
    val settingsRepository: SettingsRepository
}

/**
 * Default implementation of [AppContainer] providing real application dependencies.
 */
class DefaultAppContainer(
    private val appContext: Context
) : AppContainer {
    override val rootFolderPreferences: RootFolderPreferences by lazy {
        SharedPrefsRootFolderPreferences(appContext)
    }

    override val storageGateway: StorageGateway by lazy {
        SafStorageGateway(appContext, rootFolderPreferences)
    }

    override val comicsDirectoryDetector: ComicsDirectoryDetector by lazy {
        DefaultComicsDirectoryDetector(storageGateway)
    }

    override val comicFolderScanner: ComicFolderScanner by lazy {
        DefaultComicFolderScanner(comicsDirectoryDetector, storageGateway)
    }

    override val chapterScanner: ChapterScanner by lazy {
        DefaultChapterScanner(storageGateway)
    }

    override val cbzCataloger: CbzCataloger by lazy {
        DefaultCbzCataloger(storageGateway)
    }

    override val incrementalCbzCataloger: IncrementalCbzCataloger by lazy {
        IncrementalCbzCataloger(cbzCataloger)
    }

    override val libraryScanner: LibraryScanner by lazy {
        DefaultLibraryScanner(comicFolderScanner, chapterScanner, incrementalCbzCataloger)
    }

    override val database: KitsuneDatabase by lazy {
        Room.databaseBuilder(
            appContext,
            KitsuneDatabase::class.java,
            "kitsune_db"
        ).addMigrations(
            KitsuneDatabase.MIGRATION_1_2,
            KitsuneDatabase.MIGRATION_2_3,
            KitsuneDatabase.MIGRATION_3_4,
            KitsuneDatabase.MIGRATION_4_5,
            KitsuneDatabase.MIGRATION_5_6,
            KitsuneDatabase.MIGRATION_6_7,
            KitsuneDatabase.MIGRATION_7_8
        )
        .build()
    }

    override val coverExtractor: CoverExtractor by lazy {
        CoverExtractor(
            storageGateway = storageGateway,
            comicDao = database.comicDao(),
            chapterDao = database.chapterDao()
        )
    }

    override val coverCacheManager: CoverCacheManager by lazy {
        CoverCacheManager(
            cacheDir = File(appContext.filesDir, "covers"),
            coverExtractor = coverExtractor,
            comicDao = database.comicDao(),
            chapterDao = database.chapterDao()
        )
    }

    override val cbzArchiveProvider: com.example.kitsune.reader.CbzArchiveProvider by lazy {
        com.example.kitsune.reader.DefaultCbzArchiveProvider(
            spoolDir = File(appContext.cacheDir, "reader_spool"),
            storageGateway = storageGateway,
            chapterDao = database.chapterDao()
        )
    }

    override val cbzPageIndexer: com.example.kitsune.reader.CbzPageIndexer by lazy {
        com.example.kitsune.reader.DefaultCbzPageIndexer()
    }

    override val cbzPageDecoderFactory: com.example.kitsune.reader.CbzPageDecoderFactory by lazy {
        com.example.kitsune.reader.DefaultCbzPageDecoderFactory()
    }

    override val applicationScope: kotlinx.coroutines.CoroutineScope by lazy {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    }

    override val libraryRepository: LibraryRepository by lazy {
        DefaultLibraryRepository(
            libraryScanner = libraryScanner,
            incrementalCataloger = incrementalCbzCataloger,
            comicDao = database.comicDao(),
            chapterDao = database.chapterDao(),
            readingProgressDao = database.readingProgressDao(),
            coverExtractor = coverExtractor,
            coverCacheManager = coverCacheManager,
            storageGateway = storageGateway,
            cbzArchiveProvider = cbzArchiveProvider,
            database = database,
            applicationScope = applicationScope
        )
    }

    override val settingsRepository: SettingsRepository by lazy {
        DefaultSettingsRepository(
            settingsDao = database.settingsDao()
        )
    }
}
