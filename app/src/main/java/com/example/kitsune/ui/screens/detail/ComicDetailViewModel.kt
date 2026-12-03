package com.example.kitsune.ui.screens.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.kitsune.data.ChapterAvailabilityResult
import com.example.kitsune.data.ComicIndexingResult
import com.example.kitsune.data.CoverCacheResult
import com.example.kitsune.data.LibraryRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

@OptIn(ExperimentalCoroutinesApi::class)
class ComicDetailViewModel(
    private val comicId: Long,
    private val libraryRepository: LibraryRepository
) : ViewModel() {

    private val eventChannel = Channel<ComicDetailEvent>(Channel.BUFFERED)
    val eventFlow: Flow<ComicDetailEvent> = eventChannel.receiveAsFlow()

    private val isIndexingChapters = MutableStateFlow(false)
    private val indexingError = MutableStateFlow<String?>(null)
    private val chapterIssues = MutableStateFlow<List<com.example.kitsune.scanner.ComicScanIssue>>(emptyList())

    init {
        triggerChapterIndexing()
    }

    fun triggerChapterIndexing() {
        if (isIndexingChapters.value) return
        viewModelScope.launch {
            isIndexingChapters.value = true
            indexingError.value = null
            try {
                when (val result = libraryRepository.indexComicChapters(comicId)) {
                    is ComicIndexingResult.Success -> {
                        chapterIssues.value = result.issues
                    }
                    is ComicIndexingResult.ComicNotFound -> {
                        indexingError.value = "Comic not found."
                    }
                    is ComicIndexingResult.RootNotConfigured -> {
                        indexingError.value = "Storage root folder not configured."
                    }
                    is ComicIndexingResult.ComicDirectoryNotFound -> {
                        indexingError.value = "Comic folder not found on storage."
                    }
                    is ComicIndexingResult.PermissionDenied -> {
                        indexingError.value = result.message
                    }
                    is ComicIndexingResult.Error -> {
                        indexingError.value = result.reason
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                indexingError.value = e.localizedMessage ?: "Failed to index chapters."
            } finally {
                isIndexingChapters.value = false
            }
        }
    }

    val uiState: StateFlow<ComicDetailUiState> = libraryRepository
        .observeComicById(comicId)
        .flatMapLatest { comic ->
            if (comic == null) {
                flowOf(ComicDetailUiState.ComicNotFound)
            } else {
                combine(
                    libraryRepository.observeChaptersByComicId(comicId),
                    isIndexingChapters,
                    indexingError,
                    chapterIssues
                ) { chapters, indexing, error, issues ->
                    val sortedChapters = chapters.sortedWith(
                        Comparator<com.example.kitsune.data.entity.ChapterEntity> { c1, c2 ->
                            com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.displayName, c2.displayName)
                        }.thenComparator { c1, c2 ->
                            com.example.kitsune.scanner.NaturalOrderComparator.compare(c1.relativePath, c2.relativePath)
                        }
                    )
                    if (sortedChapters.isEmpty() && !indexing && error == null && issues.isEmpty()) {
                        ComicDetailUiState.Success(
                            comic = comic,
                            chapters = emptyList(),
                            progress = libraryRepository.getReadingProgress(comicId),
                            isCompleted = false,
                            isIndexingChapters = false,
                            indexingError = null,
                            chapterIssues = emptyList()
                        )
                    } else {
                        val progress = libraryRepository.getReadingProgress(comicId)
                        val completed = LibraryRepository.isComicCompleted(sortedChapters, progress)
                        ComicDetailUiState.Success(
                            comic = comic,
                            chapters = sortedChapters,
                            progress = progress,
                            isCompleted = completed,
                            isIndexingChapters = indexing,
                            indexingError = error,
                            chapterIssues = issues
                        )
                    }
                }
            }
        }
        .catch { throwable ->
            emit(
                ComicDetailUiState.Error(
                    throwable.localizedMessage ?: "Failed to load comic detail."
                )
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ComicDetailUiState.Loading
        )

    fun observeAllBookmarkCollections(): Flow<List<com.example.kitsune.data.entity.BookmarkEntity>> =
        libraryRepository.observeAllBookmarkCollections()

    suspend fun createBookmarkCollection(name: String): Long =
        libraryRepository.createBookmarkCollection(name)

    fun applyBookmarkMemberships(
        addCollectionIds: Set<Long>,
        removeCollectionIds: Set<Long>
    ) {
        viewModelScope.launch {
            try {
                libraryRepository.updateBookmarkMemberships(
                    comicIds = listOf(comicId),
                    addCollectionIds = addCollectionIds,
                    removeCollectionIds = removeCollectionIds
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                eventChannel.send(
                    ComicDetailEvent.ShowFeedback("Failed to update bookmarks: ${e.localizedMessage}")
                )
            }
        }
    }

    fun observeCollectionsForComic(): Flow<List<com.example.kitsune.data.entity.BookmarkEntity>> =
        libraryRepository.observeCollectionsForComic(comicId)

    fun updateComicCollections(selectedCollectionIds: Set<Long>) {
        viewModelScope.launch {
            try {
                val currentCollections = libraryRepository.getCollectionsForComic(comicId)
                val currentIds = currentCollections.map { it.id }.toSet()

                // Add to newly selected collections
                val toAdd = selectedCollectionIds - currentIds
                for (colId in toAdd) {
                    libraryRepository.addComicToCollection(colId, comicId)
                }

                // Remove from unselected collections
                val toRemove = currentIds - selectedCollectionIds
                for (colId in toRemove) {
                    libraryRepository.removeComicFromCollection(colId, comicId)
                }
            } catch (_: Exception) {}
        }
    }

    fun onChapterSelected(chapterId: Long) {
        val currentState = uiState.value
        if (currentState !is ComicDetailUiState.Success) return

        val targetChapter = currentState.chapters.firstOrNull { it.id == chapterId && it.comicId == comicId }
        if (targetChapter == null) {
            viewModelScope.launch {
                eventChannel.send(ComicDetailEvent.ShowFeedback("Chapter is not associated with this comic."))
            }
            return
        }

        viewModelScope.launch {
            try {
                when (val availability = libraryRepository.verifyChapterAvailable(chapterId)) {
                    is ChapterAvailabilityResult.Available -> {
                        eventChannel.send(ComicDetailEvent.NavigateToReader(chapterId))
                    }
                    is ChapterAvailabilityResult.Missing -> {
                        eventChannel.send(
                            ComicDetailEvent.ShowFeedback("Chapter file not found in storage.")
                        )
                    }
                    is ChapterAvailabilityResult.PermissionDenied -> {
                        eventChannel.send(
                            ComicDetailEvent.ShowFeedback("Storage permission disconnected: ${availability.message}")
                        )
                    }
                    is ChapterAvailabilityResult.Error -> {
                        eventChannel.send(
                            ComicDetailEvent.ShowFeedback("Failed to access chapter: ${availability.exception.localizedMessage}")
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                eventChannel.send(
                    ComicDetailEvent.ShowFeedback("Failed to check chapter availability: ${e.localizedMessage}")
                )
            }
        }
    }

    suspend fun getExistingCoverFile(comicId: Long): File? {
        return libraryRepository.getExistingCoverFile(comicId)
    }

    suspend fun getCoverFile(comicId: Long): CoverCacheResult {
        return libraryRepository.getCoverFile(comicId)
    }

    suspend fun releaseCoverFile(file: File) {
        libraryRepository.releaseCoverFile(file)
    }

    class Factory(
        private val comicId: Long,
        private val libraryRepository: LibraryRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(ComicDetailViewModel::class.java)) {
                return ComicDetailViewModel(comicId, libraryRepository) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
