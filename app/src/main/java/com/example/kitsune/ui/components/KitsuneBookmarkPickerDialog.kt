package com.example.kitsune.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.kitsune.data.entity.BookmarkEntity
import com.example.kitsune.ui.theme.ButtonSizes
import com.example.kitsune.ui.theme.ComponentShapes
import com.example.kitsune.ui.theme.ControlSizes
import com.example.kitsune.ui.theme.IconSizes
import com.example.kitsune.ui.theme.Spacing
import kotlinx.coroutines.launch

/**
 * Computes the next [ToggleableState] when a user clicks a tri-state bookmark row:
 * - Off -> On
 * - On -> Off
 * - Indeterminate -> On
 */
fun nextBookmarkToggleState(current: ToggleableState): ToggleableState {
    return when (current) {
        ToggleableState.Off -> ToggleableState.On
        ToggleableState.On -> ToggleableState.Off
        ToggleableState.Indeterminate -> ToggleableState.On
    }
}

/**
 * Computes which collections should have selected comics added or removed on Save.
 * Untouched [ToggleableState.Indeterminate] entries are preserved (neither added nor removed).
 */
fun computeBookmarkMembershipDiff(
    initialStates: Map<Long, ToggleableState>,
    currentStates: Map<Long, ToggleableState>
): Pair<Set<Long>, Set<Long>> {
    val addIds = mutableSetOf<Long>()
    val removeIds = mutableSetOf<Long>()
    for ((collectionId, current) in currentStates) {
        val initial = initialStates[collectionId] ?: ToggleableState.Off
        when {
            current == ToggleableState.On && initial != ToggleableState.On -> addIds.add(collectionId)
            current == ToggleableState.Off && initial != ToggleableState.Off -> removeIds.add(collectionId)
        }
    }
    return addIds to removeIds
}

/**
 * Reusable multi-select Bookmark Collection Picker dialog for both Library bulk selection
 * and Comic Detail single-comic management.
 */
@Composable
fun KitsuneBookmarkPickerDialog(
    collections: List<BookmarkEntity>,
    initialStates: Map<Long, ToggleableState>,
    onCreateCollection: suspend (String) -> Long?,
    onSave: (addCollectionIds: Set<Long>, removeCollectionIds: Set<Long>) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val selectionStates = remember { mutableStateMapOf<Long, ToggleableState>() }

    // Synchronize initial states and preserve user edits / newly created collections
    LaunchedEffect(collections, initialStates) {
        for (col in collections) {
            if (!selectionStates.containsKey(col.id)) {
                selectionStates[col.id] = initialStates[col.id] ?: ToggleableState.Off
            }
        }
    }

    var isCreatingCollection by remember { mutableStateOf(false) }
    var newCollectionName by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }
    var isSavingCreate by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = {
            Text(
                text = if (isCreatingCollection) "Create Collection" else "Add to Bookmark"
            )
        },
        text = {
            if (isCreatingCollection) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small)
                ) {
                    OutlinedTextField(
                        value = newCollectionName,
                        onValueChange = {
                            newCollectionName = it
                            createError = null
                        },
                        label = { Text("Collection Name") },
                        singleLine = true,
                        isError = createError != null,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (createError != null) {
                        Text(
                            text = createError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small)
                ) {
                    if (collections.isEmpty()) {
                        Text(
                            text = "No bookmark collections yet. Create one below.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)
                        ) {
                            items(collections, key = { it.id }) { collection ->
                                val state = selectionStates[collection.id]
                                    ?: initialStates[collection.id]
                                    ?: ToggleableState.Off

                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = ControlSizes.touchTargetMin)
                                        .clickable {
                                            selectionStates[collection.id] = nextBookmarkToggleState(state)
                                        },
                                    shape = ComponentShapes.card,
                                    color = if (state == ToggleableState.On) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = Spacing.small, vertical = Spacing.extraSmall),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TriStateCheckbox(
                                            state = state,
                                            onClick = {
                                                selectionStates[collection.id] = nextBookmarkToggleState(state)
                                            }
                                        )
                                        Spacer(modifier = Modifier.width(Spacing.small))
                                        Text(
                                            text = collection.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(Spacing.extraSmall))

                    OutlinedButton(
                        onClick = {
                            newCollectionName = ""
                            createError = null
                            isCreatingCollection = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = ButtonSizes.compactHeight)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(IconSizes.small)
                        )
                        Spacer(modifier = Modifier.width(ButtonSizes.iconSpacing))
                        Text("Create Collection")
                    }
                }
            }
        },
        confirmButton = {
            if (isCreatingCollection) {
                Button(
                    enabled = !isSavingCreate,
                    onClick = {
                        val trimmed = newCollectionName.trim()
                        if (trimmed.isBlank()) {
                            createError = "Collection name cannot be empty"
                            return@Button
                        }
                        if (collections.any { it.name.equals(trimmed, ignoreCase = true) }) {
                            createError = "A collection with this name already exists"
                            return@Button
                        }
                        isSavingCreate = true
                        scope.launch {
                            try {
                                val createdId = onCreateCollection(trimmed)
                                if (createdId != null) {
                                    selectionStates[createdId] = ToggleableState.On
                                    isCreatingCollection = false
                                    newCollectionName = ""
                                    createError = null
                                } else {
                                    createError = "Failed to create collection"
                                }
                            } catch (e: Exception) {
                                createError = e.localizedMessage ?: "Failed to create collection"
                            } finally {
                                isSavingCreate = false
                            }
                        }
                    }
                ) {
                    Text("Create")
                }
            } else {
                Button(
                    onClick = {
                        val (addIds, removeIds) = computeBookmarkMembershipDiff(
                            initialStates = initialStates,
                            currentStates = selectionStates
                        )
                        onSave(addIds, removeIds)
                    }
                ) {
                    Text("Save")
                }
            }
        },
        dismissButton = {
            if (isCreatingCollection) {
                TextButton(
                    enabled = !isSavingCreate,
                    onClick = {
                        isCreatingCollection = false
                        createError = null
                    }
                ) {
                    Text("Back")
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}
