package com.example.kitsune.ui.screens

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kitsune.core.RootFolderPreferences
import com.example.kitsune.core.RootFolderState
import com.example.kitsune.core.SafStorageHelper
import com.example.kitsune.data.LibraryRepository
import com.example.kitsune.data.SettingsRepository
import com.example.kitsune.scanner.LibraryScanResult
import com.example.kitsune.ui.components.KitsuneScreenHeader
import com.example.kitsune.ui.components.KitsuneSectionHeading
import com.example.kitsune.ui.components.KitsuneSegmentedControl
import com.example.kitsune.ui.theme.ButtonSizes
import com.example.kitsune.ui.theme.CardSizes
import com.example.kitsune.ui.theme.ComponentShapes
import com.example.kitsune.ui.theme.ControlSizes
import com.example.kitsune.ui.theme.IconSizes
import com.example.kitsune.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    rootFolderPreferences: RootFolderPreferences,
    settingsRepository: SettingsRepository? = null,
    libraryRepository: LibraryRepository? = null,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resolvedViewModel: SettingsViewModel = viewModel ?: viewModel(
        factory = SettingsViewModel.Factory(
            appContext = context.applicationContext,
            rootFolderPreferences = rootFolderPreferences,
            settingsRepository = settingsRepository,
            libraryRepository = libraryRepository
        )
    )
    val folderState by resolvedViewModel.folderState.collectAsStateWithLifecycle()
    val operationError by resolvedViewModel.operationError.collectAsStateWithLifecycle()
    val isScanning by resolvedViewModel.isScanning.collectAsStateWithLifecycle()
    val lastValidComicsCount by resolvedViewModel.lastValidComicsCount.collectAsStateWithLifecycle()
    val scanStatusMessage by resolvedViewModel.scanStatusMessage.collectAsStateWithLifecycle()
    val settingsState by resolvedViewModel.settings.collectAsStateWithLifecycle()
    val settingsLoaded = settingsState != null

    var showReleaseRootDialog by remember { mutableStateOf(false) }
    var showBookmarkManagerDialog by remember { mutableStateOf(false) }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val intent = result.data
            val pickedUri = intent?.data

            if (pickedUri == null) {
                resolvedViewModel.setPickError("Failed to read selected folder: URI unavailable.")
                return@rememberLauncherForActivityResult
            }

            resolvedViewModel.handlePickedFolder(pickedUri, intent)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(
                start = Spacing.screenHorizontalPadding,
                end = Spacing.screenHorizontalPadding,
                top = Spacing.small,
                bottom = Spacing.screenVerticalPadding
            )
    ) {
        KitsuneScreenHeader(title = "Settings")
        Spacer(modifier = Modifier.height(Spacing.large))

        Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraLarge)) {
        // Section 1 — Storage Management (Compact card + Scan action)
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            KitsuneSectionHeading(title = "Storage Management")

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = ComponentShapes.card,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                border = BorderStroke(ControlSizes.borderWidth, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(CardSizes.standardPadding),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small)
                ) {
                    val displayedCount = lastValidComicsCount
                    when (val state = folderState) {
                        null -> {
                            Text(
                                text = "Checking storage access…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        is RootFolderState.NotConfigured -> {
                            Text(
                                text = "Root folder not selected",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "Select a folder containing your Comics subfolder.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        is RootFolderState.PermissionLost -> {
                            Text(
                                text = "Permission lost or revoked",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = state.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        is RootFolderState.Inaccessible -> {
                            Text(
                                text = "Folder access error",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            Text(
                                text = state.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        is RootFolderState.Ready -> {
                            val summaryLine = when {
                                isScanning -> "Scanning library…"
                                scanStatusMessage != null -> scanStatusMessage ?: "Ready"
                                displayedCount != null -> if (displayedCount == 0) "Ready · No comics found" else "Ready · $displayedCount ${if (displayedCount == 1) "comic" else "comics"}"
                                else -> "Ready · Active access verified"
                            }
                            Text(
                                text = summaryLine,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (displayedCount != null && operationError != null) {
                                Text(
                                    text = "Last valid count: $displayedCount ${if (displayedCount == 1) "comic" else "comics"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (operationError != null) {
                        Text(
                            text = operationError ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.small)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { resolvedViewModel.runManualScan() },
                                enabled = !isScanning && folderState != null && folderState !is RootFolderState.NotConfigured,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = ButtonSizes.defaultHeight)
                            ) {
                                if (isScanning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(IconSizes.small),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Text(
                                        text = "Scan",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            if (folderState != null && folderState !is RootFolderState.NotConfigured) {
                                OutlinedButton(
                                    onClick = { showReleaseRootDialog = true },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = ButtonSizes.defaultHeight)
                                ) {
                                    Text(
                                        text = "Release",
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val openDocTreeIntent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                                    val currentStr = rootFolderPreferences.getRootUriString()
                                    if (!currentStr.isNullOrEmpty()) {
                                        try {
                                            val currentUri = Uri.parse(currentStr)
                                            putExtra("android.provider.extra.INITIAL_URI", currentUri)
                                        } catch (_: Exception) {}
                                    }
                                }
                                launcher.launch(openDocTreeIntent)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = ButtonSizes.defaultHeight)
                        ) {
                            Text(
                                text = if (folderState is RootFolderState.Ready) {
                                    "Change Root Folder"
                                } else {
                                    "Select Root Folder"
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (showReleaseRootDialog) {
                        ReleaseRootConfirmationDialog(
                            onConfirm = {
                                showReleaseRootDialog = false
                                resolvedViewModel.releaseRootFolder()
                            },
                            onDismiss = { showReleaseRootDialog = false }
                        )
                    }
                }
            }
        }

        // Section 2 — Reader Preferences
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            KitsuneSectionHeading(title = "Reader Preferences")

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = ComponentShapes.card,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(Spacing.large),
                    verticalArrangement = Arrangement.spacedBy(Spacing.large)
                ) {
                    // Reading Mode
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        Text(
                            text = "Reading mode",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "How pages move while reading",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(Spacing.extraSmall))
                        KitsuneSegmentedControl(
                            options = listOf(
                                "single_page" to "Single Page",
                                "vertical_continuous" to "Vertical Continuous"
                            ),
                            selected = settingsState?.readerMode,
                            enabled = settingsLoaded,
                            onSelected = { mode ->
                                if (settingsLoaded) scope.launch { settingsRepository?.setReaderMode(mode) }
                            }
                        )
                    }

                    // Reading Direction
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        Text(
                            text = "Reading direction",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Page order and navigation",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(Spacing.extraSmall))
                        KitsuneSegmentedControl(
                            options = listOf("ltr" to "LTR", "rtl" to "RTL"),
                            selected = settingsState?.readingDirection,
                            enabled = settingsLoaded,
                            onSelected = { dir ->
                                if (settingsLoaded) scope.launch { settingsRepository?.setReadingDirection(dir) }
                            }
                        )
                    }

                    // Page Fit
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        Text(
                            text = "Page fit",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Default page scaling",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(Spacing.extraSmall))
                        KitsuneSegmentedControl(
                            options = listOf(
                                "fit_screen" to "Fit Screen",
                                "fit_width" to "Fit Width",
                                "fit_height" to "Fit Height"
                            ),
                            selected = settingsState?.pageFit,
                            enabled = settingsLoaded,
                            onSelected = { fit ->
                                if (settingsLoaded) scope.launch { settingsRepository?.setPageFit(fit) }
                            }
                        )
                    }

                    // Keep Screen Awake
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Keep screen awake",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Prevent sleep while reading",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settingsState?.keepScreenAwake ?: false,
                            enabled = settingsLoaded,
                            onCheckedChange = { checked ->
                                if (settingsLoaded) scope.launch { settingsRepository?.setKeepScreenAwake(checked) }
                            }
                        )
                    }
                }
            }
        }

        // Section 3 — Display & Grid
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            KitsuneSectionHeading(title = "Display & Grid")

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = ComponentShapes.card,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(Spacing.large),
                    verticalArrangement = Arrangement.spacedBy(Spacing.large)
                ) {
                    // App Theme (Dark & System ONLY per locked specs)
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        Text(
                            text = "Theme",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Application appearance",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(Spacing.extraSmall))
                        val currentTheme = settingsState?.theme
                        val selectedTheme = when (currentTheme) {
                            null -> null
                            "light" -> "system"
                            else -> currentTheme
                        }
                        KitsuneSegmentedControl(
                            options = listOf("dark" to "Dark", "system" to "System"),
                            selected = selectedTheme,
                            enabled = settingsLoaded,
                            onSelected = { theme ->
                                if (settingsLoaded) scope.launch { settingsRepository?.setTheme(theme) }
                            }
                        )
                    }

                    // Library Grid Columns
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        Text(
                            text = "Library grid",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Default cover density",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(Spacing.extraSmall))
                        KitsuneSegmentedControl(
                            options = listOf(2 to "2 columns", 3 to "3 columns", 4 to "4 columns"),
                            selected = settingsState?.gridColumns,
                            enabled = settingsLoaded,
                            onSelected = { cols ->
                                if (settingsLoaded) scope.launch { settingsRepository?.setGridColumns(cols) }
                            }
                        )
                    }
                }
            }
        }

        // Section 4 — Bookmark Manager
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            KitsuneSectionHeading(title = "Bookmark Manager")

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = ComponentShapes.card,
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                com.example.kitsune.ui.components.KitsuneSettingRow(
                    icon = Icons.Default.BookmarkBorder,
                    title = "Collection Management",
                    subtitle = "Manage, create, rename, and reorder your Bookmark collections.",
                    onClick = { showBookmarkManagerDialog = true },
                    trailingContent = {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Open Bookmark Manager",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                )
            }
        }
        }

        if (showBookmarkManagerDialog) {
            BookmarkManagerDialog(
                libraryRepository = libraryRepository,
                onDismiss = { showBookmarkManagerDialog = false }
            )
        }
    }
}

@Composable
private fun ReleaseRootConfirmationDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Release Root Folder") },
        text = {
            Text("Are you sure you want to release the active root folder? Comics cannot be loaded until a root folder is selected again.")
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("Release")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun BookmarkManagerDialog(
    libraryRepository: LibraryRepository?,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val collections by (libraryRepository?.observeAllBookmarkCollections() ?: flowOf(emptyList()))
        .collectAsStateWithLifecycle(initialValue = emptyList())

    var showCreateDialog by remember { mutableStateOf(false) }
    var collectionToDelete by remember { mutableStateOf<com.example.kitsune.data.entity.BookmarkEntity?>(null) }
    var collectionToRename by remember { mutableStateOf<com.example.kitsune.data.entity.BookmarkEntity?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    if (showCreateDialog) {
        CreateBookmarkCollectionDialog(
            onConfirm = { name ->
                scope.launch {
                    try {
                        libraryRepository?.createBookmarkCollection(name)
                        showCreateDialog = false
                        errorMessage = null
                    } catch (e: Exception) {
                        errorMessage = e.localizedMessage ?: "Failed to create collection"
                    }
                }
            },
            onDismiss = { showCreateDialog = false }
        )
    }

    collectionToRename?.let { col ->
        RenameBookmarkCollectionDialog(
            collection = col,
            onConfirm = { newName ->
                scope.launch {
                    try {
                        libraryRepository?.renameBookmarkCollection(col.id, newName)
                        collectionToRename = null
                        errorMessage = null
                    } catch (e: Exception) {
                        errorMessage = e.localizedMessage ?: "Failed to rename collection"
                    }
                }
            },
            onDismiss = { collectionToRename = null }
        )
    }

    collectionToDelete?.let { col ->
        DeleteBookmarkCollectionConfirmationDialog(
            collection = col,
            onConfirm = {
                scope.launch {
                    try {
                        libraryRepository?.deleteBookmarkCollection(col.id)
                        collectionToDelete = null
                        errorMessage = null
                    } catch (e: Exception) {
                        errorMessage = e.localizedMessage ?: "Failed to delete collection"
                    }
                }
            },
            onDismiss = { collectionToDelete = null }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        title = { Text("Bookmark Manager") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (errorMessage != null) {
                    Text(
                        text = errorMessage ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (collections.isEmpty()) {
                    Text(
                        text = "No Bookmark collections created yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(collections, key = { _, col -> col.id }) { index, col ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = ComponentShapes.card,
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = CardSizes.standardPadding, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = col.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }

                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = {
                                                if (index > 0) {
                                                    val mutable = collections.toMutableList()
                                                    val temp = mutable[index]
                                                    mutable[index] = mutable[index - 1]
                                                    mutable[index - 1] = temp
                                                    scope.launch {
                                                        libraryRepository?.reorderBookmarkCollections(mutable)
                                                    }
                                                }
                                            },
                                            enabled = index > 0
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.KeyboardArrowUp,
                                                contentDescription = "Move Up",
                                                modifier = Modifier.size(IconSizes.medium)
                                            )
                                        }

                                        IconButton(
                                            onClick = {
                                                if (index < collections.size - 1) {
                                                    val mutable = collections.toMutableList()
                                                    val temp = mutable[index]
                                                    mutable[index] = mutable[index + 1]
                                                    mutable[index + 1] = temp
                                                    scope.launch {
                                                        libraryRepository?.reorderBookmarkCollections(mutable)
                                                    }
                                                }
                                            },
                                            enabled = index < collections.size - 1
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.KeyboardArrowDown,
                                                contentDescription = "Move Down",
                                                modifier = Modifier.size(IconSizes.medium)
                                            )
                                        }

                                        IconButton(
                                            onClick = { collectionToRename = col }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = "Rename Collection",
                                                modifier = Modifier.size(IconSizes.medium)
                                            )
                                        }

                                        IconButton(
                                            onClick = { collectionToDelete = col }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = "Delete Collection",
                                                tint = MaterialTheme.colorScheme.error,
                                                modifier = Modifier.size(IconSizes.medium)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = ButtonSizes.defaultHeight)
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        modifier = Modifier.size(IconSizes.small)
                    )
                    Spacer(modifier = Modifier.width(ButtonSizes.iconSpacing))
                    Text("Create New Collection")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun CreateBookmarkCollectionDialog(
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var nameText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Bookmark Collection") },
        text = {
            Column {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = {
                        nameText = it
                        errorText = null
                    },
                    label = { Text("Collection Name") },
                    singleLine = true,
                    isError = errorText != null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorText != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorText ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = nameText.trim()
                    if (trimmed.isBlank()) {
                        errorText = "Collection name cannot be empty"
                    } else {
                        onConfirm(trimmed)
                    }
                }
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun RenameBookmarkCollectionDialog(
    collection: com.example.kitsune.data.entity.BookmarkEntity,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var nameText by remember { mutableStateOf(collection.name) }
    var errorText by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename Collection") },
        text = {
            Column {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = {
                        nameText = it
                        errorText = null
                    },
                    label = { Text("New Collection Name") },
                    singleLine = true,
                    isError = errorText != null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorText != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = errorText ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = nameText.trim()
                    if (trimmed.isBlank()) {
                        errorText = "Collection name cannot be empty"
                    } else {
                        onConfirm(trimmed)
                    }
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun DeleteBookmarkCollectionConfirmationDialog(
    collection: com.example.kitsune.data.entity.BookmarkEntity,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Delete Collection") },
        text = {
            Text("Are you sure you want to delete collection '${collection.name}'? Comics inside this collection will NOT be deleted from your device storage.")
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text("Delete")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}