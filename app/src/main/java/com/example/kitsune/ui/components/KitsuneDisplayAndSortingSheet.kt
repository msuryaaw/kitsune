package com.example.kitsune.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.example.kitsune.ui.screens.library.LibraryDisplayMode
import com.example.kitsune.ui.theme.Spacing

/**
 * Shared Display & Sorting bottom sheet used by both Library and Bookmark Collection Detail.
 * Each screen supplies its own independent ViewModel state and callbacks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <SortT> KitsuneDisplayAndSortingSheet(
    gridColumns: Int,
    onGridColumnsChange: (Int) -> Unit,
    sortOptions: List<Pair<SortT, String>>,
    selectedSort: SortT,
    onSortOptionChange: (SortT) -> Unit,
    onDismiss: () -> Unit,
    displayMode: LibraryDisplayMode? = null,
    onDisplayModeChange: ((LibraryDisplayMode) -> Unit)? = null,
    isBookmarkedOnly: Boolean? = null,
    onBookmarkedFilterChange: ((Boolean) -> Unit)? = null,
    onResetClick: (() -> Unit)? = null
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.large)
                .padding(bottom = Spacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(Spacing.large)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Display & Sorting", style = MaterialTheme.typography.titleLarge)
                if (onResetClick != null) {
                    TextButton(onClick = onResetClick) {
                        Text("Reset")
                    }
                }
            }

            if (displayMode != null && onDisplayModeChange != null) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    Text(
                        text = "Display Mode",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    KitsuneSegmentedControl(
                        options = listOf(
                            LibraryDisplayMode.GRID to "Grid",
                            LibraryDisplayMode.LIST to "List"
                        ),
                        selected = displayMode,
                        onSelected = onDisplayModeChange
                    )
                }
            }

            if (displayMode == null || displayMode == LibraryDisplayMode.GRID) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    Text(
                        text = "Grid Columns",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    KitsuneSegmentedControl(
                        options = listOf(2 to "2x", 3 to "3x", 4 to "4x"),
                        selected = gridColumns,
                        onSelected = onGridColumnsChange
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                Text(
                    text = "Sort By",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                KitsuneSegmentedControl(
                    options = sortOptions,
                    selected = selectedSort,
                    onSelected = onSortOptionChange
                )
            }

            if (isBookmarkedOnly != null && onBookmarkedFilterChange != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Bookmarked Only",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Show comics saved in bookmark collections",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isBookmarkedOnly,
                        onCheckedChange = onBookmarkedFilterChange
                    )
                }
            }
        }
    }
}
