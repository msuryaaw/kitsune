package com.example.kitsune.ui.screens.bookmark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Lock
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.kitsune.data.CoverCacheResult
import com.example.kitsune.data.entity.ComicEntity
import com.example.kitsune.ui.components.KitsuneBackToolbar
import com.example.kitsune.ui.components.KitsuneComicCoverCard
import com.example.kitsune.ui.components.KitsuneDisplayAndSortingSheet
import com.example.kitsune.ui.components.KitsuneStatusFilterBar
import com.example.kitsune.ui.components.KitsuneEmptyState
import com.example.kitsune.ui.components.KitsuneSearchField
import com.example.kitsune.ui.screens.library.CoverUiState
import com.example.kitsune.ui.theme.Spacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Collection Detail Screen (Task 12.7 / K-36).
 * Displays comics in the active collection with search, status filters (K-26), sorting, grid, and bulk actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionDetailScreen(
    viewModel: CollectionDetailViewModel,
    onComicClick: (Long) -> Unit,
    onBackClick: () -> Unit,
    onOpenLibraryClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(
                horizontal = Spacing.screenHorizontalPadding,
                vertical = Spacing.screenVerticalPadding
            )
    ) {
        when (val state = uiState) {
            is CollectionDetailUiState.Loading -> {
                KitsuneBackToolbar(
                    title = "",
                    onBack = onBackClick
                )
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            is CollectionDetailUiState.RootNotConfigured -> {
                KitsuneBackToolbar(
                    title = "Bookmarks",
                    onBack = onBackClick
                )
                Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(imageVector = Icons.Default.FolderOff, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Root Folder Not Configured", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
            is CollectionDetailUiState.PermissionDenied -> {
                KitsuneBackToolbar(
                    title = "Bookmarks",
                    onBack = onBackClick
                )
                Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(imageVector = Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Permission Denied", style = MaterialTheme.typography.titleLarge)
                            Text(state.message, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            is CollectionDetailUiState.CollectionNotFound -> {
                KitsuneBackToolbar(
                    title = "Collection Not Found",
                    onBack = onBackClick
                )
                Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Collection Not Found", style = MaterialTheme.typography.titleLarge)
                            Text("This collection does not exist or has been deleted.", style = MaterialTheme.typography.bodyMedium)
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = onBackClick) {
                                Text("Return to Bookmarks")
                            }
                        }
                    }
                }
            }
            is CollectionDetailUiState.Error -> {
                KitsuneBackToolbar(
                    title = "Error",
                    onBack = onBackClick
                )
                Box(modifier = Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Failed to Load Collection", style = MaterialTheme.typography.titleLarge)
                            Text(state.message, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            is CollectionDetailUiState.Success -> {
                CollectionDetailContent(
                    state = state,
                    viewModel = viewModel,
                    onComicClick = onComicClick,
                    onBackClick = onBackClick,
                    onOpenLibraryClick = onOpenLibraryClick
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CollectionDetailContent(
    state: CollectionDetailUiState.Success,
    viewModel: CollectionDetailViewModel,
    onComicClick: (Long) -> Unit,
    onBackClick: () -> Unit,
    onOpenLibraryClick: () -> Unit
) {
    var showRemoveConfirmationDialog by remember { mutableStateOf(false) }
    var showSortAndGridSheet by remember { mutableStateOf(false) }

    if (showRemoveConfirmationDialog) {
        RemoveFromBookmarkConfirmationDialog(
            count = state.selectedComicIds.size,
            collectionName = state.collection.name,
            onConfirm = {
                viewModel.bulkRemoveFromCollection()
                showRemoveConfirmationDialog = false
            },
            onDismiss = { showRemoveConfirmationDialog = false }
        )
    }

    if (showSortAndGridSheet) {
        KitsuneDisplayAndSortingSheet(
            gridColumns = state.gridColumns,
            onGridColumnsChange = { cols ->
                viewModel.setGridColumns(cols)
            },
            sortOptions = BookmarkSortOption.entries.map { it to it.displayName },
            selectedSort = state.sortOption,
            onSortOptionChange = { sort ->
                viewModel.setSortOption(sort)
            },
            onDismiss = { showSortAndGridSheet = false }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header with Back and Collection Title (remains fixed in both normal and bulk selection modes)
        KitsuneBackToolbar(
            title = state.collection.name,
            onBack = onBackClick,
            badgeCount = state.comics.size,
            actions = {
                IconButton(onClick = { showSortAndGridSheet = true }) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Display and Filter Options"
                    )
                }
            }
        )

        Spacer(modifier = Modifier.height(Spacing.small))

        if (state.isSelectionMode) {
            BookmarkSelectionActionBar(
                selectedCount = state.selectedComicIds.size,
                allCount = state.comics.size,
                onSelectAll = { viewModel.selectAllComics(state.comics.map { it.id }) },
                onClear = { viewModel.clearSelection() },
                onRemoveFromCollection = { showRemoveConfirmationDialog = true }
            )
            Spacer(modifier = Modifier.height(Spacing.small))
        } else {
            // Search Bar (48dp + 8dp = 56dp)
            KitsuneSearchField(
                value = state.searchQuery,
                onValueChange = { viewModel.onSearchQueryChanged(it) },
                placeholder = "Search in ${state.collection.name}",
                modifier = Modifier.padding(bottom = Spacing.small)
            )

            // Status Filters Row (48dp + 8dp = 56dp -> total 112dp)
            KitsuneStatusFilterBar(
                options = BookmarkStatusFilter.entries.map { it to it.displayName },
                selected = state.statusFilter,
                onSelected = { viewModel.setStatusFilter(it) },
                modifier = Modifier.padding(bottom = Spacing.small)
            )
        }

        if (state.comics.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            ) {
                if (state.searchQuery.isNotBlank() || state.statusFilter != BookmarkStatusFilter.ALL) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (state.searchQuery.isNotBlank()) {
                                "No items matching \"${state.searchQuery}\""
                            } else {
                                "No ${state.statusFilter.displayName.lowercase()} items in ${state.collection.name}"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    KitsuneEmptyState(
                        icon = Icons.AutoMirrored.Filled.MenuBook,
                        title = "Collection is empty",
                        message = "This collection does not contain any items yet. Add items to '${state.collection.name}' from your Library or Comic Detail.",
                        actionText = "Open Library",
                        onAction = onOpenLibraryClick,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(state.gridColumns.coerceIn(2, 4)),
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(
                    items = state.comics,
                    key = { it.id }
                ) { comic ->
                    KitsuneComicCoverCard(
                        comic = comic,
                        resolveCoverFile = { viewModel.getExistingCoverFile(it) },
                        isSelected = state.selectedComicIds.contains(comic.id),
                        onClick = {
                            if (state.isSelectionMode) {
                                viewModel.toggleComicSelection(comic.id)
                            } else {
                                onComicClick(comic.id)
                            }
                        },
                        onLongClick = {
                            viewModel.toggleComicSelection(comic.id)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BookmarkSelectionActionBar(
    selectedCount: Int,
    allCount: Int,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onRemoveFromCollection: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .height(104.dp),
        shape = com.example.kitsune.ui.theme.ComponentShapes.card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClear) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear Selection",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    Text(
                        text = "$selectedCount / $allCount Selected",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                TextButton(
                    onClick = onSelectAll,
                    modifier = Modifier.heightIn(min = com.example.kitsune.ui.theme.ButtonSizes.defaultHeight)
                ) {
                    Text("Select All")
                }
            }
            Button(
                onClick = onRemoveFromCollection,
                enabled = selectedCount > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = com.example.kitsune.ui.theme.ButtonSizes.defaultHeight),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text("Remove from Collection")
            }
        }
    }
}

@Composable
private fun RemoveFromBookmarkConfirmationDialog(
    count: Int,
    collectionName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Remove from Collection") },
        text = {
            Text("Are you sure you want to remove $count selected comic(s) from collection '$collectionName'? Comics will NOT be deleted from your device storage.")
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text("Remove")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

