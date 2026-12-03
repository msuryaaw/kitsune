package com.example.kitsune.ui.screens.library

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kitsune.ui.theme.ComponentShapes
import com.example.kitsune.ui.theme.Spacing
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.kitsune.data.CoverCacheResult
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.ui.components.KitsuneDisplayAndSortingSheet
import com.example.kitsune.ui.components.KitsuneSegmentedControl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe one-shot releaser ensuring an acquired cover [file] is released exactly once.
 */
class OneShotFileReleaser(
    private val file: File,
    private val onRelease: (File) -> Unit
) {
    private val released = AtomicBoolean(false)

    fun release() {
        if (released.compareAndSet(false, true)) {
            onRelease(file)
        }
    }
}

/**
 * UI State for rendering comic cover images.
 */
sealed interface CoverUiState {
    object Loading : CoverUiState
    data class Loaded(val imageBitmap: ImageBitmap) : CoverUiState
    object Unavailable : CoverUiState
    object Error : CoverUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onComicClick: (Long) -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onBackClick: (() -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var showDisplaySheet by remember { mutableStateOf(false) }

    if (showDisplaySheet) {
        val (sortOpt, bookmarkedOnly, gridCols, dispMode) = when (val s = uiState) {
            is LibraryUiState.Success -> Quadruple(s.sortOption, s.isBookmarkedOnly, s.gridColumns, s.displayMode)
            is LibraryUiState.SearchNoResults -> Quadruple(s.sortOption, s.isBookmarkedOnly, s.gridColumns, s.displayMode)
            else -> Quadruple(SortOption.TITLE_ASC, false, 3, LibraryDisplayMode.GRID)
        }
        KitsuneDisplayAndSortingSheet(
            gridColumns = gridCols,
            onGridColumnsChange = { viewModel.setGridColumns(it) },
            sortOptions = SortOption.entries.map { it to it.displayName },
            selectedSort = sortOpt,
            onSortOptionChange = { viewModel.setSortOption(it) },
            displayMode = dispMode,
            onDisplayModeChange = { viewModel.setDisplayMode(it) },
            isBookmarkedOnly = bookmarkedOnly,
            onBookmarkedFilterChange = { viewModel.setBookmarkedFilter(it) },
            onResetClick = { viewModel.resetFiltersAndSorting() },
            onDismiss = { showDisplaySheet = false }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(
                horizontal = Spacing.screenHorizontalPadding,
                vertical = Spacing.screenVerticalPadding
            ),
    ) {
        if (onBackClick != null) {
            val itemCount = (uiState as? LibraryUiState.Success)?.comics?.size
            com.example.kitsune.ui.components.KitsuneBackToolbar(
                title = "Library",
                onBack = onBackClick,
                badgeCount = itemCount,
                actions = {
                    if (uiState is LibraryUiState.Success || uiState is LibraryUiState.SearchNoResults) {
                        IconButton(onClick = { showDisplaySheet = true }) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Display and Filter Options"
                            )
                        }
                    }
                }
            )
        }
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
        when (val state = uiState) {
            is LibraryUiState.Loading -> {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            is LibraryUiState.RootNotConfigured -> {
                RootNotConfiguredView(
                    onNavigateToSettings = onNavigateToSettings,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            is LibraryUiState.PermissionDenied -> {
                PermissionDeniedView(
                    message = state.message,
                    onNavigateToSettings = onNavigateToSettings,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            is LibraryUiState.ComicsDirectoryNotFound -> {
                ComicsDirectoryNotFoundView(
                    onCreateComicsDirectory = { viewModel.createComicsDirectory() },
                    onNavigateToSettings = onNavigateToSettings,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            is LibraryUiState.EmptyComicsDirectory -> {
                EmptyComicsDirectoryView(
                    onRefresh = { viewModel.refreshLibrary() },
                    onNavigateToSettings = onNavigateToSettings,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            is LibraryUiState.NoValidChapters -> {
                NoValidChaptersView(
                    onRefresh = { viewModel.refreshLibrary() },
                    onNavigateToSettings = onNavigateToSettings,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            is LibraryUiState.Success -> {
                LibrarySuccessView(
                    comics = state.comics,
                    bookmarkedComicIds = state.bookmarkedComicIds,
                    gridColumns = state.gridColumns,
                    issuesCount = state.issuesCount,
                    searchQuery = state.searchQuery,
                    sortOption = state.sortOption,
                    statusFilter = state.statusFilter,
                    isBookmarkedOnly = state.isBookmarkedOnly,
                    selectedComicIds = state.selectedComicIds,
                    isSelectionMode = state.isSelectionMode,
                    displayMode = state.displayMode,
                    isRefreshing = state.isRefreshing,
                    viewModel = viewModel,
                    onComicClick = onComicClick,
                    onOpenDisplaySheet = { showDisplaySheet = true }
                )
            }
            is LibraryUiState.SearchNoResults -> {
                SearchNoResultsView(
                    searchQuery = state.searchQuery,
                    sortOption = state.sortOption,
                    statusFilter = state.statusFilter,
                    isBookmarkedOnly = state.isBookmarkedOnly,
                    viewModel = viewModel,
                    onOpenDisplaySheet = { showDisplaySheet = true },
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
            is LibraryUiState.Error -> {
                LibraryErrorView(
                    message = state.message,
                    onRetry = { viewModel.refreshLibrary() },
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}
}

@Composable
private fun RootNotConfiguredView(
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.extraLarge),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.FolderOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = Spacing.medium),
            )
            Text(
                text = "Root Folder Not Configured",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(modifier = Modifier.height(Spacing.small))
            Text(
                text = "Select a 'Kitsune' folder in device storage containing a 'Comics' subfolder to load comics.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Spacing.large))
            Button(onClick = onNavigateToSettings) {
                Text("Open Settings")
            }
        }
    }
}

@Composable
private fun PermissionDeniedView(
    message: String,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.extraLarge),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(bottom = Spacing.medium),
            )
            Text(
                text = "Folder Access Disconnected",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(modifier = Modifier.height(Spacing.small))
            Text(
                text = "Folder read permission lost: $message",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(modifier = Modifier.height(Spacing.large))
            Button(onClick = onNavigateToSettings) {
                Text("Recheck Access")
            }
        }
    }
}

@Composable
private fun ComicsDirectoryNotFoundView(
    onCreateComicsDirectory: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.extraLarge),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = Spacing.medium),
            )
            Text(
                text = "Comics Directory Not Found",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(modifier = Modifier.height(Spacing.small))
            Text(
                text = "Subfolder 'Comics' was not found inside selected root folder. Create 'Comics' directory and place comic folders inside.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Spacing.large))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Button(onClick = onCreateComicsDirectory) {
                    Text("Create 'Comics' Folder")
                }
                OutlinedButton(onClick = onNavigateToSettings) {
                    Text("Check Root")
                }
            }
        }
    }
}

@Composable
private fun EmptyComicsDirectoryView(
    onRefresh: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(Spacing.small)
    ) {
        StorageRootCard(itemCount = 0)
        LibrarySearchBar(
            searchQuery = "",
            onSearchQueryChange = {}
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = ComponentShapes.cardLarge,
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surface
            )
        ) {
            com.example.kitsune.ui.components.KitsuneEmptyState(
                icon = Icons.AutoMirrored.Filled.MenuBook,
                title = "A home for your items",
                message = "No comics in this folder yet. Add your item files to Kitsune Library, or choose another folder.",
                actionText = "Change Root Folder",
                onAction = onNavigateToSettings,
                modifier = Modifier.padding(Spacing.large)
            )
        }
    }
}

@Composable
private fun NoValidChaptersView(
    onRefresh: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.extraLarge),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = Spacing.medium),
            )
            Text(
                text = "No Valid Chapters Available",
                style = MaterialTheme.typography.titleLarge,
            )
            Spacer(modifier = Modifier.height(Spacing.small))
            Text(
                text = "Comic folders found but none contain readable 'Chapter <number>.cbz' files yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(Spacing.large))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Button(onClick = onRefresh) {
                    Text("Rescan")
                }
                OutlinedButton(onClick = onNavigateToSettings) {
                    Text("Check Root")
                }
            }
        }
    }
}

@Composable
private fun StorageRootCard(
    itemCount: Int,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.small),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.large, vertical = Spacing.medium),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Storage Root",
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "On this device: $itemCount local items",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LibrarySuccessView(
    comics: List<ComicEntity>,
    bookmarkedComicIds: Set<Long>,
    gridColumns: Int,
    issuesCount: Int,
    searchQuery: String,
    sortOption: SortOption,
    statusFilter: LibraryStatusFilter,
    isBookmarkedOnly: Boolean,
    selectedComicIds: Set<Long>,
    isSelectionMode: Boolean,
    displayMode: LibraryDisplayMode,
    isRefreshing: Boolean,
    viewModel: LibraryViewModel,
    onComicClick: (Long) -> Unit,
    onOpenDisplaySheet: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAddToCollectionDialog by remember { mutableStateOf(false) }

    if (showAddToCollectionDialog) {
        val collections by viewModel.observeAllBookmarkCollections().collectAsStateWithLifecycle(initialValue = emptyList())
        val initialStates by produceState<Map<Long, androidx.compose.ui.state.ToggleableState>?>(
            initialValue = null,
            key1 = selectedComicIds,
            key2 = collections
        ) {
            value = viewModel.getSelectionBookmarkStates(collections)
        }
        val resolvedInitialStates = initialStates
        if (resolvedInitialStates != null) {
            com.example.kitsune.ui.components.KitsuneBookmarkPickerDialog(
                collections = collections,
                initialStates = resolvedInitialStates,
                onCreateCollection = { name -> viewModel.createBookmarkCollection(name) },
                onSave = { addIds, removeIds ->
                    viewModel.applyBookmarkMemberships(addIds, removeIds)
                    showAddToCollectionDialog = false
                },
                onDismiss = { showAddToCollectionDialog = false }
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        StorageRootCard(itemCount = comics.size)

        if (isSelectionMode) {
            SelectionActionBar(
                selectedCount = selectedComicIds.size,
                allCount = comics.size,
                onSelectAll = { viewModel.selectAllComics(comics.map { it.id }) },
                onClear = { viewModel.clearSelection() },
                onAddToCollection = { showAddToCollectionDialog = true }
            )
            Spacer(modifier = Modifier.height(8.dp))
        } else {
            LibrarySearchBar(
                searchQuery = searchQuery,
                onSearchQueryChange = { viewModel.onSearchQueryChanged(it) }
            )
            LibraryStatusFilterRow(
                statusFilter = statusFilter,
                onStatusFilterSelect = { viewModel.setStatusFilter(it) }
            )
            ActiveFilterSummaryBar(
                sortOption = sortOption,
                statusFilter = statusFilter,
                isBookmarkedOnly = isBookmarkedOnly,
                searchQuery = searchQuery,
                onOpenDisplaySheet = onOpenDisplaySheet,
                onResetClick = { viewModel.resetFiltersAndSorting() }
            )
        }

        if (issuesCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.small),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "Scan Diagnostics",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = Spacing.extraSmall)
                )
                Text(
                    text = "$issuesCount scan issues",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        if (displayMode == LibraryDisplayMode.LIST) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
                contentPadding = PaddingValues(bottom = Spacing.large)
            ) {
                items(
                    items = comics,
                    key = { it.id }
                ) { comic ->
                    ComicListItemCard(
                        comic = comic,
                        isBookmarked = bookmarkedComicIds.contains(comic.id),
                        isSelected = selectedComicIds.contains(comic.id),
                        isSelectionMode = isSelectionMode,
                        viewModel = viewModel,
                        onClick = { onComicClick(comic.id) }
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(gridColumns.coerceIn(2, 4)),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
                contentPadding = PaddingValues(bottom = Spacing.large),
            ) {
                items(
                    items = comics,
                    key = { it.id },
                ) { comic ->
                    ComicGridItemCard(
                        comic = comic,
                        isBookmarked = bookmarkedComicIds.contains(comic.id),
                        isSelected = selectedComicIds.contains(comic.id),
                        isSelectionMode = isSelectionMode,
                        viewModel = viewModel,
                        onClick = { onComicClick(comic.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryStatusFilterRow(
    statusFilter: LibraryStatusFilter,
    onStatusFilterSelect: (LibraryStatusFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.small),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LibraryStatusFilter.entries.forEach { filter ->
            FilterChip(
                selected = statusFilter == filter,
                onClick = { onStatusFilterSelect(filter) },
                shape = ComponentShapes.chip,
                modifier = Modifier.weight(1f),
                label = {
                    Text(
                        text = filter.displayName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            )
        }
    }
}

@Composable
private fun ActiveFilterSummaryBar(
    sortOption: SortOption,
    statusFilter: LibraryStatusFilter,
    isBookmarkedOnly: Boolean,
    searchQuery: String,
    onOpenDisplaySheet: () -> Unit,
    onResetClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasActiveFilter = searchQuery.isNotBlank() ||
        isBookmarkedOnly ||
        sortOption != SortOption.TITLE_ASC ||
        statusFilter != LibraryStatusFilter.ALL
    if (!hasActiveFilter) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.small),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (isBookmarkedOnly) {
                FilterChip(
                    selected = true,
                    onClick = onOpenDisplaySheet,
                    shape = ComponentShapes.chip,
                    label = { Text("Bookmarked") }
                )
            }
        }
        IconButton(onClick = onResetClick) {
            Icon(
                imageVector = Icons.Default.RestartAlt,
                contentDescription = "Reset Filter & Sorting",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun FilterAndSortControlBar(
    sortOption: SortOption,
    isBookmarkedOnly: Boolean,
    searchQuery: String,
    gridColumns: Int,
    onSortOptionChange: (SortOption) -> Unit,
    onBookmarkedFilterChange: (Boolean) -> Unit,
    onGridColumnsChange: (Int) -> Unit,
    onResetClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        item {
            FilterChip(
                selected = isBookmarkedOnly,
                onClick = { onBookmarkedFilterChange(!isBookmarkedOnly) },
                shape = ComponentShapes.chip,
                label = { Text("Bookmarked") },
                leadingIcon = {
                    Icon(
                        imageVector = if (isBookmarkedOnly) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                        contentDescription = null,
                        tint = if (isBookmarkedOnly) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            )
        }

        items(SortOption.entries.toTypedArray()) { option ->
            FilterChip(
                selected = sortOption == option,
                onClick = { onSortOptionChange(option) },
                shape = ComponentShapes.chip,
                label = { Text(option.displayName) }
            )
        }

        listOf(2, 3, 4).forEach { columns ->
            item {
                FilterChip(
                    selected = gridColumns == columns,
                    onClick = { onGridColumnsChange(columns) },
                    shape = ComponentShapes.chip,
                    label = { Text("${columns}x") }
                )
            }
        }

        if (searchQuery.isNotBlank() || isBookmarkedOnly || sortOption != SortOption.TITLE_ASC) {
            item {
                IconButton(onClick = onResetClick) {
                    Icon(
                        imageVector = Icons.Default.RestartAlt,
                        contentDescription = "Reset Filter & Sorting",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun LibrarySearchBar(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    com.example.kitsune.ui.components.KitsuneSearchField(
        value = searchQuery,
        onValueChange = onSearchQueryChange,
        placeholder = "Search local items",
        modifier = modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun SearchNoResultsView(
    searchQuery: String,
    sortOption: SortOption,
    statusFilter: LibraryStatusFilter,
    isBookmarkedOnly: Boolean,
    viewModel: LibraryViewModel,
    onOpenDisplaySheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LibrarySearchBar(
            searchQuery = searchQuery,
            onSearchQueryChange = { viewModel.onSearchQueryChanged(it) }
        )
        LibraryStatusFilterRow(
            statusFilter = statusFilter,
            onStatusFilterSelect = { viewModel.setStatusFilter(it) }
        )
        ActiveFilterSummaryBar(
            sortOption = sortOption,
            statusFilter = statusFilter,
            isBookmarkedOnly = isBookmarkedOnly,
            searchQuery = searchQuery,
            onOpenDisplaySheet = onOpenDisplaySheet,
            onResetClick = { viewModel.resetFiltersAndSorting() }
        )
        Spacer(modifier = Modifier.height(Spacing.extraLarge))
        Icon(
            imageVector = Icons.Default.SearchOff,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(bottom = Spacing.medium)
        )
        Text(
            text = "No Matching Comics",
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(Spacing.small))
        Text(
            text = if (searchQuery.isNotBlank()) {
                "No comics found matching \"$searchQuery\"."
            } else {
                "No comics found matching current filter."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(Spacing.large))
        Button(onClick = { viewModel.resetFiltersAndSorting() }) {
            Text("Reset Filters")
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ComicGridItemCard(
    comic: ComicEntity,
    isBookmarked: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    viewModel: LibraryViewModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) {
                        viewModel.toggleComicSelection(comic.id)
                    } else {
                        onClick()
                    }
                },
                onLongClick = {
                    viewModel.toggleComicSelection(comic.id)
                }
            ),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Box {
            Column {
                ComicCoverImage(
                    comic = comic,
                    isBookmarked = isBookmarked,
                    viewModel = viewModel
                )
                Column(modifier = Modifier.padding(Spacing.small)) {
                    Text(
                        text = comic.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(Spacing.small)
                )
            }
        }
    }
}

@Composable
private fun ComicCoverImage(
    comic: ComicEntity,
    isBookmarked: Boolean,
    viewModel: LibraryViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val coverState by produceState<CoverUiState>(
        initialValue = CoverUiState.Loading,
        key1 = comic.id,
        key2 = comic.coverEntryPath,
        key3 = comic.lastScannedAt
    ) {
        var acquiredFile: File? = null
        try {
            val file = viewModel.getExistingCoverFile(comic.id)

            if (file == null || !file.isFile || !file.exists()) {
                value = CoverUiState.Unavailable
                return@produceState
            }

            acquiredFile = file

            // Execute Coil request synchronously on IO thread within this coroutine using shared singleton ImageLoader
            val request = ImageRequest.Builder(context)
                .data(file)
                .size(300, 420)
                .build()

            val imageLoader = context.imageLoader
            val result = imageLoader.execute(request)

            if (result is SuccessResult) {
                val drawable = result.drawable
                val bitmap = when (drawable) {
                    is BitmapDrawable -> drawable.bitmap
                    else -> {
                        val width = drawable.intrinsicWidth.coerceAtLeast(1)
                        val height = drawable.intrinsicHeight.coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(bmp)
                        drawable.setBounds(0, 0, width, height)
                        drawable.draw(canvas)
                        bmp
                    }
                }
                value = CoverUiState.Loaded(bitmap.asImageBitmap())
            } else {
                value = CoverUiState.Error
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            value = CoverUiState.Error
        } finally {
            acquiredFile?.let { file ->
                withContext(NonCancellable) {
                    viewModel.releaseCoverFile(file)
                }
            }
        }
    }

    val semanticsDesc = if (isBookmarked) {
        "Comic is in bookmark collection"
    } else {
        "Comic is not in bookmark collection"
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(0.7f)
            .semantics {
                contentDescription = semanticsDesc
            },
        contentAlignment = Alignment.Center,
    ) {
        when (val state = coverState) {
            is CoverUiState.Loaded -> {
                Image(
                    painter = BitmapPainter(state.imageBitmap),
                    contentDescription = "Cover for ${comic.title}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                CoverPlaceholderSurface()
            }
        }

        if (isBookmarked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.18f))
            )
        }
    }
}

@Composable
private fun CoverPlaceholderSurface(
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LibraryErrorView(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.extraLarge),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(bottom = Spacing.medium)
            )
            Text(
                text = "Failed to Load Library",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(modifier = Modifier.height(Spacing.extraSmall))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Spacer(modifier = Modifier.height(Spacing.large))
            Button(onClick = onRetry) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.padding(end = Spacing.extraSmall)
                )
                Text("Retry")
            }
        }
    }
}

@Composable
private fun SelectionActionBar(
    selectedCount: Int,
    allCount: Int,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onAddToCollection: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.medium, vertical = Spacing.small),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$selectedCount / $allCount Selected",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onSelectAll) {
                        Text("Select All")
                    }
                    IconButton(onClick = onClear) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear Selection",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
            Button(
                onClick = onAddToCollection,
                enabled = selectedCount > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = com.example.kitsune.ui.theme.ButtonSizes.defaultHeight)
            ) {
                Text(
                    text = "Add to Bookmark",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ComicListItemCard(
    comic: ComicEntity,
    isBookmarked: Boolean,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    viewModel: LibraryViewModel,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) {
                        viewModel.toggleComicSelection(comic.id)
                    } else {
                        onClick()
                    }
                },
                onLongClick = {
                    viewModel.toggleComicSelection(comic.id)
                }
            ),
        shape = ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium)
        ) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .aspectRatio(0.70f)
            ) {
                ComicCoverImage(
                    comic = comic,
                    isBookmarked = isBookmarked,
                    viewModel = viewModel
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = comic.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = listOfNotNull(comic.author, comic.type).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)

@Composable
private fun AddToBookmarkCollectionDialog(
    collections: List<com.example.kitsune.data.entity.BookmarkEntity>,
    onCollectionSelect: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to Bookmark Collection") },
        text = {
            if (collections.isEmpty()) {
                Text("No Bookmark collections available yet. Create a collection on the Bookmarks page first.")
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(collections, key = { it.id }) { collection ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onCollectionSelect(collection.id) },
                            shape = ComponentShapes.card,
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.medium),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = collection.name,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}