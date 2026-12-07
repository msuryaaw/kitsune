package com.example.kitsune.ui.screens.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.kitsune.core.RootFolderPreferences
import com.example.kitsune.data.LibraryRepository
import com.example.kitsune.data.SettingsRepository
import com.example.kitsune.scanner.ComicsDirectoryDetector
import com.example.kitsune.scanner.ComicsDirectoryState
import com.example.kitsune.scanner.LibraryScanResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModel(
    private val libraryRepository: LibraryRepository,
    private val rootFolderPreferences: RootFolderPreferences,
    private val settingsRepository: SettingsRepository,
    private val comicsDirectoryDetector: ComicsDirectoryDetector,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val isRefreshing = MutableStateFlow(false)
    val searchQuery = MutableStateFlow("")
    val sortOption = MutableStateFlow(SortOption.TITLE_ASC)
    val statusFilter = MutableStateFlow(LibraryStatusFilter.ALL)
    val isBookmarkedOnly = MutableStateFlow(false)
    val displayMode = MutableStateFlow(LibraryDisplayMode.GRID)

    val selectedComicIds = MutableStateFlow<Set<Long>>(emptySet())
    val isSelectionMode = MutableStateFlow(false)

    fun toggleComicSelection(comicId: Long) {
        val current = selectedComicIds.value
        if (current.contains(comicId)) {
            val updated = current - comicId
            selectedComicIds.value = updated
            if (updated.isEmpty()) {
                isSelectionMode.value = false
            }
        } else {
            selectedComicIds.value = current + comicId
            isSelectionMode.value = true
        }
    }

    fun selectAllComics(allComicIds: List<Long>) {
        selectedComicIds.value = allComicIds.toSet()
        if (allComicIds.isNotEmpty()) {
            isSelectionMode.value = true
        }
    }

    fun clearSelection() {
        selectedComicIds.value = emptySet()
        isSelectionMode.value = false
    }

    fun bulkAddToCollection(bookmarkId: Long) {
        val idsToTarget = selectedComicIds.value.toList()
        if (idsToTarget.isEmpty()) return
        viewModelScope.launch {
            try {
                libraryRepository.addComicsToCollection(bookmarkId, idsToTarget)
            } catch (_: Exception) {} finally {
                clearSelection()
            }
        }
    }

    suspend fun getSelectionBookmarkStates(
        collections: List<com.example.kitsune.data.entity.BookmarkEntity>
    ): Map<Long, androidx.compose.ui.state.ToggleableState> {
        val ids = selectedComicIds.value.toList()
        if (ids.isEmpty()) return emptyMap()
        val counts = libraryRepository.getBookmarkMembershipCountsForComics(ids)
        val total = ids.size
        return collections.associate { col ->
            val count = counts[col.id] ?: 0
            val state = when {
                count <= 0 -> androidx.compose.ui.state.ToggleableState.Off
                count >= total -> androidx.compose.ui.state.ToggleableState.On
                else -> androidx.compose.ui.state.ToggleableState.Indeterminate
            }
            col.id to state
        }
    }

    suspend fun createBookmarkCollection(name: String): Long =
        libraryRepository.createBookmarkCollection(name)

    fun applyBookmarkMemberships(
        addCollectionIds: Set<Long>,
        removeCollectionIds: Set<Long>
    ) {
        val idsToTarget = selectedComicIds.value.toList()
        if (idsToTarget.isEmpty()) return
        viewModelScope.launch {
            try {
                libraryRepository.updateBookmarkMemberships(
                    comicIds = idsToTarget,
                    addCollectionIds = addCollectionIds,
                    removeCollectionIds = removeCollectionIds
                )
            } catch (_: Exception) {} finally {
                clearSelection()
            }
        }
    }

    fun observeAllBookmarkCollections(): Flow<List<com.example.kitsune.data.entity.BookmarkEntity>> =
        libraryRepository.observeAllBookmarkCollections()

    fun setDisplayMode(mode: LibraryDisplayMode) {
        displayMode.value = mode
    }

    // Manual Scan in Settings is the sole trigger for syncLibrary().
    // LibraryViewModel only observes persisted Room data reactively.

    val uiState: StateFlow<LibraryUiState> = rootFolderPreferences
        .observeRootUriString()
        .flatMapLatest { rootUri ->
            if (rootUri.isNullOrBlank()) {
                flowOf(LibraryUiState.RootNotConfigured)
            } else {
                combine(
                    libraryRepository.observeComicsByRoot(rootUri),
                    settingsRepository.observeSettings(),
                    libraryRepository.observeLastScanResult(),
                    isRefreshing,
                    searchQuery,
                    sortOption,
                    statusFilter,
                    isBookmarkedOnly,
                    libraryRepository.observeBookmarkedComicsByRoot(rootUri),
                    selectedComicIds,
                    isSelectionMode,
                    displayMode
                ) { flows: Array<Any?> ->
                    @Suppress("UNCHECKED_CAST")
                    val allComics = flows[0] as List<com.example.kitsune.data.entity.ComicEntity>
                    val settings = flows[1] as com.example.kitsune.data.entity.SettingsEntity
                    val scanResult = flows[2] as LibraryScanResult?
                    val refreshing = flows[3] as Boolean
                    val query = flows[4] as String
                    val sort = flows[5] as SortOption
                    val currentStatusFilter = flows[6] as LibraryStatusFilter
                    val bookmarkedOnly = flows[7] as Boolean
                    @Suppress("UNCHECKED_CAST")
                    val bookmarkedComics = flows[8] as List<com.example.kitsune.data.entity.ComicEntity>
                    val bookmarkedIds = bookmarkedComics.map { it.id }.toSet()
                    @Suppress("UNCHECKED_CAST")
                    val selIds = flows[9] as Set<Long>
                    val selMode = flows[10] as Boolean
                    val mode = flows[11] as LibraryDisplayMode

                    val comics = allComics

                    if (allComics.isNotEmpty()) {
                        flow<LibraryUiState> {
                            val trimmedQuery = query.trim()

                            // 1. Search Filter
                            val searchFiltered = if (trimmedQuery.isBlank()) {
                                comics
                            } else {
                                comics.filter {
                                    it.title.contains(trimmedQuery, ignoreCase = true) ||
                                        (it.author?.contains(trimmedQuery, ignoreCase = true) == true)
                                }
                            }

                            // 2. Bookmark Filter
                            val bookmarkFiltered = if (bookmarkedOnly) {
                                searchFiltered.filter { bookmarkedIds.contains(it.id) }
                            } else {
                                searchFiltered
                            }

                            // 3. Completion Status Filter (K-30, batch query)
                            val statusFiltered = when (currentStatusFilter) {
                                LibraryStatusFilter.ALL -> bookmarkFiltered
                                LibraryStatusFilter.COMPLETED,
                                LibraryStatusFilter.NOT_COMPLETED -> {
                                    val completionMap = libraryRepository.getCompletionMapByRoot(
                                        rootUri,
                                        bookmarkFiltered.map { it.id }
                                    )
                                    val wantCompleted = currentStatusFilter == LibraryStatusFilter.COMPLETED
                                    bookmarkFiltered.filter { (completionMap[it.id] == true) == wantCompleted }
                                }
                            }

                            // 4. Natural Deterministic Sorting
                            val finalComics = when (sort) {
                                SortOption.TITLE_ASC ->
                                    statusFiltered.sortedWith(
                                        Comparator<com.example.kitsune.data.entity.ComicEntity> { c1, c2 ->
                                            com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.title, c2.title)
                                        }.thenBy { it.relativePath }
                                    )
                                SortOption.TITLE_DESC ->
                                    statusFiltered.sortedWith(
                                        Comparator<com.example.kitsune.data.entity.ComicEntity> { c1, c2 ->
                                            com.example.kitsune.scanner.NaturalOrderComparator.compare(c2.title, c1.title)
                                        }.thenBy { it.relativePath }
                                    )
                                SortOption.LAST_READ_DESC ->
                                    statusFiltered.sortedWith(
                                        compareByDescending<com.example.kitsune.data.entity.ComicEntity> { it.lastReadAt ?: 0L }
                                            .thenComparing { c1, c2 ->
                                                com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.title, c2.title)
                                            }
                                            .thenBy { it.relativePath }
                                    )
                            }

                            if (finalComics.isNotEmpty()) {
                                val issuesCount = (scanResult as? LibraryScanResult.Success)?.issues?.size ?: 0
                                emit(
                                    LibraryUiState.Success(
                                        rootUriString = rootUri,
                                        comics = finalComics,
                                        bookmarkedComicIds = bookmarkedIds,
                                        gridColumns = settings.gridColumns.coerceIn(2, 4),
                                        issuesCount = issuesCount,
                                        searchQuery = query,
                                        sortOption = sort,
                                        statusFilter = currentStatusFilter,
                                        isBookmarkedOnly = bookmarkedOnly,
                                        selectedComicIds = selIds,
                                        isSelectionMode = selMode,
                                        displayMode = mode,
                                        isRefreshing = refreshing
                                    )
                                )
                            } else {
                                emit(
                                    LibraryUiState.SearchNoResults(
                                        rootUriString = rootUri,
                                        bookmarkedComicIds = bookmarkedIds,
                                        searchQuery = query,
                                        gridColumns = settings.gridColumns.coerceIn(2, 4),
                                        sortOption = sort,
                                        statusFilter = currentStatusFilter,
                                        isBookmarkedOnly = bookmarkedOnly,
                                        displayMode = mode
                                    )
                                )
                            }
                        }
                    } else if (refreshing) {
                        flowOf(LibraryUiState.Loading)
                    } else {
                        flow {
                            emit(mapEmptyComicsStateAsync(scanResult))
                        }
                    }
                }.flatMapLatest { it }
                .catch { throwable ->
                    emit(
                        LibraryUiState.Error(
                            throwable.localizedMessage
                                ?: "Failed to load comics from database."
                        )
                    )
                }
            }
        }
        .catch { throwable ->
            emit(
                LibraryUiState.Error(
                    throwable.localizedMessage ?: "Unexpected error while monitoring storage root."
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Lazily,
            initialValue = LibraryUiState.Loading
        )

    private suspend fun mapEmptyComicsStateAsync(scanResult: LibraryScanResult?): LibraryUiState {
        return when (scanResult) {
            is LibraryScanResult.RootNotConfigured -> LibraryUiState.RootNotConfigured
            is LibraryScanResult.PermissionDenied -> LibraryUiState.PermissionDenied(scanResult.message)
            is LibraryScanResult.ComicsDirectoryNotFound -> LibraryUiState.ComicsDirectoryNotFound
            is LibraryScanResult.EmptyComicsDirectory -> LibraryUiState.EmptyComicsDirectory
            is LibraryScanResult.Error -> LibraryUiState.Error(scanResult.exception.localizedMessage ?: "Failed to scan comic library.")
            else -> {
                val dirState = withContext(ioDispatcher) {
                    comicsDirectoryDetector.detectComicsDirectory()
                }
                when (dirState) {
                    is ComicsDirectoryState.RootNotConfigured -> LibraryUiState.RootNotConfigured
                    is ComicsDirectoryState.PermissionDenied -> LibraryUiState.PermissionDenied(dirState.message)
                    is ComicsDirectoryState.DirectoryNotFound, is ComicsDirectoryState.NotADirectory -> LibraryUiState.ComicsDirectoryNotFound
                    is ComicsDirectoryState.Empty -> LibraryUiState.EmptyComicsDirectory
                    is ComicsDirectoryState.Ready -> LibraryUiState.NoValidChapters
                    is ComicsDirectoryState.Error -> LibraryUiState.Error(dirState.exception.localizedMessage ?: "Failed to inspect Comics directory.")
                }
            }
        }
    }

    fun refreshLibrary() {
        // Manual Scan in Settings is the sole trigger for library synchronization.
    }

    fun createComicsDirectory() {
        viewModelScope.launch {
            val rootUri = rootFolderPreferences.getRootUriString()
            if (!rootUri.isNullOrBlank()) {
                libraryRepository.ensureComicsDirectory()
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        searchQuery.value = query
    }

    fun setSortOption(option: SortOption) {
        sortOption.value = option
    }

    fun setStatusFilter(filter: LibraryStatusFilter) {
        statusFilter.value = filter
    }

    fun setBookmarkedFilter(bookmarkedOnly: Boolean) {
        isBookmarkedOnly.value = bookmarkedOnly
    }

    fun resetFiltersAndSorting() {
        searchQuery.value = ""
        statusFilter.value = LibraryStatusFilter.ALL
        isBookmarkedOnly.value = false
        sortOption.value = SortOption.TITLE_ASC
    }

    fun setGridColumns(columns: Int) {
        viewModelScope.launch {
            settingsRepository.setGridColumns(columns)
        }
    }

    fun toggleBookmark(comicId: Long, currentIsBookmarked: Boolean) {
        viewModelScope.launch {
            try {
                libraryRepository.setBookmarked(comicId, !currentIsBookmarked)
            } catch (_: Exception) {}
        }
    }

    suspend fun getExistingCoverFile(comicId: Long): java.io.File? {
        return libraryRepository.getExistingCoverFile(comicId)
    }

    suspend fun getCoverFile(comicId: Long): com.example.kitsune.data.CoverCacheResult {
        return libraryRepository.getCoverFile(comicId)
    }

    suspend fun releaseCoverFile(file: java.io.File) {
        libraryRepository.releaseCoverFile(file)
    }

    class Factory(
        private val libraryRepository: LibraryRepository,
        private val rootFolderPreferences: RootFolderPreferences,
        private val settingsRepository: SettingsRepository,
        private val comicsDirectoryDetector: ComicsDirectoryDetector
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(LibraryViewModel::class.java)) {
                return LibraryViewModel(libraryRepository, rootFolderPreferences, settingsRepository, comicsDirectoryDetector) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
